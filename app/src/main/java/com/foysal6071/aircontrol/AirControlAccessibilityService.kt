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

        fun scroll(down: Boolean) {\n            val path = Path().apply {\n                val centerX = 540f\n                val fromY = if (down) 900f else 500f\n                val toY = if (down) 500f else 900f\n                moveTo(centerX, fromY); lineTo(centerX, toY)\n            }\n            val gesture = GestureDescription.Builder()\n                .addStroke(GestureDescription.StrokeDescription(path, 0, 180))\n                .build()\n            mainHandler.post { active?.dispatchGesture(gesture, null, null) }\n        }\n\n        fun click(x: Float, y: Float) {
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
