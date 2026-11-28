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

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        SessionBus.post("Accessibility connected and ready.")
    }

    companion object {
        @Volatile private var instance: GameAccessibilityService? = null
        @Volatile private var running = false

        fun isConnected() = instance != null
        fun isAutomationRunning() = running

        fun beginSession(): Boolean {
            if (instance == null) return false
            running = true
            GroqVisionAgent.start()
            return true
        }

        fun stopAutomation() {
            running = false
            GroqVisionAgent.stop()
        }

        fun pauseAutomation() {
            running = false
        }

        fun resumeAutomation(): Boolean {
            if (instance == null) return false
            running = true
            return true
        }

        fun tap(x: Float, y: Float): Boolean {
            val svc = instance ?: return false
            if (!running) return false
            val dm = svc.resources.displayMetrics
            val px = x.coerceIn(1f, (dm.widthPixels - 2).coerceAtLeast(1).toFloat())
            val py = y.coerceIn(1f, (dm.heightPixels - 2).coerceAtLeast(1).toFloat())
            val path = Path().apply { moveTo(px, py) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 90)).build()
            return svc.dispatchGesture(gesture, null, Handler(Looper.getMainLooper()))
        }

        fun swipe(x: Float, y: Float, endX: Float, endY: Float, duration: Long): Boolean {
            val svc = instance ?: return false
            if (!running) return false
            val dm = svc.resources.displayMetrics
            fun clampX(v: Float) = v.coerceIn(1f, (dm.widthPixels - 2).coerceAtLeast(1).toFloat())
            fun clampY(v: Float) = v.coerceIn(1f, (dm.heightPixels - 2).coerceAtLeast(1).toFloat())
            val path = Path().apply {
                moveTo(clampX(x), clampY(y))
                lineTo(clampX(endX), clampY(endY))
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, duration.coerceIn(200, 900))).build()
            return svc.dispatchGesture(gesture, null, Handler(Looper.getMainLooper()))
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        running = false
        GroqVisionAgent.stop()
        SessionBus.post("Accessibility service disconnected.")
        super.onDestroy()
    }
}
