package com.scan3d.pro.ui.capture

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scan3d.pro.App
import com.scan3d.pro.ar.ArSessionController
import com.scan3d.pro.data.ScanMeta
import com.scan3d.pro.data.ThumbnailGenerator
import com.scan3d.pro.ply.PlyWriter
import com.scan3d.pro.processing.PointCloudProcessor
import com.scan3d.pro.processing.ScanQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface CapturePhase {
    data object Idle : CapturePhase
    data object Capturing : CapturePhase
    data class Processing(val stage: String, val progress: Float) : CapturePhase
    data class Done(val id: String) : CapturePhase
    data class Failed(val message: String) : CapturePhase
}

class CaptureViewModel(app: Application) : AndroidViewModel(app) {

    val controller = ArSessionController(app)
    private val repo = (app as App).repository

    private val _phase = MutableStateFlow<CapturePhase>(CapturePhase.Idle)
    val phase: StateFlow<CapturePhase> = _phase.asStateFlow()

    private val _quality = MutableStateFlow(ScanQuality.MEDIUM)
    val quality: StateFlow<ScanQuality> = _quality.asStateFlow()

    private var currentId: String? = null

    fun setQuality(q: ScanQuality) {
        if (_phase.value is CapturePhase.Idle) _quality.value = q
    }

    fun start() {
        if (_phase.value !is CapturePhase.Idle) return
        val id = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val dir = repo.newScanDir(id)
        if (controller.startCapture(dir)) {
            currentId = id
            _phase.value = CapturePhase.Capturing
        } else {
            repo.delete(id)
            _phase.value = CapturePhase.Failed("Le suivi n'est pas prêt : bougez lentement l'appareil jusqu'à « Tracking 6DoF OK ».")
        }
    }

    fun stop() {
        if (_phase.value !is CapturePhase.Capturing) return
        val id = currentId ?: return
        val quality = _quality.value
        _phase.value = CapturePhase.Processing("Finalisation de la capture…", 0f)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default) { controller.stopCapture() }
                if (result.cloud.size < 500) {
                    repo.delete(id)
                    _phase.value = CapturePhase.Failed(
                        "Pas assez de points 3D (${result.cloud.size}). Déplacez-vous lentement autour d'une scène texturée, " +
                            "à 0,5–4 m de distance."
                    )
                    return@launch
                }
                val cloud = PointCloudProcessor.process(result.cloud, quality) { stage, p ->
                    _phase.value = CapturePhase.Processing(stage, p)
                }
                if (cloud.size == 0) {
                    repo.delete(id)
                    _phase.value = CapturePhase.Failed("Le filtrage a éliminé tous les points : refaites un scan plus dense.")
                    return@launch
                }
                _phase.value = CapturePhase.Processing("Écriture du fichier PLY…", 0.97f)
                val meta = withContext(Dispatchers.IO) {
                    val ply = repo.plyFile(id)
                    PlyWriter.write(ply, cloud)
                    repo.saveThumbnail(id, ThumbnailGenerator.render(cloud))
                    repo.writePoses(id, result.keyframes)
                    val b = cloud.bounds()
                    ScanMeta(
                        id = id,
                        createdAt = System.currentTimeMillis(),
                        pointCount = cloud.size,
                        fileSizeBytes = ply.length(),
                        minX = b.minX, minY = b.minY, minZ = b.minZ,
                        maxX = b.maxX, maxY = b.maxY, maxZ = b.maxZ,
                        keyframeCount = result.keyframes.size,
                        quality = quality.name,
                        hasVideo = result.hasVideo && repo.videoFile(id).exists(),
                        depthSource = result.depthSource.key,
                        durationMs = result.durationMs,
                    ).also { repo.writeMeta(it) }
                }
                _phase.value = CapturePhase.Done(meta.id)
            } catch (e: Exception) {
                repo.delete(id)
                _phase.value = CapturePhase.Failed("Échec du traitement : ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun acknowledge() {
        _phase.value = CapturePhase.Idle
    }

    override fun onCleared() {
        controller.destroy()
    }
}
