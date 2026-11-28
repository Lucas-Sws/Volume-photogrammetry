package com.scan3d.pro.processing

/**
 * Nuage de points brut (avant nettoyage). Tous les points sont exprimés dans le repère monde
 * ARCore converti en Z-up, en mètres. [cam] référence, pour chaque point, l'indice de la pose
 * caméra qui l'a observé dans [camPos] (x,y,z consécutifs) ; sert à orienter les normales.
 */
class RawCloud(
    val size: Int,
    val xs: FloatArray,
    val ys: FloatArray,
    val zs: FloatArray,
    val rgb: IntArray,
    val cam: IntArray,
    val camPos: FloatArray,
)

/** Tampon d'accumulation thread-safe alimenté par le thread GL pendant la capture. */
class PointBuffer {
    companion object {
        const val MAX_POINTS = 3_000_000
        private const val INITIAL = 1 shl 16
    }

    private var xs = FloatArray(INITIAL)
    private var ys = FloatArray(INITIAL)
    private var zs = FloatArray(INITIAL)
    private var rgb = IntArray(INITIAL)
    private var cam = IntArray(INITIAL)
    private var camPos = FloatArray(3 * 256)
    private var camCount = 0

    @Volatile
    var size = 0
        private set

    val isFull: Boolean get() = size >= MAX_POINTS

    @Synchronized
    fun addCamera(x: Float, y: Float, z: Float): Int {
        if (3 * (camCount + 1) > camPos.size) camPos = camPos.copyOf(camPos.size * 2)
        camPos[3 * camCount] = x
        camPos[3 * camCount + 1] = y
        camPos[3 * camCount + 2] = z
        return camCount++
    }

    @Synchronized
    fun add(x: Float, y: Float, z: Float, color: Int, camIdx: Int): Boolean {
        if (size >= MAX_POINTS) return false
        if (size == xs.size) {
            val n = minOf(xs.size * 2, MAX_POINTS)
            xs = xs.copyOf(n); ys = ys.copyOf(n); zs = zs.copyOf(n)
            rgb = rgb.copyOf(n); cam = cam.copyOf(n)
        }
        xs[size] = x; ys[size] = y; zs[size] = z
        rgb[size] = color; cam[size] = camIdx
        size++
        return true
    }

    /** Récupère le contenu (copie exacte) et vide le tampon. */
    @Synchronized
    fun takeAll(): RawCloud {
        val n = size
        val out = RawCloud(
            n,
            xs.copyOf(n), ys.copyOf(n), zs.copyOf(n),
            rgb.copyOf(n), cam.copyOf(n),
            camPos.copyOf(3 * camCount),
        )
        resetLocked()
        return out
    }

    @Synchronized
    fun clear() = resetLocked()

    private fun resetLocked() {
        xs = FloatArray(INITIAL); ys = FloatArray(INITIAL); zs = FloatArray(INITIAL)
        rgb = IntArray(INITIAL); cam = IntArray(INITIAL)
        camPos = FloatArray(3 * 256)
        camCount = 0
        size = 0
    }
}

/** Nuage de points final : positions, couleurs RGB packées (0xRRGGBB) et normales estimées. */
class PointCloud(
    val size: Int,
    val xs: FloatArray,
    val ys: FloatArray,
    val zs: FloatArray,
    val rgb: IntArray,
    val nx: FloatArray,
    val ny: FloatArray,
    val nz: FloatArray,
) {
    class Bounds(
        val minX: Float, val minY: Float, val minZ: Float,
        val maxX: Float, val maxY: Float, val maxZ: Float,
    )

    fun bounds(): Bounds {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until size) {
            val x = xs[i]; val y = ys[i]; val z = zs[i]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        return Bounds(minX, minY, minZ, maxX, maxY, maxZ)
    }
}
