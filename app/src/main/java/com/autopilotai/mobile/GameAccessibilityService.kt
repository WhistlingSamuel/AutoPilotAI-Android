package com.autopilotai.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class GameAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() {
        stopAutomation()
        SessionBus.post("Android interrupted Accessibility. Automation stopped.")
    }
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        SessionBus.post("Accessibility service connected.")
    }
    override fun onDestroy() {
        if (instance === this) instance = null
        stopAutomation()
        SessionBus.post("Accessibility service disconnected.")
        super.onDestroy()
    }
    companion object {
        @Volatile private var instance: GameAccessibilityService? = null
        @Volatile private var running = false
        @Volatile private var paused = false
        private val main = Handler(Looper.getMainLooper())
        fun isConnected(): Boolean = instance != null
        fun isRunning(): Boolean = running
        fun isPaused(): Boolean = paused
        fun startAutomation(): Boolean {
            if (instance == null || !CaptureService.isCaptureActive()) return false
            paused = false
            running = true
            SessionBus.post("Automation enabled.")
            return true
        }
        fun pauseAutomation() {
            if (!running) return
            paused = true
            SessionBus.post("Automation paused.")
        }
        fun resumeAutomation(): Boolean {
            if (instance == null || !CaptureService.isCaptureActive()) return false
            running = true
            paused = false
            SessionBus.post("Automation resumed.")
            return true
        }
        fun stopAutomation() {
            running = false
            paused = false
        }
        fun tap(x: Float, y: Float): Boolean {
            val svc = instance ?: return false
            if (!running || paused) return false
            val dm = svc.resources.displayMetrics
            val px = x.coerceIn(1f, (dm.widthPixels - 2).coerceAtLeast(1).toFloat())
            val py = y.coerceIn(1f, (dm.heightPixels - 2).coerceAtLeast(1).toFloat())
            val path = Path().apply { moveTo(px, py); lineTo(px + 0.1f, py + 0.1f) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 100)).build()
            return dispatch(svc, gesture, "TAP")
        }
        fun swipe(x: Float, y: Float, endX: Float, endY: Float, duration: Long): Boolean {
            val svc = instance ?: return false
            if (!running || paused) return false
            val dm = svc.resources.displayMetrics
            fun cx(v: Float) = v.coerceIn(1f, (dm.widthPixels - 2).coerceAtLeast(1).toFloat())
            fun cy(v: Float) = v.coerceIn(1f, (dm.heightPixels - 2).coerceAtLeast(1).toFloat())
            val path = Path().apply { moveTo(cx(x), cy(y)); lineTo(cx(endX), cy(endY)) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, duration.coerceIn(200, 1000))).build()
            return dispatch(svc, gesture, "SWIPE")
        }
        private fun dispatch(svc: GameAccessibilityService, gesture: GestureDescription, label: String): Boolean {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                return svc.dispatchGesture(gesture, callback(label), main)
            }
            main.post {
                if (running && !paused && instance === svc) svc.dispatchGesture(gesture, callback(label), main)
            }
            return true
        }
        private fun callback(label: String) = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                SessionBus.post("$label gesture completed.")
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                SessionBus.post("$label gesture was cancelled by Android.")
            }
        }
    }
}
