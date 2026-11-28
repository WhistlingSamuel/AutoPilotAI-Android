package com.autopilotai.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class GameAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { stopAutomation() }

    override fun onServiceConnected() { instance = this }

    companion object {
        @Volatile private var instance: GameAccessibilityService? = null
        @Volatile private var running = false

        fun stopAutomation() { running = false }

        // Coordinates are clamped to the visible screen. Calls are ignored unless a session is active.
        fun tap(x: Float, y: Float) {
            val svc = instance ?: return
            if (!running) return
            val dm = svc.resources.displayMetrics
            val px = x.coerceIn(1f, (dm.widthPixels - 2).toFloat())
            val py = y.coerceIn(1f, (dm.heightPixels - 2).toFloat())
            val path = Path().apply { moveTo(px, py) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 90))
                .build()
            svc.dispatchGesture(gesture, null, Handler(Looper.getMainLooper()))
        }

        fun beginSession() { running = true }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        running = false
        super.onDestroy()
    }
}
