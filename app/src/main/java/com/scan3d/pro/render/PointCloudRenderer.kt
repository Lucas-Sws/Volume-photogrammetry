package com.scan3d.pro.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.scan3d.pro.ply.LoadedCloud
import com.scan3d.pro.ply.PlyReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Rendu OpenGL ES 3.0 d'un nuage de points + grille 1 m + axes XYZ.
 * Repère Z haut. Caméra orbitale autour d'une cible.
 */
class PointCloudRenderer : GLSurfaceView.Renderer {

    companion object {
        const val MODE_RGB = 0
        const val MODE_ELEVATION = 1
        const val MODE_NORMALS = 2
        private const val FOV_DEG = 50f
        private val MAX_PITCH = Math.toRadians(89.0).toFloat()
    }

    @Volatile var pointSize = 4f
    @Volatile var colorMode = MODE_RGB
    @Volatile var showGrid = true
    @Volatile var showAxes = true

    // ---- état caméra (protégé par `lock`)
    private val lock = Any()
    private var yaw = Math.toRadians(-60.0).toFloat()
    private var pitch = Math.toRadians(30.0).toFloat()
    private var distance = 5f
    private val target = floatArrayOf(0f, 0f, 0f)
    private var sceneRadius = 1f
    private var viewW = 1
    private var viewH = 1

    // ---- données
    private var cloud: LoadedCloud? = null
    @Volatile private var dirty = false

    // ---- ressources GL (thread GL uniquement)
    private var cloudProgram = 0
    private var lineProgram = 0
    private var cloudVao = 0
    private var cloudVbo = 0
    private var cloudCount = 0
    private var guideVao = 0
    private var guideVbo = 0
    private var gridVertices = 0
    private var axesVertices = 0
    private var uMvp = 0
    private var uPointSize = 0
    private var uMode = 0
    private var uZRange = 0
    private var uLineMvp = 0
    private var zMin = 0f
    private var zMax = 1f

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)

    // ------------------------------------------------------------------------ API (thread UI)

    fun setCloud(c: LoadedCloud) {
        synchronized(lock) {
            cloud = c
            fitLocked()
        }
        dirty = true
    }

    /** Double-tap : recentre sur le centroïde et ajuste la distance pour voir tout le nuage. */
    fun recenter() {
        synchronized(lock) { fitLocked() }
    }

    fun orbit(dxPx: Float, dyPx: Float) {
        synchronized(lock) {
            yaw -= dxPx * 0.006f
            pitch = (pitch + dyPx * 0.006f).coerceIn(-MAX_PITCH, MAX_PITCH)
        }
    }

    fun pan(dxPx: Float, dyPx: Float) {
        synchronized(lock) {
            val worldPerPx = 2f * distance * tan(Math.toRadians(FOV_DEG / 2.0)).toFloat() / viewH
            val cy = cos(yaw); val sy = sin(yaw)
            val cp = cos(pitch); val sp = sin(pitch)
            // base caméra : droite r, haut u
            val rx = -sy; val ry = cy; val rz = 0f
            val ux = -sp * cy; val uy = -sp * sy; val uz = cp
            val mx = -dxPx * worldPerPx
            val my = dyPx * worldPerPx
            target[0] += rx * mx + ux * my
            target[1] += ry * mx + uy * my
            target[2] += rz * mx + uz * my
        }
    }

    fun zoom(factor: Float) {
        synchronized(lock) {
            distance = (distance * factor).coerceIn(sceneRadius * 0.02f + 0.02f, sceneRadius * 40f + 5f)
        }
    }

    private fun fitLocked() {
        val c = cloud ?: return
        target[0] = c.centroid[0]; target[1] = c.centroid[1]; target[2] = c.centroid[2]
        val dx = c.max[0] - c.min[0]; val dy = c.max[1] - c.min[1]; val dz = c.max[2] - c.min[2]
        sceneRadius = max(0.1f, 0.5f * sqrt(dx * dx + dy * dy + dz * dz))
        distance = sceneRadius / sin(Math.toRadians(FOV_DEG / 2.0)).toFloat() * 1.15f
    }

    // ------------------------------------------------------------------------- GLSurfaceView.Renderer

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.043f, 0.059f, 0.078f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        cloudProgram = ShaderUtil.createProgram(CLOUD_VS, CLOUD_FS)
        uMvp = GLES30.glGetUniformLocation(cloudProgram, "uMvp")
        uPointSize = GLES30.glGetUniformLocation(cloudProgram, "uPointSize")
        uMode = GLES30.glGetUniformLocation(cloudProgram, "uMode")
        uZRange = GLES30.glGetUniformLocation(cloudProgram, "uZRange")
        lineProgram = ShaderUtil.createProgram(LINE_VS, LINE_FS)
        uLineMvp = GLES30.glGetUniformLocation(lineProgram, "uMvp")
        // Le contexte GL a pu être recréé : tout est à renvoyer au GPU.
        cloudVao = 0; cloudVbo = 0; guideVao = 0; guideVbo = 0
        dirty = cloud != null
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        synchronized(lock) {
            viewW = max(1, width)
            viewH = max(1, height)
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        if (dirty) upload()
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        if (cloudCount == 0) return

        val eye = FloatArray(3)
        val tgt = FloatArray(3)
        var near: Float
        var far: Float
        var aspect: Float
        synchronized(lock) {
            val cp = cos(pitch)
            eye[0] = target[0] + distance * cp * cos(yaw)
            eye[1] = target[1] + distance * cp * sin(yaw)
            eye[2] = target[2] + distance * sin(pitch)
            tgt[0] = target[0]; tgt[1] = target[1]; tgt[2] = target[2]
            near = max(0.005f, distance * 0.02f)
            far = distance * 20f + sceneRadius * 40f
            aspect = viewW.toFloat() / viewH
        }
        Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], tgt[0], tgt[1], tgt[2], 0f, 0f, 1f)
        Matrix.perspectiveM(proj, 0, FOV_DEG, aspect, near, far)
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)

        // Grille + axes
        if ((showGrid && gridVertices > 0) || (showAxes && axesVertices > 0)) {
            GLES30.glUseProgram(lineProgram)
            GLES30.glUniformMatrix4fv(uLineMvp, 1, false, mvp, 0)
            GLES30.glBindVertexArray(guideVao)
            if (showGrid) GLES30.glDrawArrays(GLES30.GL_LINES, 0, gridVertices)
            if (showAxes) GLES30.glDrawArrays(GLES30.GL_LINES, gridVertices, axesVertices)
            GLES30.glBindVertexArray(0)
        }

        // Nuage
        GLES30.glUseProgram(cloudProgram)
        GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES30.glUniform1f(uPointSize, pointSize)
        GLES30.glUniform1i(uMode, colorMode)
        GLES30.glUniform2f(uZRange, zMin, zMax)
        GLES30.glBindVertexArray(cloudVao)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, cloudCount)
        GLES30.glBindVertexArray(0)
    }

    // ------------------------------------------------------------------------- GPU upload

    private fun upload() {
        val c = synchronized(lock) { cloud } ?: run { dirty = false; return }
        dirty = false

        val ids = IntArray(2)
        if (cloudVbo != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(cloudVbo), 0)
            GLES30.glDeleteVertexArrays(1, intArrayOf(cloudVao), 0)
        }
        if (guideVbo != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(guideVbo), 0)
            GLES30.glDeleteVertexArrays(1, intArrayOf(guideVao), 0)
        }

        // Nuage : x y z nx ny nz (float) + rgba (ubyte normalisé), 28 octets
        GLES30.glGenVertexArrays(1, ids, 0); cloudVao = ids[0]
        GLES30.glGenBuffers(1, ids, 0); cloudVbo = ids[0]
        GLES30.glBindVertexArray(cloudVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, cloudVbo)
        c.data.position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, c.count * PlyReader.STRIDE, c.data, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, PlyReader.STRIDE, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, PlyReader.STRIDE, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_UNSIGNED_BYTE, true, PlyReader.STRIDE, 24)
        GLES30.glBindVertexArray(0)
        cloudCount = c.count
        zMin = c.min[2]
        zMax = if (c.max[2] - c.min[2] < 1e-4f) c.min[2] + 1f else c.max[2]

        // Grille / axes
        val g = buildGuides(c)
        gridVertices = g.gridVertices
        axesVertices = g.axesVertices
        val bb = ByteBuffer.allocateDirect(g.data.size * 4).order(ByteOrder.nativeOrder())
        bb.asFloatBuffer().put(g.data)
        GLES30.glGenVertexArrays(1, ids, 0); guideVao = ids[0]
        GLES30.glGenBuffers(1, ids, 0); guideVbo = ids[0]
        GLES30.glBindVertexArray(guideVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, guideVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, g.data.size * 4, bb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private class Guides(val data: FloatArray, val gridVertices: Int, val axesVertices: Int)

    private class FloatList {
        var a = FloatArray(1024)
        var n = 0
        fun add(v: Float) {
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = v
        }
        fun vertex(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float) {
            add(x); add(y); add(z); add(r); add(g); add(b)
        }
    }

    /** Grille au sol (z = min du nuage), pas de 1 m (+ 10 cm pour les petits objets) et axes de 1 m. */
    private fun buildGuides(c: LoadedCloud): Guides {
        val list = FloatList()
        val z = c.min[2]
        val maxLines = 100
        var x0 = floor(c.min[0]) - 1f
        var x1 = ceil(c.max[0]) + 1f
        var y0 = floor(c.min[1]) - 1f
        var y1 = ceil(c.max[1]) + 1f
        if (x1 - x0 > maxLines) { val m = floor(c.centroid[0]); x0 = m - maxLines / 2; x1 = m + maxLines / 2 }
        if (y1 - y0 > maxLines) { val m = floor(c.centroid[1]); y0 = m - maxLines / 2; y1 = m + maxLines / 2 }

        val extent = max(c.max[0] - c.min[0], c.max[1] - c.min[1])
        if (extent < 3f) {
            // Grille fine de 10 cm sur l'emprise du nuage
            val mx0 = floor((c.min[0] - 0.2f) * 10f) / 10f
            val mx1 = ceil((c.max[0] + 0.2f) * 10f) / 10f
            val my0 = floor((c.min[1] - 0.2f) * 10f) / 10f
            val my1 = ceil((c.max[1] + 0.2f) * 10f) / 10f
            var i = 0
            while (mx0 + i * 0.1f <= mx1 + 1e-4f && i < 400) {
                val x = mx0 + i * 0.1f
                list.vertex(x, my0, z, 0.16f, 0.19f, 0.23f); list.vertex(x, my1, z, 0.16f, 0.19f, 0.23f)
                i++
            }
            i = 0
            while (my0 + i * 0.1f <= my1 + 1e-4f && i < 400) {
                val y = my0 + i * 0.1f
                list.vertex(mx0, y, z, 0.16f, 0.19f, 0.23f); list.vertex(mx1, y, z, 0.16f, 0.19f, 0.23f)
                i++
            }
        }
        var gx = x0
        while (gx <= x1) {
            val major = gx.toInt() % 5 == 0
            val v = if (major) 0.50f else 0.30f
            list.vertex(gx, y0, z, v, v, v + 0.03f); list.vertex(gx, y1, z, v, v, v + 0.03f)
            gx += 1f
        }
        var gy = y0
        while (gy <= y1) {
            val major = gy.toInt() % 5 == 0
            val v = if (major) 0.50f else 0.30f
            list.vertex(x0, gy, z, v, v, v + 0.03f); list.vertex(x1, gy, z, v, v, v + 0.03f)
            gy += 1f
        }
        val gridVerts = list.n / 6

        // Axes de 1 m à l'angle min du nuage : X rouge, Y vert, Z bleu
        val ox = c.min[0]; val oy = c.min[1]; val oz = c.min[2]
        list.vertex(ox, oy, oz, 1f, 0.25f, 0.25f); list.vertex(ox + 1f, oy, oz, 1f, 0.25f, 0.25f)
        list.vertex(ox, oy, oz, 0.25f, 1f, 0.35f); list.vertex(ox, oy + 1f, oz, 0.25f, 1f, 0.35f)
        list.vertex(ox, oy, oz, 0.3f, 0.55f, 1f); list.vertex(ox, oy, oz + 1f, 0.3f, 0.55f, 1f)
        val axesVerts = 6
        return Guides(list.a.copyOf(list.n), gridVerts, axesVerts)
    }

    private val CLOUD_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aColor;
uniform mat4 uMvp;
uniform float uPointSize;
uniform int uMode;
uniform vec2 uZRange;
out vec3 vColor;

vec3 turbo(float x) {
    x = clamp(x, 0.0, 1.0);
    vec4 v4 = vec4(1.0, x, x * x, x * x * x);
    vec2 v2 = v4.zw * v4.z;
    return vec3(
        dot(v4, vec4(0.13572138, 4.61539260, -42.66032258, 132.13108234)) + dot(v2, vec2(-152.94239396, 59.28637943)),
        dot(v4, vec4(0.09140261, 2.19418839, 4.84296658, -14.18503333)) + dot(v2, vec2(4.27729857, 2.82956604)),
        dot(v4, vec4(0.10667330, 12.64194608, -60.58204836, 110.36276771)) + dot(v2, vec2(-89.90310912, 27.34824973)));
}

void main() {
    gl_Position = uMvp * vec4(aPos, 1.0);
    gl_PointSize = uPointSize;
    if (uMode == 1) {
        vColor = clamp(turbo((aPos.z - uZRange.x) / (uZRange.y - uZRange.x)), 0.0, 1.0);
    } else if (uMode == 2) {
        vColor = normalize(aNormal) * 0.5 + 0.5;
    } else {
        vColor = aColor.rgb;
    }
}"""

    private val CLOUD_FS = """#version 300 es
precision mediump float;
in vec3 vColor;
out vec4 fragColor;
void main() {
    vec2 c = gl_PointCoord * 2.0 - 1.0;
    if (dot(c, c) > 1.0) discard;
    fragColor = vec4(vColor, 1.0);
}"""

    private val LINE_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aColor;
uniform mat4 uMvp;
out vec3 vColor;
void main() {
    gl_Position = uMvp * vec4(aPos, 1.0);
    vColor = aColor;
}"""

    private val LINE_FS = """#version 300 es
precision mediump float;
in vec3 vColor;
out vec4 fragColor;
void main() {
    fragColor = vec4(vColor, 1.0);
}"""
}
