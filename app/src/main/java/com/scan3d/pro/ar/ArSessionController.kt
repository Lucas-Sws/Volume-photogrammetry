package com.scan3d.pro.ar

import android.app.Activity
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.os.SystemClock
import android.util.Log
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.RecordingConfig
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import com.scan3d.pro.processing.PointBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import java.util.Collections
import java.util.EnumSet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Cœur de la capture : cycle de vie de la session ARCore, enregistrement MP4, échantillonnage
 * de la profondeur brute (ou des points de repère en repli), sélection des keyframes,
 * indicateurs de qualité pour le HUD.
 *
 * Repère de sortie : monde ARCore (Y haut) converti en Z haut : (x, y, z) -> (x, -z, y), en mètres.
 */
class ArSessionController(private val appContext: Context) {

    companion object {
        private const val TAG = "ArSessionController"

        // Échantillonnage de profondeur
        private const val MIN_CONFIDENCE = 100          // sur 255
        private const val MIN_DEPTH_M = 0.15f
        private const val MAX_DEPTH_M = 6.0f

        // Intégration dans le nuage
        private const val INTEGRATE_MIN_INTERVAL_NS = 150_000_000L
        private const val INTEGRATE_MIN_TRANSLATION_M = 0.02f
        private const val INTEGRATE_MIN_ROTATION_RAD = 0.05f   // ~3°
        private const val INTEGRATE_MAX_ANGULAR = 1.5f         // rad/s

        // Keyframes
        private const val KEYFRAME_MIN_TRANSLATION_M = 0.08f
        private const val KEYFRAME_MIN_ROTATION_RAD = 0.14f    // ~8°
        private const val KEYFRAME_MIN_SHARPNESS = 70.0
        private const val KEYFRAME_MAX_ANGULAR = 1.0f
        private const val MAX_KEYFRAMES = 400

        // Alertes
        private const val ALERT_MAX_SPEED = 0.8f               // m/s
        private const val ALERT_MAX_ANGULAR = 1.2f             // rad/s
        private const val ALERT_MIN_SHARPNESS = 60.0
        private const val ALERT_MIN_DEPTH_RATIO = 0.015f
        private const val ALERT_MIN_FEATURES = 25
        private const val ALERT_TOO_CLOSE_M = 0.35f
        private const val ALERT_TOO_FAR_M = 5.0f

        private const val AZIMUTH_BINS = 36
    }

    // ----------------------------------------------------------------------------- état session

    private val lock = Any()
    private var session: Session? = null
    private var resumed = false
    private var userRequestedInstall = true
    private var lastRotation = -1
    private var lastWidth = 0
    private var lastHeight = 0

    @Volatile
    var depthSupported = false
        private set

    private val _status = MutableStateFlow<ArStatus>(ArStatus.Checking)
    val status: StateFlow<ArStatus> = _status.asStateFlow()

    private val _hud = MutableStateFlow(HudState())
    val hud: StateFlow<HudState> = _hud.asStateFlow()

    // ------------------------------------------------------------------------------ état capture

    private val buffer = PointBuffer()
    private val motion = MotionTracker()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val keyframeRecords: MutableList<KeyframeRecord> = Collections.synchronizedList(ArrayList())

    @Volatile private var capturing = false
    @Volatile private var recording = false
    private var hadVideo = false
    private var scanDir: File? = null
    private var captureStartMs = 0L

    private var frameIndex = 0L
    private var lastHudMs = 0L

    private var lastIntegNs = 0L
    private var lastIntegPose: PoseSnapshot? = null
    private var lastKeyframePose: PoseSnapshot? = null
    private var keyframeCount = 0

    private var sumX = 0.0
    private var sumY = 0.0
    private var sumZ = 0.0
    private val azimuthSeen = BooleanArray(AZIMUTH_BINS)
    private val seenFeatureIds = HashSet<Int>()

    private var lastSharpness = -1.0
    private var sharpnessFrame = -1L
    private var depthValidRatio = 1f
    private var featureCount = Int.MAX_VALUE
    private var depthMedian = 0f
    private var depthScratch = FloatArray(0)
    private val matrix = FloatArray(16)

    // =========================================================================== cycle de vie

    fun resume(activity: Activity) {
        synchronized(lock) {
            if (resumed) return
            try {
                if (session == null) {
                    val install = ArCoreApk.getInstance().requestInstall(activity, userRequestedInstall)
                    if (install == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                        userRequestedInstall = false
                        _status.value = ArStatus.NeedsInstall
                        return
                    }
                    val s = Session(activity)
                    configure(s)
                    session = s
                }
                session!!.resume()
                resumed = true
                lastRotation = -1
                _status.value = ArStatus.Ready
            } catch (e: UnavailableUserDeclinedInstallationException) {
                _status.value = ArStatus.Unsupported("L'installation de « Services Google Play pour la RA » a été refusée.")
            } catch (e: UnavailableDeviceNotCompatibleException) {
                _status.value = ArStatus.Unsupported("Cet appareil n'est pas compatible ARCore : l'échelle métrique est impossible.")
            } catch (e: UnavailableArcoreNotInstalledException) {
                _status.value = ArStatus.NeedsInstall
            } catch (e: UnavailableApkTooOldException) {
                _status.value = ArStatus.Unsupported("ARCore est trop ancien : mettez à jour « Services Google Play pour la RA ».")
            } catch (e: UnavailableSdkTooOldException) {
                _status.value = ArStatus.Unsupported("Cette application est trop ancienne pour la version d'ARCore installée.")
            } catch (e: CameraNotAvailableException) {
                _status.value = ArStatus.Failed("Caméra indisponible : fermez les autres applications qui l'utilisent.")
            } catch (e: SecurityException) {
                _status.value = ArStatus.Failed("Permission caméra refusée.")
            } catch (e: Exception) {
                Log.e(TAG, "Échec de création de la session ARCore", e)
                _status.value = ArStatus.Failed("Erreur ARCore : ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun pause() {
        synchronized(lock) {
            if (!resumed) return
            resumed = false
            session?.pause()
            recording = false // ARCore arrête l'enregistrement à la mise en pause (autoStopOnPause)
        }
        motion.reset()
    }

    fun destroy() {
        synchronized(lock) {
            resumed = false
            session?.close()
            session = null
        }
        ioExecutor.shutdown()
    }

    private fun configure(s: Session) {
        // Résolution CPU la plus grande disponible (<= 1920 px) à 30 fps : meilleures keyframes.
        try {
            val filter = CameraConfigFilter(s)
                .setFacingDirection(CameraConfig.FacingDirection.BACK)
                .setTargetFps(EnumSet.of(CameraConfig.TargetFps.TARGET_FPS_30))
            val best = s.getSupportedCameraConfigs(filter)
                .filter { it.imageSize.width <= 1920 }
                .maxByOrNull { it.imageSize.width.toLong() * it.imageSize.height }
            if (best != null) s.cameraConfig = best
        } catch (e: Exception) {
            Log.w(TAG, "Sélection de configuration caméra impossible, configuration par défaut", e)
        }
        val cfg = Config(s)
        cfg.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
        cfg.focusMode = Config.FocusMode.AUTO
        cfg.planeFindingMode = Config.PlaneFindingMode.DISABLED
        cfg.lightEstimationMode = Config.LightEstimationMode.DISABLED
        cfg.depthMode = if (s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
            Config.DepthMode.AUTOMATIC
        } else {
            Config.DepthMode.DISABLED
        }
        s.configure(cfg)
        depthSupported = cfg.depthMode == Config.DepthMode.AUTOMATIC
    }

    /** Appelé par le thread GL : met à jour la géométrie d'affichage puis récupère la frame. */
    fun update(textureId: Int, rotation: Int, width: Int, height: Int): Frame? {
        synchronized(lock) {
            val s = session ?: return null
            if (!resumed) return null
            return try {
                s.setCameraTextureName(textureId)
                if (rotation != lastRotation || width != lastWidth || height != lastHeight) {
                    s.setDisplayGeometry(rotation, width, height)
                    lastRotation = rotation; lastWidth = width; lastHeight = height
                }
                s.update()
            } catch (e: CameraNotAvailableException) {
                _status.value = ArStatus.Failed("Caméra indisponible.")
                null
            } catch (e: Exception) {
                Log.w(TAG, "session.update() a échoué", e)
                null
            }
        }
    }

    // ============================================================================== capture

    /** Démarre l'accumulation + l'enregistrement MP4. Retourne false si le suivi n'est pas prêt. */
    fun startCapture(dir: File): Boolean {
        val s = synchronized(lock) { if (resumed) session else null } ?: return false
        if (!_hud.value.trackingOk) return false

        buffer.clear()
        keyframeRecords.clear()
        keyframeCount = 0
        lastIntegNs = 0L
        lastIntegPose = null
        lastKeyframePose = null
        sumX = 0.0; sumY = 0.0; sumZ = 0.0
        azimuthSeen.fill(false)
        seenFeatureIds.clear()
        scanDir = dir
        File(dir, "keyframes").mkdirs()
        captureStartMs = SystemClock.elapsedRealtime()

        var rec = false
        try {
            val cfg = RecordingConfig(s)
                .setMp4DatasetFilePath(File(dir, "video.mp4").absolutePath)
                .setAutoStopOnPause(true)
            s.startRecording(cfg)
            rec = true
        } catch (e: Exception) {
            Log.w(TAG, "Enregistrement MP4 impossible : le scan continue sans vidéo", e)
        }
        recording = rec
        hadVideo = rec
        capturing = true
        return true
    }

    /** Termine la capture. Bloquant : à appeler hors du thread principal et hors du thread GL. */
    fun stopCapture(): CaptureResult {
        capturing = false
        if (recording) {
            try {
                synchronized(lock) { session?.stopRecording() }
            } catch (e: Exception) {
                Log.w(TAG, "stopRecording a échoué", e)
            }
            recording = false
        }
        try {
            ioExecutor.submit(Runnable { }).get(60, TimeUnit.SECONDS)
        } catch (e: Exception) {
            Log.w(TAG, "Attente d'écriture des keyframes interrompue", e)
        }
        val cloud = buffer.takeAll()
        return CaptureResult(
            cloud = cloud,
            keyframes = ArrayList(keyframeRecords),
            depthSource = if (depthSupported) DepthSource.RAW_DEPTH else DepthSource.FEATURES,
            durationMs = SystemClock.elapsedRealtime() - captureStartMs,
            hasVideo = hadVideo,
        )
    }

    fun abortCapture() {
        capturing = false
        if (recording) {
            try {
                synchronized(lock) { session?.stopRecording() }
            } catch (_: Exception) {
            }
            recording = false
        }
        buffer.clear()
        keyframeRecords.clear()
    }

    // =========================================================================== traitement frame

    /** Appelé par le thread GL à chaque frame, après le dessin du fond caméra. */
    fun processFrame(frame: Frame) {
        if (frame.timestamp == 0L) return
        frameIndex++
        val camera = frame.camera
        val state = camera.trackingState
        val tracking = state == TrackingState.TRACKING

        var image: Image? = null
        try {
            if (tracking) {
                val pose = camera.pose
                val snap = PoseSnapshot(pose.tx(), pose.ty(), pose.tz(), pose.qx(), pose.qy(), pose.qz(), pose.qw())
                motion.update(snap, frame.timestamp)

                val periodic = frameIndex % 3L == 0L
                image = if (capturing || periodic) acquireImage(frame) else null
                val sampler = image?.let { YuvSampler(it) }

                if (sampler != null && periodic) {
                    lastSharpness = sampler.laplacianVariance()
                    sharpnessFrame = frameIndex
                }

                val integrate = capturing && shouldIntegrate(snap, frame.timestamp)
                val camIdx = if (integrate) {
                    val p = toZUp(snap.x, snap.y, snap.z)
                    buffer.addCamera(p[0], p[1], p[2])
                } else {
                    -1
                }
                if (integrate || periodic) {
                    if (depthSupported) {
                        analyzeDepth(frame, camera, pose, sampler, integrate, camIdx)
                    } else {
                        analyzeFeatures(frame, camera, pose, sampler, integrate, camIdx)
                    }
                }
                if (integrate) markIntegrated(snap, frame.timestamp)
                if (capturing && sampler != null) maybeKeyframe(camera, pose, snap, sampler)
            } else {
                motion.reset()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Erreur de traitement de frame", e)
        } finally {
            image?.close()
        }
        emitHud(state, camera.trackingFailureReason)
    }

    private fun acquireImage(frame: Frame): Image? = try {
        frame.acquireCameraImage()
    } catch (e: NotYetAvailableException) {
        null
    } catch (e: Exception) {
        null
    }

    private fun shouldIntegrate(snap: PoseSnapshot, tsNs: Long): Boolean {
        if (buffer.isFull) return false
        if (motion.angular > INTEGRATE_MAX_ANGULAR) return false
        if (lastSharpness in 0.0..25.0) return false
        val last = lastIntegPose ?: return true
        if (tsNs - lastIntegNs < INTEGRATE_MIN_INTERVAL_NS) return false
        return snap.distanceTo(last) >= INTEGRATE_MIN_TRANSLATION_M ||
            snap.angleTo(last) >= INTEGRATE_MIN_ROTATION_RAD
    }

    private fun markIntegrated(snap: PoseSnapshot, tsNs: Long) {
        lastIntegNs = tsNs
        lastIntegPose = snap
        val n = buffer.size
        if (n > 0) {
            val cam = toZUp(snap.x, snap.y, snap.z)
            val dx = cam[0] - (sumX / n).toFloat()
            val dy = cam[1] - (sumY / n).toFloat()
            if (hypot(dx, dy) > 0.15f) {
                val a = atan2(dy.toDouble(), dx.toDouble())
                val bin = (((a + PI) / (2 * PI)) * AZIMUTH_BINS).toInt().coerceIn(0, AZIMUTH_BINS - 1)
                azimuthSeen[bin] = true
            }
        }
    }

    // --------------------------------------------------------------------------- Raw Depth

    private fun analyzeDepth(
        frame: Frame, camera: Camera, pose: Pose,
        sampler: YuvSampler?, integrate: Boolean, camIdx: Int,
    ) {
        var depthImage: Image? = null
        var confImage: Image? = null
        try {
            depthImage = frame.acquireRawDepthImage16Bits()
            confImage = frame.acquireRawDepthConfidenceImage()

            val w = depthImage.width
            val h = depthImage.height
            val dPlane = depthImage.planes[0]
            val dBuf = dPlane.buffer.order(ByteOrder.LITTLE_ENDIAN)
            val dRow = dPlane.rowStride
            val dPix = dPlane.pixelStride
            val cPlane = confImage.planes[0]
            val cBuf = cPlane.buffer
            val cRow = cPlane.rowStride
            val cPix = cPlane.pixelStride

            // Intrinsèques de l'image CPU ramenés à la résolution de la carte de profondeur.
            val intr = camera.imageIntrinsics
            val imgW = intr.imageDimensions[0].toFloat()
            val imgH = intr.imageDimensions[1].toFloat()
            val fx = intr.focalLength[0] * w / imgW
            val fy = intr.focalLength[1] * h / imgH
            val cx = intr.principalPoint[0] * w / imgW
            val cy = intr.principalPoint[1] * h / imgH

            pose.toMatrix(matrix, 0)
            val m = matrix
            if (depthScratch.size < w * h) depthScratch = FloatArray(w * h)
            var valid = 0
            val colorW = sampler?.width ?: 1
            val colorH = sampler?.height ?: 1

            for (y in 0 until h) {
                for (x in 0 until w) {
                    val mm = dBuf.getShort(y * dRow + x * dPix).toInt() and 0xFFFF
                    if (mm == 0) continue
                    val conf = cBuf.get(y * cRow + x * cPix).toInt() and 0xFF
                    if (conf < MIN_CONFIDENCE) continue
                    val d = mm * 0.001f
                    if (d < MIN_DEPTH_M || d > MAX_DEPTH_M) continue
                    depthScratch[valid++] = d
                    if (!integrate) continue

                    // Repère caméra OpenGL : x droite, y haut, -z devant. d = profondeur selon l'axe optique.
                    val xc = (x + 0.5f - cx) / fx * d
                    val yc = -(y + 0.5f - cy) / fy * d
                    val zc = -d
                    val wx = m[0] * xc + m[4] * yc + m[8] * zc + m[12]
                    val wy = m[1] * xc + m[5] * yc + m[9] * zc + m[13]
                    val wz = m[2] * xc + m[6] * yc + m[10] * zc + m[14]
                    val color = if (sampler != null) {
                        sampler.rgbAt(((x + 0.5f) / w * colorW).toInt(), ((y + 0.5f) / h * colorH).toInt())
                    } else {
                        0x808080
                    }
                    // Z haut : (x, y, z) -> (x, -z, y)
                    if (buffer.add(wx, -wz, wy, color, camIdx)) {
                        sumX += wx; sumY += -wz; sumZ += wy
                    }
                }
            }
            depthValidRatio = valid.toFloat() / (w * h)
            if (valid > 0) {
                java.util.Arrays.sort(depthScratch, 0, valid)
                val med = depthScratch[valid / 2]
                depthMedian = if (depthMedian == 0f) med else depthMedian + 0.4f * (med - depthMedian)
            }
        } catch (e: NotYetAvailableException) {
            // La profondeur n'est pas encore disponible (début de session) : pas de point sur cette frame.
        } finally {
            depthImage?.close()
            confImage?.close()
        }
    }

    // ----------------------------------------------------------- repli : points de repère

    private fun analyzeFeatures(
        frame: Frame, camera: Camera, pose: Pose,
        sampler: YuvSampler?, integrate: Boolean, camIdx: Int,
    ) {
        val inv = pose.inverse()
        val intr = camera.imageIntrinsics
        val iw = intr.imageDimensions[0].toFloat()
        val ih = intr.imageDimensions[1].toFloat()
        val fx = intr.focalLength[0]
        val fy = intr.focalLength[1]
        val cx = intr.principalPoint[0]
        val cy = intr.principalPoint[1]
        val tmp = FloatArray(3)
        frame.acquirePointCloud().use { pc ->
            val pts = pc.points
            val ids = pc.ids
            val n = pts.remaining() / 4
            featureCount = n
            var sumDepth = 0f
            var cnt = 0
            for (i in 0 until n) {
                val px = pts.get(i * 4)
                val py = pts.get(i * 4 + 1)
                val pz = pts.get(i * 4 + 2)
                val conf = pts.get(i * 4 + 3)
                inv.transformPoint(floatArrayOf(px, py, pz), 0, tmp, 0)
                val depth = -tmp[2]
                if (depth > 0.05f) {
                    sumDepth += depth; cnt++
                }
                if (!integrate || conf < 0.3f) continue
                if (depth < MIN_DEPTH_M || depth > MAX_DEPTH_M) continue
                if (!seenFeatureIds.add(ids.get(i))) continue
                val color = if (sampler != null) {
                    val u = cx + fx * tmp[0] / depth
                    val v = cy - fy * tmp[1] / depth
                    if (u >= 0f && u < iw && v >= 0f && v < ih) {
                        sampler.rgbAt((u / iw * sampler.width).toInt(), (v / ih * sampler.height).toInt())
                    } else {
                        0x808080
                    }
                } else {
                    0x808080
                }
                if (buffer.add(px, -pz, py, color, camIdx)) {
                    sumX += px; sumY += -pz; sumZ += py
                }
            }
            if (cnt > 0) {
                val med = sumDepth / cnt
                depthMedian = if (depthMedian == 0f) med else depthMedian + 0.4f * (med - depthMedian)
            }
        }
    }

    // ------------------------------------------------------------------------------ keyframes

    private fun maybeKeyframe(camera: Camera, pose: Pose, snap: PoseSnapshot, sampler: YuvSampler) {
        if (keyframeCount >= MAX_KEYFRAMES) return
        val dir = scanDir ?: return
        val last = lastKeyframePose
        if (last != null &&
            snap.distanceTo(last) < KEYFRAME_MIN_TRANSLATION_M &&
            snap.angleTo(last) < KEYFRAME_MIN_ROTATION_RAD
        ) return
        if (motion.angular > KEYFRAME_MAX_ANGULAR) return

        val sharp = if (sharpnessFrame == frameIndex) {
            lastSharpness
        } else {
            sampler.laplacianVariance().also { lastSharpness = it; sharpnessFrame = frameIndex }
        }
        if (sharp < KEYFRAME_MIN_SHARPNESS) return

        val intr = camera.imageIntrinsics
        val w = sampler.width and 1.inv()
        val h = sampler.height and 1.inv()
        val nv21 = sampler.toNv21()
        pose.toMatrix(matrix, 0)
        // Z haut : R * M avec R = [[1,0,0],[0,0,-1],[0,1,0]] ; stockage ligne par ligne.
        val m = matrix
        val c2w = floatArrayOf(
            m[0], m[4], m[8], m[12],
            -m[2], -m[6], -m[10], -m[14],
            m[1], m[5], m[9], m[13],
            0f, 0f, 0f, 1f,
        )
        keyframeCount++
        val name = "kf_%04d.jpg".format(keyframeCount)
        keyframeRecords.add(
            KeyframeRecord(
                fileName = name, width = w, height = h,
                fx = intr.focalLength[0], fy = intr.focalLength[1],
                cx = intr.principalPoint[0], cy = intr.principalPoint[1],
                cameraToWorld = c2w,
            )
        )
        lastKeyframePose = snap
        val file = File(File(dir, "keyframes"), name)
        ioExecutor.execute {
            try {
                FileOutputStream(file).use { out ->
                    YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 92, out)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Écriture de keyframe impossible : ${file.name}", e)
            }
        }
    }

    // ----------------------------------------------------------------------------------- HUD

    private fun emitHud(state: TrackingState, reason: TrackingFailureReason) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHudMs < 100) return
        lastHudMs = now

        val tracking = state == TrackingState.TRACKING
        val label = when {
            tracking -> "Tracking 6DoF OK"
            state == TrackingState.STOPPED -> "Tracking arrêté"
            reason == TrackingFailureReason.INSUFFICIENT_LIGHT -> "Tracking en pause : lumière insuffisante"
            reason == TrackingFailureReason.EXCESSIVE_MOTION -> "Tracking en pause : mouvement excessif"
            reason == TrackingFailureReason.INSUFFICIENT_FEATURES -> "Tracking en pause : texture insuffisante"
            else -> "Tracking en pause"
        }

        val alerts = EnumSet.noneOf(QualityAlert::class.java)
        if (!tracking) {
            when (reason) {
                TrackingFailureReason.INSUFFICIENT_FEATURES, TrackingFailureReason.INSUFFICIENT_LIGHT ->
                    alerts.add(QualityAlert.LOW_TEXTURE)
                TrackingFailureReason.EXCESSIVE_MOTION -> alerts.add(QualityAlert.TOO_FAST)
                else -> alerts.add(QualityAlert.TRACKING_LOST)
            }
        } else {
            if (motion.speed > ALERT_MAX_SPEED || motion.angular > ALERT_MAX_ANGULAR) alerts.add(QualityAlert.TOO_FAST)
            if (lastSharpness >= 0.0 && lastSharpness < ALERT_MIN_SHARPNESS) alerts.add(QualityAlert.BLUR)
            val lowTexture = if (depthSupported) depthValidRatio < ALERT_MIN_DEPTH_RATIO else featureCount < ALERT_MIN_FEATURES
            if (lowTexture) alerts.add(QualityAlert.LOW_TEXTURE)
            if (depthMedian > 0f && !lowTexture) {
                if (depthMedian < ALERT_TOO_CLOSE_M) alerts.add(QualityAlert.TOO_CLOSE)
                if (depthMedian > ALERT_TOO_FAR_M) alerts.add(QualityAlert.TOO_FAR)
            }
            if (buffer.isFull) alerts.add(QualityAlert.POINT_LIMIT)
        }

        val coverage = azimuthSeen.count { it } * 100 / AZIMUTH_BINS
        _hud.value = HudState(
            trackingLabel = label,
            trackingOk = tracking,
            depthSource = if (depthSupported) DepthSource.RAW_DEPTH else DepthSource.FEATURES,
            pointCount = buffer.size,
            coveragePct = coverage,
            keyframes = keyframeCount,
            elapsedSec = if (capturing) ((now - captureStartMs) / 1000).toInt() else 0,
            capturing = capturing,
            recording = recording,
            alerts = alerts,
            sharpness = if (lastSharpness < 0) 0 else lastSharpness.toInt(),
            depthMedianM = depthMedian,
        )
    }

    private fun toZUp(x: Float, y: Float, z: Float) = floatArrayOf(x, -z, y)
}
