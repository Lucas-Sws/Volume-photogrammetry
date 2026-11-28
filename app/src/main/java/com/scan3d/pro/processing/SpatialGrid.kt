package com.scan3d.pro.processing

import kotlin.math.floor

/**
 * Grille spatiale à hachage ouvert (cellules cubiques de côté [cell]) pour la recherche de
 * k plus proches voisins. Aucune allocation par requête.
 */
class SpatialGrid(
    private val xs: FloatArray,
    private val ys: FloatArray,
    private val zs: FloatArray,
    n: Int,
    cell: Float,
) {
    private companion object {
        const val EMPTY = Long.MIN_VALUE
    }

    private val inv = 1f / cell
    private val bits: Int
    private val mask: Int
    private val keys: LongArray
    private val heads: IntArray
    private val next = IntArray(n)

    init {
        var cap = 1
        while (cap < n * 1.3 + 16) cap = cap shl 1
        bits = Integer.numberOfTrailingZeros(cap)
        mask = cap - 1
        keys = LongArray(cap).also { it.fill(EMPTY) }
        heads = IntArray(cap).also { it.fill(-1) }
        for (i in 0 until n) {
            val k = key(cellOf(xs[i]), cellOf(ys[i]), cellOf(zs[i]))
            val s = findSlot(k)
            if (keys[s] == EMPTY) keys[s] = k
            next[i] = heads[s]
            heads[s] = i
        }
    }

    private fun cellOf(v: Float): Int = floor(v * inv).toInt()

    private fun key(ix: Int, iy: Int, iz: Int): Long =
        ((ix.toLong() and 0x1FFFFF) shl 42) or ((iy.toLong() and 0x1FFFFF) shl 21) or (iz.toLong() and 0x1FFFFF)

    private fun findSlot(k: Long): Int {
        var s = ((k * -7046029254386353131L) ushr (64 - bits)).toInt()
        while (true) {
            val kk = keys[s]
            if (kk == k || kk == EMPTY) return s
            s = (s + 1) and mask
        }
    }

    /**
     * Cherche jusqu'à [k] voisins du point [i] (lui-même exclu). Les résultats sont triés par
     * distance croissante dans [outIdx] / [outDist2] (distances au carré). Retourne le nombre trouvé.
     */
    fun knn(i: Int, k: Int, outIdx: IntArray, outDist2: FloatArray): Int {
        val px = xs[i]; val py = ys[i]; val pz = zs[i]
        val cx = cellOf(px); val cy = cellOf(py); val cz = cellOf(pz)
        var found = 0
        var radius = 1
        while (true) {
            found = 0
            for (dx in -radius..radius) {
                for (dy in -radius..radius) {
                    for (dz in -radius..radius) {
                        val s = findSlot(key(cx + dx, cy + dy, cz + dz))
                        if (keys[s] == EMPTY) continue
                        var j = heads[s]
                        while (j >= 0) {
                            if (j != i) {
                                val ex = xs[j] - px; val ey = ys[j] - py; val ez = zs[j] - pz
                                val d2 = ex * ex + ey * ey + ez * ez
                                var pos = -1
                                if (found < k) {
                                    pos = found
                                    found++
                                } else if (d2 < outDist2[k - 1]) {
                                    pos = k - 1
                                }
                                if (pos >= 0) {
                                    while (pos > 0 && outDist2[pos - 1] > d2) {
                                        outDist2[pos] = outDist2[pos - 1]
                                        outIdx[pos] = outIdx[pos - 1]
                                        pos--
                                    }
                                    outDist2[pos] = d2
                                    outIdx[pos] = j
                                }
                            }
                            j = next[j]
                        }
                    }
                }
            }
            if (found >= k || radius >= 3) break
            radius++
        }
        return found
    }
}
