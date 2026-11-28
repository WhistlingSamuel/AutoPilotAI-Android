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
        fun stopAutomation() { running = false; GroqVisionAgent.stop() }
        fun pauseAutomation() { running = false }
        fun resumeAutomation() { if (instance != null) running = true }
        fun isAutomationRunning() = running
        fun beginSession() { running = true; GroqVisionAgent.start() }

        fun tap(x: Float, y: Float) {
            val svc = instance ?: return
            if (!running) return
            val dm = svc.resources.displayMetrics
            val px = x.coerceIn(1f, (dm.widthPixels - 2).toFloat())
            val py = y.coerceIn(1f, (dm.heightPixels - 2).toFloat())
            val path = Path().apply { moveTo(px, py) }
            val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 90)).build()
            svc.dispatchGesture(gesture, null, Handler(Looper.getMainLooper()))
        }

        fun swipe(x: Float, y: Float, endX: Float, endY: Float, duration: Long) {
            val svc = instance ?: return
            if (!running) return
            val dm = svc.resources.displayMetrics
            val sx = x.coerceIn(1f, (dm.widthPixels - 2).toFloat())
            val sy = y.coerceIn(1f, (dm.heightPixels - 2).toFloat())
            val ex = endX.coerceIn(1f, (dm.widthPixels - 2).toFloat())
            val ey = endY.coerceIn(1f, (dm.heightPixels - 2).toFloat())
            val path = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, duration.coerceIn(200, 900))).build()
            svc.dispatchGesture(gesture, null, Handler(Looper.getMainLooper()))
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        running = false
        GroqVisionAgent.stop()
        super.onDestroy()
    }
}
