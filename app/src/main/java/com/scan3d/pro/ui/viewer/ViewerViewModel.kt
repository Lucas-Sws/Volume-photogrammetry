package com.scan3d.pro.ui.viewer

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scan3d.pro.App
import com.scan3d.pro.data.ExportManager
import com.scan3d.pro.data.ScanMeta
import com.scan3d.pro.ply.LoadedCloud
import com.scan3d.pro.ply.PlyReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ViewerState {
    data object Loading : ViewerState
    data class Ready(val cloud: LoadedCloud, val meta: ScanMeta?) : ViewerState
    data class Error(val message: String) : ViewerState
}

class ViewerViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as App).repository
    private val exporter = ExportManager(app, repo)

    private val _state = MutableStateFlow<ViewerState>(ViewerState.Loading)
    val state: StateFlow<ViewerState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var loadedId: String? = null

    fun load(id: String) {
        if (loadedId == id) return
        loadedId = id
        _state.value = ViewerState.Loading
        viewModelScope.launch {
            try {
                val (cloud, meta) = withContext(Dispatchers.IO) {
                    PlyReader.read(repo.plyFile(id)) to repo.readMeta(id)
                }
                _state.value = ViewerState.Ready(cloud, meta)
            } catch (e: Exception) {
                _state.value = ViewerState.Error("Lecture du PLY impossible : ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Enregistre le .ply (ou le bundle .zip) vers l'Uri choisi dans le sélecteur de fichiers. */
    fun saveTo(id: String, uri: Uri, bundle: Boolean) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (bundle) exporter.writeBundleTo(id, uri) else exporter.copyPlyTo(id, uri)
                }
                _messages.emit(if (bundle) "Bundle .zip enregistré" else "Fichier .ply enregistré")
            } catch (e: Exception) {
                _messages.emit("Échec de l'enregistrement : ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Prépare l'Intent de partage hors thread principal puis le remet à l'appelant. */
    fun share(id: String, bundle: Boolean, launch: (Intent) -> Unit) {
        viewModelScope.launch {
            try {
                val intent = withContext(Dispatchers.IO) { exporter.buildShareIntent(id, bundle) }
                launch(intent)
            } catch (e: Exception) {
                _messages.emit("Échec du partage : ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }
}
