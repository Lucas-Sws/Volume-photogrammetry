package com.scan3d.pro.ar

import android.media.Image
import java.nio.ByteBuffer
import kotlin.math.max

/** Accès pixel par pixel à une image caméra YUV_420_888 d'ARCore. À utiliser avant `Image.close()`. */
class YuvSampler(image: Image) {
    val width: Int = image.width
    val height: Int = image.height

    private val yBuf: ByteBuffer = image.planes[0].buffer
    private val yRow: Int = image.planes[0].rowStride
    private val uBuf: ByteBuffer = image.planes[1].buffer
    private val uRow: Int = image.planes[1].rowStride
    private val uPix: Int = image.planes[1].pixelStride
    private val vBuf: ByteBuffer = image.planes[2].buffer
    private val vRow: Int = image.planes[2].rowStride
    private val vPix: Int = image.planes[2].pixelStride

    /** Couleur RGB packée 0xRRGGBB (BT.601 pleine échelle). */
    fun rgbAt(u: Int, v: Int): Int {
        val uu = u.coerceIn(0, width - 1)
        val vv = v.coerceIn(0, height - 1)
        val y = yBuf.get(vv * yRow + uu).toInt() and 0xFF
        val cu = (uBuf.get((vv shr 1) * uRow + (uu shr 1) * uPix).toInt() and 0xFF) - 128
        val cv = (vBuf.get((vv shr 1) * vRow + (uu shr 1) * vPix).toInt() and 0xFF) - 128
        val r = (y + 1.402f * cv).toInt().coerceIn(0, 255)
        val g = (y - 0.344136f * cu - 0.714136f * cv).toInt().coerceIn(0, 255)
        val b = (y + 1.772f * cu).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    /**
     * Variance du Laplacien du canal de luminance, sous-échantillonné autour de 640 px de large
     * afin que les seuils restent comparables d'un appareil à l'autre.
     */
    fun laplacianVariance(): Double {
        val step = max(1, width / 640)
        var n = 0L
        var sum = 0.0
        var sum2 = 0.0
        var y = step
        while (y < height - step) {
            val row = y * yRow
            val up = (y - step) * yRow
            val down = (y + step) * yRow
            var x = step
            while (x < width - step) {
                val c = yBuf.get(row + x).toInt() and 0xFF
                val l = yBuf.get(row + x - step).toInt() and 0xFF
                val r = yBuf.get(row + x + step).toInt() and 0xFF
                val t = yBuf.get(up + x).toInt() and 0xFF
                val d = yBuf.get(down + x).toInt() and 0xFF
                val lap = (4 * c - l - r - t - d).toDouble()
                sum += lap
                sum2 += lap * lap
                n++
                x += step
            }
            y += step
        }
        if (n == 0L) return 0.0
        val mean = sum / n
        return sum2 / n - mean * mean
    }

    /** Convertit l'image en NV21 (dimensions paires requises par YuvImage). */
    fun toNv21(): ByteArray {
        val w = width and 1.inv()
        val h = height and 1.inv()
        val out = ByteArray(w * h * 3 / 2)
        val dup = yBuf.duplicate()
        for (row in 0 until h) {
            dup.position(row * yRow)
            dup.get(out, row * w, w)
        }
        var idx = w * h
        val vDup = vBuf.duplicate()
        val uDup = uBuf.duplicate()
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                out[idx++] = vDup.get(row * vRow + col * vPix)
                out[idx++] = uDup.get(row * uRow + col * uPix)
            }
        }
        return out
    }
}
