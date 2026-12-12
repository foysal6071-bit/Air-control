package com.foysal6071.aircontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

/** Eye-only pipeline. Hand tracking is never started alongside this service. */
class EyeControlService : LifecycleService() {
    companion object {
        const val KEY_CALIBRATE = "calibrate_eye_center"
        private const val KEY_CENTER_X = "eye_center_x"
        private const val KEY_CENTER_Y = "eye_center_y"
        @Volatile var isRunning = false
            private set
        private const val CHANNEL = "aircontrol_eye_tracking"
        private const val NOTIFICATION_ID = 42
    }

    private var provider: ProcessCameraProvider? = null
    private var landmarker: FaceLandmarker? = null
    private var executor: ExecutorService? = null
    private var wm: WindowManager? = null
    private var cursor: CursorOverlayView? = null
    private val main = Handler(Looper.getMainLooper())
    private var width = 1
    private var height = 1
    private var lastTimestamp = 0L
    private var smoothX: Float? = null
    private var smoothY: Float? = null
    private var eyesClosed = false
    private var firstBlinkAt = 0L
    private var lastClickAt = 0L
    private var scrollSince = 0L
    private var lastScrollAt = 0L
    private var lastFaceAt = 0L
    @Volatile private var x = 0f
    @Volatile private var y = 0f

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        val metrics = resources.displayMetrics
        width = metrics.widthPixels.coerceAtLeast(1)
        height = metrics.heightPixels.coerceAtLeast(1)
        x = width / 2f
        y = height / 2f
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val channel = NotificationChannel(CHANNEL, "AirControl eye tracking", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("AirControl Eye Control is active")
            .setContentText("Look to move; blink twice to click.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        else startForeground(NOTIFICATION_ID, notification)
        showCursor()
        try {
            val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(1)
                .setMinFaceDetectionConfidence(0.55f)
                .setMinFacePresenceConfidence(0.55f)
                .setMinTrackingConfidence(0.55f)
                .build()
            landmarker = FaceLandmarker.createFromOptions(this, options)
        } catch (_: Exception) { stopSelf(); return }
        startCamera()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    private fun showCursor() {
        if (!android.provider.Settings.canDrawOverlays(this)) return
        val v = CursorOverlayView(this)
        val p = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        try { wm?.addView(v, p); cursor = v; v.updateCursor(x, y, false) } catch (_: Exception) { cursor = null }
    }

    private fun startCamera() {
        executor = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                provider = future.get()
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(320, 240))
                    .setTargetRotation(wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(executor!!) { analyze(it) }
                provider?.unbindAll()
                provider?.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (_: Exception) { stopSelf() }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(proxy: ImageProxy) {
        var bitmap: android.graphics.Bitmap? = null
        var image: com.google.mediapipe.framework.image.MPImage? = null
        try {
            bitmap = proxy.toBitmap()
            image = BitmapImageBuilder(bitmap).build()
            val options = ImageProcessingOptions.builder().setRotationDegrees(proxy.imageInfo.rotationDegrees).build()
            val timestamp = maxOf(SystemClock.uptimeMillis(), lastTimestamp + 1)
            lastTimestamp = timestamp
            val result = landmarker?.detectForVideo(image, options, timestamp)
            if (result != null) process(result)
        } catch (_: Exception) {
            // A bad frame is skipped; the analyzer continues with the latest frame.
        } finally {
            try { image?.close() } catch (_: Exception) {}
            try { bitmap?.recycle() } catch (_: Exception) {}
            proxy.close()
        }
    }

    private fun process(result: FaceLandmarkerResult) {
        val face = result.faceLandmarks().firstOrNull() ?: run {
            if (SystemClock.elapsedRealtime() - lastFaceAt > 350) { smoothX = null; smoothY = null; firstBlinkAt = 0L }
            return
        }
        if (face.size < 478) return
        lastFaceAt = SystemClock.elapsedRealtime()

        // Average iris centers relative to each eye's corners and eyelid opening.
        val left = eyeRatio(face, 468, 33, 133, 159, 145)
        val right = eyeRatio(face, 473, 362, 263, 386, 374)
        var gx = ((left.first + right.first) * 0.5f - 0.5f) * 2.0f
        var gy = ((left.second + right.second) * 0.5f - 0.5f) * 2.0f
        // Map a conservative central gaze range to the display; calibration/centering prevents edge jumps.
        val prefs = getSharedPreferences(CameraGestureService.PREFS, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_CALIBRATE, false)) {
            prefs.edit().putFloat(KEY_CENTER_X, gx).putFloat(KEY_CENTER_Y, gy).putBoolean(KEY_CALIBRATE, false).apply()
            smoothX = null; smoothY = null
        }
        gx -= prefs.getFloat(KEY_CENTER_X, 0f)
        gy -= prefs.getFloat(KEY_CENTER_Y, 0f)
        val sensitivity = prefs.getInt(CameraGestureService.KEY_SENSITIVITY, 50).coerceIn(1, 100)
        val range = 0.72f - (sensitivity - 1) / 99f * 0.28f
        var nx = (0.5f + gx / range * 0.5f).coerceIn(0f, 1f)
        var ny = (0.5f + gy / range * 0.5f).coerceIn(0f, 1f)
        if (prefs.getBoolean(CameraGestureService.KEY_MIRROR_CONTROL, false)) { nx = 1f - nx; ny = 1f - ny }
        val tx = 4f + nx * (width - 8f)
        val ty = 4f + ny * (height - 8f)
        val oldX = smoothX
        val oldY = smoothY
        val dx = if (oldX == null || oldY == null) 1f else hypot(tx - oldX, ty - oldY) / hypot(width.toFloat(), height.toFloat())
        val alpha = (0.68f + dx * 2.0f).coerceIn(0.68f, 0.90f)
        x = if (oldX == null) tx else oldX + (tx - oldX) * alpha
        y = if (oldY == null) ty else oldY + (ty - oldY) * alpha
        smoothX = x; smoothY = y

        val now = SystemClock.elapsedRealtime()
        val closed = left.third < 0.16f && right.third < 0.16f
        if (closed && !eyesClosed) {
            if (firstBlinkAt != 0L && now - firstBlinkAt in 90L..650L && now - lastClickAt > 700L) {
                lastClickAt = now
                firstBlinkAt = 0L
                AirControlAccessibilityService.click(x, y)
            } else {
                firstBlinkAt = now
            }
        }
        if (!closed && firstBlinkAt != 0L && now - firstBlinkAt > 650L) firstBlinkAt = 0L
        eyesClosed = closed

        // A deliberate sustained extreme gaze triggers one small scroll, not a continuous stream.
        val extreme = when { gy < -0.68f -> -1; gy > 0.68f -> 1; else -> 0 }
        if (extreme == 0) scrollSince = 0L
        else {
            if (scrollSince == 0L) scrollSince = now
            if (now - scrollSince > 420L && now - lastScrollAt > 900L) {
                lastScrollAt = now
                AirControlAccessibilityService.scroll(extreme > 0)
                scrollSince = now
            }
        }
        main.post { cursor?.updateCursor(x, y, false) }
    }

    // Returns horizontal iris ratio, vertical iris ratio and normalized eye opening.
    private fun eyeRatio(points: List<NormalizedLandmark>, iris: Int, outer: Int, inner: Int, upper: Int, lower: Int): Triple<Float, Float, Float> {
        val a = points[outer]; val b = points[inner]; val center = points[iris]
        val leftX = minOf(a.x(), b.x()); val rightX = maxOf(a.x(), b.x())
        val topY = (points[upper].y() + points[upper + 1].y()) * 0.5f
        val bottomY = (points[lower].y() + points[lower - 1].y()) * 0.5f
        val horizontal = ((center.x() - leftX) / (rightX - leftX).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
        val vertical = ((center.y() - topY) / (bottomY - topY).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
        val opening = abs(bottomY - topY) / abs(b.x() - a.x()).coerceAtLeast(0.001f)
        return Triple(horizontal, vertical, opening)
    }

    override fun onDestroy() {
        isRunning = false
        try { provider?.unbindAll() } catch (_: Exception) {}
        try { landmarker?.close() } catch (_: Exception) {}
        executor?.shutdown()
        try { cursor?.let { wm?.removeView(it) } } catch (_: Exception) {}
        cursor = null
        super.onDestroy()
    }
}
