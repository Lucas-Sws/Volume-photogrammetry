package com.scan3d.pro.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.scan3d.pro.ar.KeyframeRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Stockage des scans dans le dossier privé de l'app (visible via USB) :
 * scans/<id>/{cloud.ply, meta.json, thumb.jpg, video.mp4, poses.json, keyframes/kf_XXXX.jpg}
 */
class ScanRepository(context: Context) {
    val root: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "scans").apply { mkdirs() }

    fun dir(id: String) = File(root, id)
    fun plyFile(id: String) = File(dir(id), "cloud.ply")
    fun metaFile(id: String) = File(dir(id), "meta.json")
    fun thumbFile(id: String) = File(dir(id), "thumb.jpg")
    fun videoFile(id: String) = File(dir(id), "video.mp4")
    fun posesFile(id: String) = File(dir(id), "poses.json")
    fun keyframesDir(id: String) = File(dir(id), "keyframes")

    fun newScanDir(id: String): File = dir(id).apply { mkdirs() }

    fun keyframeFiles(id: String): List<File> =
        keyframesDir(id).listFiles { f -> f.extension.equals("jpg", true) }?.sortedBy { it.name } ?: emptyList()

    fun writeMeta(meta: ScanMeta) {
        metaFile(meta.id).writeText(meta.toJson())
    }

    fun readMeta(id: String): ScanMeta? = try {
        ScanMeta.fromJson(metaFile(id).readText())
    } catch (e: Exception) {
        null
    }

    fun list(): List<ScanMeta> =
        (root.listFiles { f -> f.isDirectory } ?: emptyArray())
            .mapNotNull { readMeta(it.name) }
            .filter { plyFile(it.id).exists() }
            .sortedByDescending { it.createdAt }

    fun delete(id: String) {
        dir(id).deleteRecursively()
    }

    fun saveThumbnail(id: String, bitmap: Bitmap) {
        FileOutputStream(thumbFile(id)).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }

    fun loadThumbnail(id: String): Bitmap? = thumbFile(id).takeIf { it.exists() }?.let {
        BitmapFactory.decodeFile(it.absolutePath)
    }

    /**
     * Écrit poses.json : intrinsèques et pose caméra→monde de chaque keyframe,
     * pour initialiser COLMAP / OpenMVS avec des poses métriques connues.
     */
    fun writePoses(id: String, keyframes: List<KeyframeRecord>) {
        val cams = JSONArray()
        for (k in keyframes) {
            cams.put(
                JSONObject().apply {
                    put("file", "images/${k.fileName}")
                    put("width", k.width)
                    put("height", k.height)
                    put("fx", k.fx.toDouble())
                    put("fy", k.fy.toDouble())
                    put("cx", k.cx.toDouble())
                    put("cy", k.cy.toDouble())
                    put("camera_to_world", JSONArray(k.cameraToWorld.map { it.toDouble() }))
                }
            )
        }
        val root = JSONObject().apply {
            put("units", "meters")
            put("world_frame", "Z-up, identique au fichier cloud.ply")
            put("camera_convention", "OpenGL : x droite, y haut, regard vers -z ; image en orientation capteur")
            put("matrix_layout", "4x4 ligne par ligne (row-major), camera_to_world")
            put("cameras", cams)
        }
        posesFile(id).writeText(root.toString(2))
    }
}
