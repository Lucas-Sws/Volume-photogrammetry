package com.scan3d.pro.processing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Nettoyage du nuage : voxel grid (moyenne position + couleur), Statistical Outlier Removal,
 * estimation des normales par PCA locale orientées vers la caméra.
 */
object PointCloudProcessor {

    private const val EMPTY = Long.MIN_VALUE

    suspend fun process(
        raw: RawCloud,
        quality: ScanQuality,
        onProgress: (stage: String, fraction: Float) -> Unit,
    ): PointCloud {
        onProgress("Sous-échantillonnage voxel (${quality.voxel * 1000f} mm)", 0f)
        val voxeled = voxelDownsample(raw, quality.voxel)
        onProgress("Filtrage statistique des aberrations", 0.15f)
        val cell = quality.voxel * 2.5f
        val cleaned = statisticalOutlierRemoval(voxeled, quality.sorK, quality.sorStd, cell) {
            onProgress("Filtrage statistique des aberrations", 0.15f + 0.40f * it)
        }
        onProgress("Estimation des normales", 0.55f)
        return estimateNormals(cleaned, quality.normalK, cell) {
            onProgress("Estimation des normales", 0.55f + 0.45f * it)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Voxel grid
    // ---------------------------------------------------------------------------------------------

    fun voxelDownsample(c: RawCloud, voxel: Float): RawCloud {
        val n = c.size
        if (n == 0) return c
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        for (i in 0 until n) {
            if (c.xs[i] < minX) minX = c.xs[i]
            if (c.ys[i] < minY) minY = c.ys[i]
            if (c.zs[i] < minZ) minZ = c.zs[i]
        }
        val inv = 1f / voxel
        var cap = 1
        while (cap < n * 1.3 + 16) cap = cap shl 1
        val bits = Integer.numberOfTrailingZeros(cap)
        val mask = cap - 1
        val keys = LongArray(cap).also { it.fill(EMPTY) }
        val slotVoxel = IntArray(cap)
        val voxelOf = IntArray(n)
        var m = 0
        for (i in 0 until n) {
            val ix = floor((c.xs[i] - minX) * inv).toLong() and 0x1FFFFF
            val iy = floor((c.ys[i] - minY) * inv).toLong() and 0x1FFFFF
            val iz = floor((c.zs[i] - minZ) * inv).toLong() and 0x1FFFFF
            val key = (ix shl 42) or (iy shl 21) or iz
            var s = ((key * -7046029254386353131L) ushr (64 - bits)).toInt()
            while (keys[s] != EMPTY && keys[s] != key) s = (s + 1) and mask
            if (keys[s] == EMPTY) {
                keys[s] = key
                slotVoxel[s] = m++
            }
            voxelOf[i] = slotVoxel[s]
        }
        val sx = FloatArray(m); val sy = FloatArray(m); val sz = FloatArray(m)
        val sr = IntArray(m); val sg = IntArray(m); val sb = IntArray(m)
        val cnt = IntArray(m)
        val camOut = IntArray(m)
        for (i in 0 until n) {
            val v = voxelOf[i]
            if (cnt[v] == 0) camOut[v] = c.cam[i]
            sx[v] += c.xs[i] - minX
            sy[v] += c.ys[i] - minY
            sz[v] += c.zs[i] - minZ
            val col = c.rgb[i]
            sr[v] += (col shr 16) and 0xFF
            sg[v] += (col shr 8) and 0xFF
            sb[v] += col and 0xFF
            cnt[v]++
        }
        val ox = FloatArray(m); val oy = FloatArray(m); val oz = FloatArray(m)
        val orgb = IntArray(m)
        for (v in 0 until m) {
            val k = cnt[v].toFloat()
            ox[v] = sx[v] / k + minX
            oy[v] = sy[v] / k + minY
            oz[v] = sz[v] / k + minZ
            val cn = cnt[v]
            orgb[v] = ((sr[v] / cn) shl 16) or ((sg[v] / cn) shl 8) or (sb[v] / cn)
        }
        return RawCloud(m, ox, oy, oz, orgb, camOut, c.camPos)
    }

    // ---------------------------------------------------------------------------------------------
    // Statistical Outlier Removal
    // ---------------------------------------------------------------------------------------------

    suspend fun statisticalOutlierRemoval(
        c: RawCloud,
        k: Int,
        stdRatio: Float,
        cell: Float,
        onProgress: (Float) -> Unit,
    ): RawCloud {
        val n = c.size
        if (n < k + 2) return c
        val grid = SpatialGrid(c.xs, c.ys, c.zs, n, cell)
        val meanDist = FloatArray(n)
        parallelChunks(n, onProgress) { from, to ->
            val idx = IntArray(k)
            val d2 = FloatArray(k)
            for (i in from until to) {
                val f = grid.knn(i, k, idx, d2)
                if (f < 3) {
                    meanDist[i] = Float.POSITIVE_INFINITY
                } else {
                    var s = 0.0
                    for (t in 0 until f) s += sqrt(d2[t].toDouble())
                    meanDist[i] = (s / f).toFloat()
                }
            }
        }
        var sum = 0.0
        var sum2 = 0.0
        var cnt = 0L
        for (i in 0 until n) {
            val d = meanDist[i]
            if (d.isFinite()) {
                sum += d; sum2 += d.toDouble() * d; cnt++
            }
        }
        if (cnt == 0L) return c
        val mean = sum / cnt
        val std = sqrt(maxOf(0.0, sum2 / cnt - mean * mean))
        val threshold = (mean + stdRatio * std).toFloat()

        var kept = 0
        for (i in 0 until n) if (meanDist[i] <= threshold) kept++
        val xs = FloatArray(kept); val ys = FloatArray(kept); val zs = FloatArray(kept)
        val rgb = IntArray(kept); val cam = IntArray(kept)
        var o = 0
        for (i in 0 until n) {
            if (meanDist[i] <= threshold) {
                xs[o] = c.xs[i]; ys[o] = c.ys[i]; zs[o] = c.zs[i]
                rgb[o] = c.rgb[i]; cam[o] = c.cam[i]
                o++
            }
        }
        return RawCloud(kept, xs, ys, zs, rgb, cam, c.camPos)
    }

    // ---------------------------------------------------------------------------------------------
    // Normales (PCA locale)
    // ---------------------------------------------------------------------------------------------

    suspend fun estimateNormals(
        c: RawCloud,
        k: Int,
        cell: Float,
        onProgress: (Float) -> Unit,
    ): PointCloud {
        val n = c.size
        val nx = FloatArray(n); val ny = FloatArray(n); val nz = FloatArray(n)
        if (n == 0) return PointCloud(0, c.xs, c.ys, c.zs, c.rgb, nx, ny, nz)
        val grid = SpatialGrid(c.xs, c.ys, c.zs, n, cell)
        parallelChunks(n, onProgress) { from, to ->
            val idx = IntArray(k)
            val d2 = FloatArray(k)
            val ev = DoubleArray(3)
            for (i in from until to) {
                val f = grid.knn(i, k, idx, d2)
                var ok = false
                if (f >= 3) {
                    var mx = c.xs[i].toDouble(); var my = c.ys[i].toDouble(); var mz = c.zs[i].toDouble()
                    for (t in 0 until f) {
                        mx += c.xs[idx[t]]; my += c.ys[idx[t]]; mz += c.zs[idx[t]]
                    }
                    val inv = 1.0 / (f + 1)
                    mx *= inv; my *= inv; mz *= inv
                    var a00 = 0.0; var a01 = 0.0; var a02 = 0.0
                    var a11 = 0.0; var a12 = 0.0; var a22 = 0.0
                    for (t in -1 until f) {
                        val j = if (t < 0) i else idx[t]
                        val dx = c.xs[j] - mx; val dy = c.ys[j] - my; val dz = c.zs[j] - mz
                        a00 += dx * dx; a01 += dx * dy; a02 += dx * dz
                        a11 += dy * dy; a12 += dy * dz; a22 += dz * dz
                    }
                    ok = smallestEigenvector(a00, a01, a02, a11, a12, a22, ev)
                }
                var vx: Double; var vy: Double; var vz: Double
                // Direction vers la caméra qui a vu ce point
                var hasCam = false
                var tx = 0.0; var ty = 0.0; var tz = 1.0
                val ci = c.cam[i]
                if (ci >= 0 && c.camPos.size >= 3 * (ci + 1)) {
                    tx = c.camPos[3 * ci] - c.xs[i].toDouble()
                    ty = c.camPos[3 * ci + 1] - c.ys[i].toDouble()
                    tz = c.camPos[3 * ci + 2] - c.zs[i].toDouble()
                    val l = sqrt(tx * tx + ty * ty + tz * tz)
                    if (l > 1e-9) {
                        tx /= l; ty /= l; tz /= l; hasCam = true
                    }
                }
                if (ok) {
                    vx = ev[0]; vy = ev[1]; vz = ev[2]
                    if (hasCam && vx * tx + vy * ty + vz * tz < 0.0) {
                        vx = -vx; vy = -vy; vz = -vz
                    } else if (!hasCam && vz < 0.0) {
                        vx = -vx; vy = -vy; vz = -vz
                    }
                } else {
                    vx = tx; vy = ty; vz = tz
                }
                nx[i] = vx.toFloat(); ny[i] = vy.toFloat(); nz[i] = vz.toFloat()
            }
        }
        return PointCloud(n, c.xs, c.ys, c.zs, c.rgb, nx, ny, nz)
    }

    /**
     * Vecteur propre unitaire associé à la plus petite valeur propre d'une matrice symétrique 3x3
     * (formule trigonométrique fermée). Retourne false si le résultat est dégénéré.
     */
    fun smallestEigenvector(
        a00: Double, a01: Double, a02: Double,
        a11: Double, a12: Double, a22: Double,
        out: DoubleArray,
    ): Boolean {
        val p1 = a01 * a01 + a02 * a02 + a12 * a12
        if (p1 < 1e-30) {
            var m = a00; var ax = 0
            if (a11 < m) { m = a11; ax = 1 }
            if (a22 < m) { ax = 2 }
            out[0] = 0.0; out[1] = 0.0; out[2] = 0.0
            out[ax] = 1.0
            return true
        }
        val q = (a00 + a11 + a22) / 3.0
        val p2 = (a00 - q) * (a00 - q) + (a11 - q) * (a11 - q) + (a22 - q) * (a22 - q) + 2.0 * p1
        val p = sqrt(p2 / 6.0)
        val b00 = (a00 - q) / p; val b11 = (a11 - q) / p; val b22 = (a22 - q) / p
        val b01 = a01 / p; val b02 = a02 / p; val b12 = a12 / p
        val detB = b00 * (b11 * b22 - b12 * b12) - b01 * (b01 * b22 - b12 * b02) + b02 * (b01 * b12 - b11 * b02)
        val r = (detB / 2.0).coerceIn(-1.0, 1.0)
        val phi = acos(r) / 3.0
        val lam = q + 2.0 * p * cos(phi + 2.0 * PI / 3.0) // plus petite valeur propre

        val r0x = a00 - lam; val r0y = a01; val r0z = a02
        val r1x = a01; val r1y = a11 - lam; val r1z = a12
        val r2x = a02; val r2y = a12; val r2z = a22 - lam
        // Les produits vectoriels de deux lignes de (A - lam I) sont colinéaires au vecteur propre.
        var bx = r0y * r1z - r0z * r1y; var by = r0z * r1x - r0x * r1z; var bz = r0x * r1y - r0y * r1x
        var bl = bx * bx + by * by + bz * bz
        var cx = r0y * r2z - r0z * r2y; var cy = r0z * r2x - r0x * r2z; var cz = r0x * r2y - r0y * r2x
        var cl = cx * cx + cy * cy + cz * cz
        if (cl > bl) { bx = cx; by = cy; bz = cz; bl = cl }
        cx = r1y * r2z - r1z * r2y; cy = r1z * r2x - r1x * r2z; cz = r1x * r2y - r1y * r2x
        cl = cx * cx + cy * cy + cz * cz
        if (cl > bl) { bx = cx; by = cy; bz = cz; bl = cl }
        if (bl < 1e-24) return false
        val inv = 1.0 / sqrt(bl)
        out[0] = bx * inv; out[1] = by * inv; out[2] = bz * inv
        return true
    }

    // ---------------------------------------------------------------------------------------------

    private suspend fun parallelChunks(
        n: Int,
        onProgress: (Float) -> Unit,
        body: (from: Int, to: Int) -> Unit,
    ) = coroutineScope {
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val chunk = 8192
        val next = AtomicInteger(0)
        val done = AtomicInteger(0)
        List(workers) {
            async(Dispatchers.Default) { runWorker(n, chunk, next, done, onProgress, body) }
        }.awaitAll()
    }

    private fun CoroutineScope.runWorker(
        n: Int,
        chunk: Int,
        next: AtomicInteger,
        done: AtomicInteger,
        onProgress: (Float) -> Unit,
        body: (Int, Int) -> Unit,
    ) {
        while (true) {
            ensureActive()
            val start = next.getAndAdd(chunk)
            if (start >= n) break
            val end = min(n, start + chunk)
            body(start, end)
            val d = done.addAndGet(end - start)
            onProgress(d.toFloat() / n)
        }
    }
}
