package com.scan3d.pro.ar

import com.scan3d.pro.processing.RawCloud
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

enum class DepthSource(val label: String, val key: String) {
    RAW_DEPTH("ARCore Raw Depth", "raw_depth"),
    FEATURES("Points de repère ARCore (clairsemé, sans Depth API)", "feature_points"),
}

enum class QualityAlert(val message: String) {
    TRACKING_LOST("Tracking perdu : revenez vers une zone déjà scannée"),
    TOO_FAST("Mouvement trop rapide : ralentissez"),
    BLUR("Image floue : stabilisez l'appareil"),
    LOW_TEXTURE("Manque de texture ou de relief : éclairez / changez d'angle"),
    TOO_CLOSE("Trop proche : reculez (< 35 cm)"),
    TOO_FAR("Trop loin : approchez-vous (> 5 m)"),
    POINT_LIMIT("Limite de points atteinte : terminez le scan"),
}

sealed interface ArStatus {
    data object Checking : ArStatus
    data object NeedsInstall : ArStatus
    data object Ready : ArStatus
    data class Unsupported(val reason: String) : ArStatus
    data class Failed(val reason: String) : ArStatus
}

data class HudState(
    val trackingLabel: String = "Initialisation du suivi…",
    val trackingOk: Boolean = false,
    val depthSource: DepthSource = DepthSource.RAW_DEPTH,
    val pointCount: Int = 0,
    val coveragePct: Int = 0,
    val keyframes: Int = 0,
    val elapsedSec: Int = 0,
    val capturing: Boolean = false,
    val recording: Boolean = false,
    val alerts: Set<QualityAlert> = emptySet(),
    val sharpness: Int = 0,
    val depthMedianM: Float = 0f,
)

/** Pose caméra figée (position + quaternion) pour les comparaisons de mouvement. */
class PoseSnapshot(
    val x: Float, val y: Float, val z: Float,
    val qx: Float, val qy: Float, val qz: Float, val qw: Float,
) {
    fun distanceTo(o: PoseSnapshot): Float {
        val dx = x - o.x; val dy = y - o.y; val dz = z - o.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** Angle de rotation relatif en radians. */
    fun angleTo(o: PoseSnapshot): Float {
        val d = abs(qx * o.qx + qy * o.qy + qz * o.qz + qw * o.qw).coerceAtMost(1f)
        return 2f * acos(d)
    }
}

/** Keyframe sauvegardée, avec ses paramètres pour COLMAP / OpenMVS. */
class KeyframeRecord(
    val fileName: String,
    val width: Int,
    val height: Int,
    val fx: Float,
    val fy: Float,
    val cx: Float,
    val cy: Float,
    /** Matrice 4x4 caméra→monde, ligne par ligne, repère monde Z-up (convention caméra OpenGL). */
    val cameraToWorld: FloatArray,
)

class CaptureResult(
    val cloud: RawCloud,
    val keyframes: List<KeyframeRecord>,
    val depthSource: DepthSource,
    val durationMs: Long,
    val hasVideo: Boolean,
)
