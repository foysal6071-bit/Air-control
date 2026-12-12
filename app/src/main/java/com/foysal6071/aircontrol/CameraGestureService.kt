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
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.hypot

/**
 * Maps the absolute palm position to the display instead of accumulating
 * frame-to-frame fingertip deltas. This avoids cursor drift and jitter.
 */
class CameraGestureService : LifecycleService() {
    companion object {
        const val PREFS = "aircontrol_settings"
        const val KEY_SENSITIVITY = "cursor_sensitivity"
        const val KEY_CALIBRATE = "calibrate_cursor"
        const val KEY_MIRROR_CONTROL = "mirror_control"
        @Volatile var isRunning: Boolean = false
            private set
        private const val CHANNEL_ID = "aircontrol_tracking"
        private const val NOTIFICATION_ID = 41
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var handLandmarker: HandLandmarker? = null
    private var analysisExecutor: ExecutorService? = null
    private var windowManager: WindowManager? = null
    private var cursorView: CursorOverlayView? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var cursorX = 0f
    @Volatile private var cursorY = 0f
    private var smoothedX: Float? = null
    private var smoothedY: Float? = null
    private var wasFist = false
    private var wasOpenPalm = false
    private var lastClickAt = 0L
    private var lastHandSeenAt = 0L
    private var lastVideoTimestamp = 0L
    private var screenWidth = 1
    private var screenHeight = 1

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val metrics = resources.displayMetrics
        screenWidth = metrics.widthPixels.coerceAtLeast(1)
        screenHeight = metrics.heightPixels.coerceAtLeast(1)
        cursorX = screenWidth / 2f
        cursorY = screenHeight / 2f
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        showCursor()
        if (!initializeHandLandmarker()) {
            stopSelf()
            return
        }
        startCamera()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "AirControl hand tracking", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        return builder.setContentTitle("AirControl is active")
            .setContentText("Show an open palm to move the cursor; close your fist to click.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
    }

    private fun showCursor() {
        if (!android.provider.Settings.canDrawOverlays(this)) return
        val view = CursorOverlayView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        try {
            windowManager?.addView(view, params)
            cursorView = view
            view.updateCursor(cursorX, cursorY, false)
        } catch (_: Exception) {
            cursorView = null
        }
    }

    private fun initializeHandLandmarker(): Boolean {
        return try {
            val baseOptions = BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build()
            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.40f)
                .setMinHandPresenceConfidence(0.40f)
                .setMinTrackingConfidence(0.40f)
                .build()
            handLandmarker = HandLandmarker.createFromOptions(this, options)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun startCamera() {
        analysisExecutor = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                cameraProvider = future.get()
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(320, 240))
                    .setTargetRotation(windowManager?.defaultDisplay?.rotation ?: Surface.ROTATION_0)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisExecutor!!) { image -> analyzeFrame(image) }
                cameraProvider?.unbindAll()
                cameraProvider?.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (_: Exception) {
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(proxy: ImageProxy) {
        var bitmap: android.graphics.Bitmap? = null
        var mpImage: com.google.mediapipe.framework.image.MPImage? = null
        try {
            bitmap = proxy.toBitmap()
            mpImage = BitmapImageBuilder(bitmap).build()
            val imageOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(proxy.imageInfo.rotationDegrees)
                .build()
            val timestamp = maxOf(SystemClock.uptimeMillis(), lastVideoTimestamp + 1L)
            lastVideoTimestamp = timestamp
            val result = handLandmarker?.detectForVideo(mpImage, imageOptions, timestamp)
            if (result != null) processResult(result) else onHandLost()
        } catch (_: Exception) {
            // Ignore a malformed frame without terminating camera analysis.
        } finally {
            try { mpImage?.close() } catch (_: Exception) { }
            try { bitmap?.recycle() } catch (_: Exception) { }
            proxy.close()
        }
    }

    private fun processResult(result: HandLandmarkerResult) {
        val hand = result.landmarks().firstOrNull()
        if (hand == null || hand.size < 21) {
            onHandLost()
            return
        }

        lastHandSeenAt = SystemClock.elapsedRealtime()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)

        if (prefs.getBoolean(KEY_CALIBRATE, false)) {
            smoothedX = null
            smoothedY = null
            prefs.edit().putBoolean(KEY_CALIBRATE, false).apply()
        }

        val palm = palmCenter(hand)
        val sensitivity = prefs.getInt(KEY_SENSITIVITY, 50).coerceIn(1, 100)
        // Lower sensitivity uses a wider camera-space range; higher sensitivity uses a narrower range.
        val activeRange = 0.92f - ((sensitivity - 1) / 99f) * 0.48f
        // The front-camera frame axes are rotated relative to the display on this device.
        // Swap landmark axes so physical left/right controls cursor X and up/down controls Y.
        // Mirror the horizontal axis for natural front-camera movement.
        val baseX = ((1f - palm.second - 0.5f) / activeRange + 0.5f).coerceIn(0f, 1f)
        val baseY = ((1f - palm.first - 0.5f) / activeRange + 0.5f).coerceIn(0f, 1f)
        // Optional per-device correction: reverse both cursor axes without changing gesture detection.
        val mirrorControl = prefs.getBoolean(KEY_MIRROR_CONTROL, false)
        val normalizedX = if (mirrorControl) 1f - baseX else baseX
        val normalizedY = if (mirrorControl) 1f - baseY else baseY
        val targetX = normalizedX * (screenWidth - 8f) + 4f
        val targetY = normalizedY * (screenHeight - 8f) + 4f

        val oldX = smoothedX
        val oldY = smoothedY
        val movement = if (oldX != null && oldY != null) {
            hypot(targetX - oldX, targetY - oldY) / hypot(screenWidth.toFloat(), screenHeight.toFloat())
        } else 1f
        val alpha = (0.72f + movement * 2.4f).coerceIn(0.72f, 0.96f)
        val nextX = if (oldX == null) targetX else oldX + (targetX - oldX) * alpha
        val nextY = if (oldY == null) targetY else oldY + (targetY - oldY) * alpha
        smoothedX = nextX
        smoothedY = nextY
        cursorX = nextX.coerceIn(4f, screenWidth - 4f)
        cursorY = nextY.coerceIn(4f, screenHeight - 4f)

        val fist = isFist(hand)
        val openPalm = isOpenPalm(hand)
        val now = SystemClock.elapsedRealtime()
        // A click requires an open-palm state first, then a fist transition.
        if (fist && !wasFist && wasOpenPalm && now - lastClickAt > 650) {
            lastClickAt = now
            AirControlAccessibilityService.click(cursorX, cursorY)
        }
        if (openPalm) wasOpenPalm = true
        if (fist) wasOpenPalm = false
        wasFist = fist

        mainHandler.post { cursorView?.updateCursor(cursorX, cursorY, fist) }
    }

    private fun palmCenter(hand: List<NormalizedLandmark>): Pair<Float, Float> {
        val ids = intArrayOf(5, 9, 13, 17)
        var x = 0f
        var y = 0f
        for (id in ids) {
            x += hand[id].x()
            y += hand[id].y()
        }
        return Pair(x / ids.size, y / ids.size)
    }

    private fun isOpenPalm(hand: List<NormalizedLandmark>): Boolean {
        val wrist = hand[0]
        val tips = intArrayOf(8, 12, 16, 20)
        val pips = intArrayOf(6, 10, 14, 18)
        var extended = 0
        for (i in tips.indices) {
            if (distance(hand[tips[i]], wrist) > distance(hand[pips[i]], wrist) * 1.12f) extended++
        }
        return extended >= 3
    }

    private fun isFist(hand: List<NormalizedLandmark>): Boolean {
        val wrist = hand[0]
        val tips = intArrayOf(8, 12, 16, 20)
        val pips = intArrayOf(6, 10, 14, 18)
        var curled = 0
        for (i in tips.indices) {
            if (distance(hand[tips[i]], wrist) < distance(hand[pips[i]], wrist) * 1.02f) curled++
        }
        return curled >= 3
    }

    private fun distance(a: NormalizedLandmark, b: NormalizedLandmark): Float {
        return hypot(a.x() - b.x(), a.y() - b.y())
    }

    private fun onHandLost() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHandSeenAt > 250) {
            smoothedX = null
            smoothedY = null
            wasFist = false
            wasOpenPalm = false
        }
        mainHandler.post { cursorView?.updateCursor(cursorX, cursorY, false) }
    }

    override fun onDestroy() {
        isRunning = false
        try { cameraProvider?.unbindAll() } catch (_: Exception) { }
        try { handLandmarker?.close() } catch (_: Exception) { }
        analysisExecutor?.shutdown()
        try { cursorView?.let { windowManager?.removeView(it) } } catch (_: Exception) { }
        cursorView = null
        super.onDestroy()
    }
}
