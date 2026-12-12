package com.foysal6071.aircontrol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class AirControlAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile private var active: AirControlAccessibilityService? = null
        private val mainHandler = Handler(Looper.getMainLooper())

        fun scroll(down: Boolean) {
            val metrics = active?.resources?.displayMetrics
            val centerX = (metrics?.widthPixels ?: 1080) * 0.5f
            val screenHeight = (metrics?.heightPixels ?: 1920).toFloat()
            val fromY = if (down) screenHeight * 0.78f else screenHeight * 0.42f
            val toY = if (down) screenHeight * 0.42f else screenHeight * 0.78f
            val path = Path().apply { moveTo(centerX, fromY); lineTo(centerX, toY) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 180))
                .build()
            mainHandler.post { active?.dispatchGesture(gesture, null, null) }
        }

        fun click(x: Float, y: Float) {
            val path = Path().apply { moveTo(x, y); lineTo(x + 1f, y + 1f) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 75))
                .build()
            mainHandler.post { active?.dispatchGesture(gesture, null, null) }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        active = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }
}
