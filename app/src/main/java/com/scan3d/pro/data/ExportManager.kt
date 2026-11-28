package com.scan3d.pro.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Exports :
 *  - .ply seul (copie vers un Uri choisi via le Storage Access Framework, ou partage FileProvider) ;
 *  - bundle .zip : cloud.ply + poses.json + meta.json + images/kf_XXXX.jpg (structure prête pour COLMAP / OpenMVS).
 */
class ExportManager(private val context: Context, private val repo: ScanRepository) {

    fun copyPlyTo(id: String, target: Uri) {
        val out = context.contentResolver.openOutputStream(target, "w")
            ?: throw IOException("Impossible d'ouvrir la destination")
        out.use { stream -> FileInputStream(repo.plyFile(id)).use { it.copyTo(stream, 1 shl 16) } }
    }

    fun writeBundleTo(id: String, target: Uri) {
        val out = context.contentResolver.openOutputStream(target, "w")
            ?: throw IOException("Impossible d'ouvrir la destination")
        out.use { writeBundle(id, it) }
    }

    fun writeBundle(id: String, out: OutputStream) {
        ZipOutputStream(out.buffered(1 shl 16)).use { zip ->
            addFile(zip, repo.plyFile(id), "$id/cloud.ply")
            addFile(zip, repo.posesFile(id), "$id/poses.json")
            addFile(zip, repo.metaFile(id), "$id/meta.json")
            for (f in repo.keyframeFiles(id)) addFile(zip, f, "$id/images/${f.name}")
        }
    }

    /** Prépare un Intent de partage (création du zip dans le cache si besoin). Appel bloquant. */
    fun buildShareIntent(id: String, bundle: Boolean): Intent {
        val file: File
        val mime: String
        if (bundle) {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            file = File(dir, "$id.zip")
            file.outputStream().use { writeBundle(id, it) }
            mime = "application/zip"
        } else {
            file = repo.plyFile(id)
            mime = "application/octet-stream"
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Scan 3D $id")
            clipData = ClipData.newRawUri("scan", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Partager le scan").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun addFile(zip: ZipOutputStream, file: File, entryName: String) {
        if (!file.exists()) return
        zip.putNextEntry(ZipEntry(entryName))
        FileInputStream(file).use { it.copyTo(zip, 1 shl 16) }
        zip.closeEntry()
    }
}
