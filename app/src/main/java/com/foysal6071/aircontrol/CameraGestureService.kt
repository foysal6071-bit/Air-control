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
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.hypot

class CameraGestureService : LifecycleService() {
    companion object {
        const val PREFS = "aircontrol_settings"
        const val KEY_SENSITIVITY = "cursor_sensitivity"
        const val KEY_CALIBRATE = "calibrate_cursor"
        private const val CHANNEL_ID = "aircontrol_tracking"
        private const val NOTIFICATION_ID = 41
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var handLandmarker: HandLandmarker? = null
    private var analysisExecutor: ExecutorService? = null
    private var windowManager: WindowManager? = null
    private var cursorView: CursorOverlayView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cursorX = 0f
    private var cursorY = 0f
    private var previousHandX: Float? = null
    private var previousHandY: Float? = null
    private var wasFist = false
    private var lastClickAt = 0L
    private var screenWidth = 1
    private var screenHeight = 1

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        val metrics = resources.displayMetrics
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        cursorX = screenWidth / 2f
        cursorY = screenHeight / 2f
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        showCursor()
        initializeHandLandmarker()
        startCamera()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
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
            .setContentText("Open your hand to move the cursor; make a fist to click.")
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
        } catch (_: Exception) { }
    }

    private fun initializeHandLandmarker() {
        try {
            val baseOptions = BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build()
            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.IMAGE)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.55f)
                .setMinHandPresenceConfidence(0.55f)
                .setMinTrackingConfidence(0.55f)
                .build()
            handLandmarker = HandLandmarker.createFromOptions(this, options)
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun startCamera() {
        analysisExecutor = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                cameraProvider = future.get()
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(640, 480))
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
        try {
            val bitmap = proxy.toBitmap()
            val mpImage = BitmapImageBuilder(bitmap).build()
            val imageOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(proxy.imageInfo.rotationDegrees)
                .build()
            val result = handLandmarker?.detect(mpImage, imageOptions)
            mpImage.close()
            bitmap.recycle()
            if (result != null) processResult(result)
        } catch (_: Exception) {
        } finally {
            proxy.close()
        }
    }

    private fun processResult(result: HandLandmarkerResult) {
        val hand = result.landmarks().firstOrNull()
        if (hand == null || hand.size < 21) {
            previousHandX = null
            previousHandY = null
            mainHandler.post { cursorView?.updateCursor(cursorX, cursorY, false) }
            return
        }

        val index = hand[8]
        val handX = index.x()
        val handY = index.y()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val sensitivity = prefs.getInt(KEY_SENSITIVITY, 50).coerceIn(1, 100) / 50f

        if (prefs.getBoolean(KEY_CALIBRATE, false)) {
            cursorX = screenWidth / 2f
            cursorY = screenHeight / 2f
            previousHandX = handX
            previousHandY = handY
            prefs.edit().putBoolean(KEY_CALIBRATE, false).apply()
        } else {
            val oldX = previousHandX
            val oldY = previousHandY
            if (oldX != null && oldY != null) {
                val dx = (oldX - handX) * screenWidth * sensitivity
                val dy = (handY - oldY) * screenHeight * sensitivity
                cursorX = (cursorX + dx * 0.42f).coerceIn(4f, screenWidth - 4f)
                cursorY = (cursorY + dy * 0.42f).coerceIn(4f, screenHeight - 4f)
            }
            previousHandX = handX
            previousHandY = handY
        }

        val fist = isFist(hand)
        val now = SystemClock.elapsedRealtime()
        val click = fist && !wasFist && now - lastClickAt > 550
        if (click) {
            lastClickAt = now
            AirControlAccessibilityService.click(cursorX, cursorY)
        }
        wasFist = fist
        mainHandler.post { cursorView?.updateCursor(cursorX, cursorY, fist) }
    }

    private fun isFist(hand: List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark>): Boolean {
        val palmX = (hand[0].x() + hand[5].x() + hand[9].x() + hand[13].x() + hand[17].x()) / 5f
        val palmY = (hand[0].y() + hand[5].y() + hand[9].y() + hand[13].y() + hand[17].y()) / 5f
        val tips = intArrayOf(8, 12, 16, 20)
        val pips = intArrayOf(6, 10, 14, 18)
        var curled = 0
        for (i in tips.indices) {
            val tipDistance = hypot(hand[tips[i]].x() - palmX, hand[tips[i]].y() - palmY)
            val pipDistance = hypot(hand[pips[i]].x() - palmX, hand[pips[i]].y() - palmY)
            if (tipDistance < pipDistance * 1.08f) curled++
        }
        return curled >= 3
    }

    override fun onDestroy() {
        try { cameraProvider?.unbindAll() } catch (_: Exception) { }
        try { handLandmarker?.close() } catch (_: Exception) { }
        analysisExecutor?.shutdown()
        try { cursorView?.let { windowManager?.removeView(it) } } catch (_: Exception) { }
        cursorView = null
        super.onDestroy()
    }
}
