package com.autopilotai.mobile

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.*
import android.widget.Button
import android.widget.LinearLayout

class OverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var panel: LinearLayout? = null
    private var pauseButton: Button? = null
    private var paused = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (panel != null) return START_NOT_STICKY
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(4, 4, 4, 4)
            setBackgroundColor(0xee242424.toInt())
        }
        pauseButton = Button(this).apply {
            text = "PAUSE"
            setTextColor(0xffffffff.toInt())
            setBackgroundColor(0xff555555.toInt())
            setOnClickListener {
                paused = !paused
                if (paused) GameAccessibilityService.pauseAutomation()
                else GameAccessibilityService.resumeAutomation()
                text = if (paused) "RESUME" else "PAUSE"
            }
        }
        val stopButton = Button(this).apply {
            text = "STOP"
            setTextColor(0xffffffff.toInt())
            setBackgroundColor(0xff9b2525.toInt())
            setOnClickListener {
                GameAccessibilityService.stopAutomation()
                stopService(Intent(this@OverlayService, CaptureService::class.java))
                stopSelf()
            }
        }
        panel?.addView(pauseButton)
        panel?.addView(stopButton)

        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 12; y = 180 }
        panel?.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f
            private var moved = false
            override fun onTouch(view: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x; startY = params.y
                        touchX = event.rawX; touchY = event.rawY
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - touchX).toInt()
                        val dy = (event.rawY - touchY).toInt()
                        if (kotlin.math.abs(dx) > 5 || kotlin.math.abs(dy) > 5) moved = true
                        params.x = (startX - dx).coerceAtLeast(0)
                        params.y = (startY + dy).coerceAtLeast(0)
                        panel?.let { windowManager?.updateViewLayout(it, params) }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) view.performClick()
                        return true
                    }
                }
                return false
            }
        })
        windowManager?.addView(panel, params)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        panel?.let { windowManager?.removeView(it) }
        panel = null; pauseButton = null
        super.onDestroy()
    }
}
