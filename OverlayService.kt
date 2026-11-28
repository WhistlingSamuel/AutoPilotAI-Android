package com.autopilotai.mobile

import android.app.*
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.*
import android.widget.Button

class OverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var control: Button? = null

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (control != null) return START_STICKY
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        control = Button(this).apply {
            text = "STOP"
            setTextColor(0xffffffff.toInt())
            setBackgroundColor(0xff9b2525.toInt())
            setOnClickListener {
                GameAccessibilityService.stopAutomation()
                stopService(Intent(this@OverlayService, CaptureService::class.java))
                stopSelf()
            }
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 12; y = 180 }
        windowManager?.addView(control, params)
        return START_STICKY
    }

    override fun onDestroy() {
        control?.let { windowManager?.removeView(it) }
        control = null
        super.onDestroy()
    }
}
