package com.scan3d.pro.ar

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Renderer GL de la prévisualisation : fond caméra ARCore + traitement de chaque frame. */
class ArRenderer(
    private val controller: ArSessionController,
    private val rotationProvider: () -> Int,
) : GLSurfaceView.Renderer {

    private val background = BackgroundRenderer()
    private var width = 1
    private var height = 1

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        background.createOnGlThread()
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        GLES30.glViewport(0, 0, w, h)
        width = w
        height = h
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val frame = controller.update(background.textureId, rotationProvider(), width, height) ?: return
        background.draw(frame)
        controller.processFrame(frame)
    }
}
