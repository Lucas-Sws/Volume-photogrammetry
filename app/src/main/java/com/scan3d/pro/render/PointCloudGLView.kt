package com.scan3d.pro.render

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.view.GestureDetector
import android.view.MotionEvent
import com.scan3d.pro.ply.LoadedCloud
import kotlin.math.hypot

/**
 * Vue GL interactive : 1 doigt = orbite, 2 doigts = panoramique + pinch zoom, double-tap = recentrage.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PointCloudGLView(context: Context) : GLSurfaceView(context) {

    private val renderer = PointCloudRenderer()

    private val doubleTap = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                renderer.recenter()
                requestRender()
                return true
            }
        },
    )

    private var lastX = 0f
    private var lastY = 0f
    private var lastMidX = 0f
    private var lastMidY = 0f
    private var lastSpan = 0f

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setCloud(cloud: LoadedCloud) {
        renderer.setCloud(cloud)
        requestRender()
    }

    fun recenter() {
        renderer.recenter()
        requestRender()
    }

    var pointSize: Float
        get() = renderer.pointSize
        set(v) {
            if (renderer.pointSize != v) { renderer.pointSize = v; requestRender() }
        }

    var colorMode: Int
        get() = renderer.colorMode
        set(v) {
            if (renderer.colorMode != v) { renderer.colorMode = v; requestRender() }
        }

    var showGrid: Boolean
        get() = renderer.showGrid
        set(v) {
            if (renderer.showGrid != v) { renderer.showGrid = v; requestRender() }
        }

    var showAxes: Boolean
        get() = renderer.showAxes
        set(v) {
            if (renderer.showAxes != v) { renderer.showAxes = v; requestRender() }
        }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        doubleTap.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount == 2) {
                    lastMidX = (e.getX(0) + e.getX(1)) / 2f
                    lastMidY = (e.getY(0) + e.getY(1)) / 2f
                    lastSpan = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount == 1) {
                    renderer.orbit(e.x - lastX, e.y - lastY)
                    lastX = e.x; lastY = e.y
                    requestRender()
                } else if (e.pointerCount >= 2) {
                    val midX = (e.getX(0) + e.getX(1)) / 2f
                    val midY = (e.getY(0) + e.getY(1)) / 2f
                    val span = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
                    renderer.pan(midX - lastMidX, midY - lastMidY)
                    if (lastSpan > 1f && span > 1f) renderer.zoom(lastSpan / span)
                    lastMidX = midX; lastMidY = midY; lastSpan = span
                    requestRender()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Le doigt restant devient le nouveau point d'ancrage de l'orbite (pas de saut).
                val remaining = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(remaining); lastY = e.getY(remaining)
            }
        }
        return true
    }
}
