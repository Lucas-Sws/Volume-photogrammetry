package com.scan3d.pro.data

import android.graphics.Bitmap
import com.scan3d.pro.processing.PointCloud
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Miniature isométrique (projection orthographique + z-buffer) rendue sur CPU. */
object ThumbnailGenerator {
    fun render(cloud: PointCloud, size: Int = 256): Bitmap {
        val bg = 0xFF14181F.toInt()
        val pixels = IntArray(size * size) { bg }
        if (cloud.size == 0) return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)

        val b = cloud.bounds()
        val cx = (b.minX + b.maxX) / 2f
        val cy = (b.minY + b.maxY) / 2f
        val cz = (b.minZ + b.maxZ) / 2f
        val yaw = Math.toRadians(40.0).toFloat()
        val tilt = Math.toRadians(35.0).toFloat()
        val cYaw = cos(yaw); val sYaw = sin(yaw)
        val cT = cos(tilt); val sT = sin(tilt)

        var minU = Float.MAX_VALUE; var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE; var maxV = -Float.MAX_VALUE
        for (i in 0 until cloud.size) {
            val x = cloud.xs[i] - cx; val y = cloud.ys[i] - cy; val z = cloud.zs[i] - cz
            val u = cYaw * x - sYaw * y
            val d = sYaw * x + cYaw * y
            val v = z * cT + d * sT
            if (u < minU) minU = u; if (u > maxU) maxU = u
            if (v < minV) minV = v; if (v > maxV) maxV = v
        }
        val range = max(max(maxU - minU, maxV - minV), 1e-3f)
        val scale = size * 0.9f / range
        val offU = (minU + maxU) / 2f
        val offV = (minV + maxV) / 2f

        val zbuf = FloatArray(size * size) { Float.MAX_VALUE }
        for (i in 0 until cloud.size) {
            val x = cloud.xs[i] - cx; val y = cloud.ys[i] - cy; val z = cloud.zs[i] - cz
            val u = cYaw * x - sYaw * y
            val d = sYaw * x + cYaw * y
            val v = z * cT + d * sT
            val depth = d * cT - z * sT
            val px = (size / 2f + (u - offU) * scale).toInt()
            val py = (size / 2f - (v - offV) * scale).toInt()
            val color = cloud.rgb[i] or (0xFF shl 24)
            for (oy in 0..1) {
                for (ox in 0..1) {
                    val qx = px + ox; val qy = py + oy
                    if (qx in 0 until size && qy in 0 until size) {
                        val idx = qy * size + qx
                        if (depth < zbuf[idx]) {
                            zbuf[idx] = depth
                            pixels[idx] = color
                        }
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }
}
