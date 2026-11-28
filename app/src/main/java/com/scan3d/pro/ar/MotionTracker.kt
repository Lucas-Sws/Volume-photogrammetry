package com.scan3d.pro.ar

/** Vitesses linéaire (m/s) et angulaire (rad/s) lissées de la caméra. */
class MotionTracker {
    var speed = 0f
        private set
    var angular = 0f
        private set

    private var prev: PoseSnapshot? = null
    private var prevNs = 0L

    fun reset() {
        prev = null
        speed = 0f
        angular = 0f
    }

    fun update(pose: PoseSnapshot, timestampNs: Long) {
        val p = prev
        if (p != null) {
            val dt = (timestampNs - prevNs) / 1e9f
            if (dt > 1e-3f && dt < 0.5f) {
                val v = pose.distanceTo(p) / dt
                val w = pose.angleTo(p) / dt
                speed += 0.3f * (v - speed)
                angular += 0.3f * (w - angular)
            }
        }
        prev = pose
        prevNs = timestampNs
    }
}
