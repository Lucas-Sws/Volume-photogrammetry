package com.scan3d.pro.ply

import com.scan3d.pro.processing.PointCloud
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Écriture PLY binaire little-endian.
 * Propriétés par sommet : x y z (float, mètres), nx ny nz (float), red green blue (uchar) = 27 octets.
 */
object PlyWriter {
    const val RECORD_SIZE = 6 * 4 + 3

    fun write(file: File, cloud: PointCloud) {
        val header = buildString {
            append("ply\n")
            append("format binary_little_endian 1.0\n")
            append("comment Scan3D Pro - unites: metres - axes: Z vers le haut\n")
            append("element vertex ${cloud.size}\n")
            append("property float x\n")
            append("property float y\n")
            append("property float z\n")
            append("property float nx\n")
            append("property float ny\n")
            append("property float nz\n")
            append("property uchar red\n")
            append("property uchar green\n")
            append("property uchar blue\n")
            append("end_header\n")
        }
        val chunkPoints = 16384
        val buf = ByteBuffer.allocate(chunkPoints * RECORD_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        BufferedOutputStream(FileOutputStream(file), 1 shl 16).use { out ->
            out.write(header.toByteArray(Charsets.US_ASCII))
            var i = 0
            while (i < cloud.size) {
                buf.clear()
                val end = minOf(cloud.size, i + chunkPoints)
                while (i < end) {
                    buf.putFloat(cloud.xs[i]).putFloat(cloud.ys[i]).putFloat(cloud.zs[i])
                    buf.putFloat(cloud.nx[i]).putFloat(cloud.ny[i]).putFloat(cloud.nz[i])
                    val c = cloud.rgb[i]
                    buf.put(((c shr 16) and 0xFF).toByte())
                    buf.put(((c shr 8) and 0xFF).toByte())
                    buf.put((c and 0xFF).toByte())
                    i++
                }
                out.write(buf.array(), 0, buf.position())
            }
        }
    }
}
