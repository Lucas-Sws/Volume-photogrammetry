package com.scan3d.pro.ui.capture

import android.opengl.GLSurfaceView
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.scan3d.pro.ar.ArRenderer
import com.scan3d.pro.ar.ArSessionController

/** Prévisualisation caméra ARCore plein écran dans Compose. */
@Composable
fun ArGlView(controller: ArSessionController, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = remember {
        GLSurfaceView(context).apply {
            val self = this
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(ArRenderer(controller) { self.display?.rotation ?: Surface.ROTATION_0 })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setWillNotDraw(false)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { view.onResume() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { view.onPause() }
    AndroidView(factory = { view }, modifier = modifier)
}
