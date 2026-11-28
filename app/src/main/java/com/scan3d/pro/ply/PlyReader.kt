package com.scan3d.pro.ply

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Nuage prêt pour le rendu : tampon direct entrelacé de 28 octets par point
 * (x y z nx ny nz en float, puis r g b a en ubyte).
 */
class LoadedCloud(
    val count: Int,
    val totalCount: Int,
    val data: ByteBuffer,
    val min: FloatArray,
    val max: FloatArray,
    val centroid: FloatArray,
    val fileSize: Long,
)

object PlyReader {
    const val MAX_DISPLAY_POINTS = 3_000_000
    const val STRIDE = 28

    private const val T_I8 = 0
    private const val T_U8 = 1
    private const val T_I16 = 2
    private const val T_U16 = 3
    private const val T_I32 = 4
    private const val T_U32 = 5
    private const val T_F32 = 6
    private const val T_F64 = 7

    private fun typeCode(name: String): Int = when (name) {
        "char", "int8" -> T_I8
        "uchar", "uint8" -> T_U8
        "short", "int16" -> T_I16
        "ushort", "uint16" -> T_U16
        "int", "int32" -> T_I32
        "uint", "uint32" -> T_U32
        "float", "float32" -> T_F32
        "double", "float64" -> T_F64
        else -> throw IOException("Type PLY non supporté : $name")
    }

    private fun typeSize(code: Int): Int = when (code) {
        T_I8, T_U8 -> 1
        T_I16, T_U16 -> 2
        T_F64 -> 8
        else -> 4
    }

    private fun readValue(bb: ByteBuffer, pos: Int, code: Int): Float = when (code) {
        T_I8 -> bb.get(pos).toFloat()
        T_U8 -> (bb.get(pos).toInt() and 0xFF).toFloat()
        T_I16 -> bb.getShort(pos).toFloat()
        T_U16 -> (bb.getShort(pos).toInt() and 0xFFFF).toFloat()
        T_I32 -> bb.getInt(pos).toFloat()
        T_U32 -> (bb.getInt(pos).toLong() and 0xFFFFFFFFL).toFloat()
        T_F32 -> bb.getFloat(pos)
        else -> bb.getDouble(pos).toFloat()
    }

    private class Prop(val offset: Int, val type: Int)

    fun read(file: File): LoadedCloud {
        FileInputStream(file).use { fis ->
            val input = BufferedInputStream(fis, 1 shl 16)
            val first = readLine(input) ?: throw IOException("Fichier PLY vide")
            if (first.trim() != "ply") throw IOException("Ce fichier n'est pas un PLY")

            var format = ""
            var vertexCount = 0
            var inVertex = false
            var recordSize = 0
            val props = HashMap<String, Prop>()
            while (true) {
                val line = readLine(input) ?: throw IOException("En-tête PLY incomplet")
                val t = line.trim().split(Regex("\\s+"))
                if (t.isEmpty()) continue
                if (t[0] == "end_header") break
                when (t[0]) {
                    "format" -> format = t.getOrElse(1) { "" }
                    "element" -> {
                        inVertex = t.getOrElse(1) { "" } == "vertex"
                        if (inVertex) vertexCount = t.getOrElse(2) { "0" }.toInt()
                    }
                    "property" -> if (inVertex) {
                        if (t.getOrElse(1) { "" } == "list") throw IOException("Propriétés list non supportées sur les sommets")
                        val code = typeCode(t[1])
                        props[t[2]] = Prop(recordSize, code)
                        recordSize += typeSize(code)
                    }
                }
            }
            if (format != "binary_little_endian") throw IOException("Seul le PLY binary_little_endian est supporté (format : $format)")
            val px = props["x"]; val py = props["y"]; val pz = props["z"]
            if (px == null || py == null || pz == null) throw IOException("Le PLY ne contient pas de coordonnées x y z")
            val pnx = props["nx"]; val pny = props["ny"]; val pnz = props["nz"]
            val pr = props["red"] ?: props["r"]
            val pg = props["green"] ?: props["g"]
            val pb = props["blue"] ?: props["b"]
            val hasNormals = pnx != null && pny != null && pnz != null
            val hasColor = pr != null && pg != null && pb != null
            val colorIsFloat = hasColor && (pr!!.type == T_F32 || pr.type == T_F64)

            val step = maxOf(1L, (vertexCount.toLong() + MAX_DISPLAY_POINTS - 1) / MAX_DISPLAY_POINTS).toInt()
            val displayCount = ((vertexCount.toLong() + step - 1) / step).toInt()
            val out = ByteBuffer.allocateDirect(displayCount * STRIDE).order(ByteOrder.nativeOrder())

            val min = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
            val max = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            var sx = 0.0; var sy = 0.0; var sz = 0.0

            val chunkRecords = 32768
            val raw = ByteArray(chunkRecords * recordSize)
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            var index = 0L
            var remaining = vertexCount
            while (remaining > 0) {
                val n = minOf(remaining, chunkRecords)
                readFully(input, raw, n * recordSize)
                for (r in 0 until n) {
                    val base = r * recordSize
                    val x = readValue(bb, base + px.offset, px.type)
                    val y = readValue(bb, base + py.offset, py.type)
                    val z = readValue(bb, base + pz.offset, pz.type)
                    if (x < min[0]) min[0] = x; if (x > max[0]) max[0] = x
                    if (y < min[1]) min[1] = y; if (y > max[1]) max[1] = y
                    if (z < min[2]) min[2] = z; if (z > max[2]) max[2] = z
                    sx += x; sy += y; sz += z
                    if (index % step == 0L) {
                        out.putFloat(x).putFloat(y).putFloat(z)
                        if (hasNormals) {
                            out.putFloat(readValue(bb, base + pnx!!.offset, pnx.type))
                            out.putFloat(readValue(bb, base + pny!!.offset, pny.type))
                            out.putFloat(readValue(bb, base + pnz!!.offset, pnz.type))
                        } else {
                            out.putFloat(0f).putFloat(0f).putFloat(1f)
                        }
                        if (hasColor) {
                            var cr = readValue(bb, base + pr!!.offset, pr.type)
                            var cg = readValue(bb, base + pg!!.offset, pg.type)
                            var cb = readValue(bb, base + pb!!.offset, pb.type)
                            if (colorIsFloat) { cr *= 255f; cg *= 255f; cb *= 255f }
                            out.put(cr.toInt().coerceIn(0, 255).toByte())
                            out.put(cg.toInt().coerceIn(0, 255).toByte())
                            out.put(cb.toInt().coerceIn(0, 255).toByte())
                        } else {
                            out.put(200.toByte()).put(200.toByte()).put(200.toByte())
                        }
                        out.put(255.toByte())
                    }
                    index++
                }
                remaining -= n
            }
            out.position(0)
            if (vertexCount == 0) {
                min.fill(0f); max.fill(0f)
            }
            val inv = if (vertexCount > 0) 1.0 / vertexCount else 0.0
            return LoadedCloud(
                count = displayCount,
                totalCount = vertexCount,
                data = out,
                min = min,
                max = max,
                centroid = floatArrayOf((sx * inv).toFloat(), (sy * inv).toFloat(), (sz * inv).toFloat()),
                fileSize = file.length(),
            )
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString()
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 4096) throw IOException("Ligne d'en-tête PLY trop longue")
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray, length: Int) {
        var off = 0
        while (off < length) {
            val r = input.read(buf, off, length - off)
            if (r < 0) throw IOException("Fichier PLY tronqué")
            off += r
        }
    }
}
