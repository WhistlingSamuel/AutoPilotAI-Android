package com.autopilotai.mobile

import android.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotification()
        val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra("projectionData", Intent::class.java)
        else @Suppress("DEPRECATION") (intent?.getParcelableExtra("projectionData") as? Intent)
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelf(); return START_NOT_STICKY
        }
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mgr.getMediaProjection(resultCode, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, handler)

        val metrics = resources.displayMetrics
        reader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, 1, 2)
        display = projection?.createVirtualDisplay(
            "AutoPilotCapture", metrics.widthPixels, metrics.heightPixels,
            metrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader?.surface, null, handler
        )
        GameAccessibilityService.beginSession()
        handler.postDelayed(captureLoop, 1800)
        return START_NOT_STICKY
    }

    private val captureLoop = object : Runnable {
        override fun run() {
            val image = reader?.acquireLatestImage()
            if (image != null) {
                try {
                    val plane = image.planes[0]
                    val bitmap = Bitmap.createBitmap(
                        image.width + (plane.rowStride - plane.pixelStride * image.width) / plane.pixelStride,
                        image.height, Bitmap.Config.ARGB_8888
                    )
                    bitmap.copyPixelsFromBuffer(plane.buffer)
                    Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height).recycle()
                    bitmap.recycle()
                } finally { image.close() }
            }
            if (projection != null) handler.postDelayed(this, 1800)
        }
    }

    private fun createNotification() {
        val channel = "autopilot_capture"
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(NotificationChannel(channel, "AutoPilot screen capture", NotificationManager.IMPORTANCE_LOW))
        val notification = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        startForeground(73, notification.setContentTitle("AutoPilot AI active")
            .setContentText("Screen capture is running. Stop it from the app or floating control.")
            .setSmallIcon(android.R.drawable.ic_media_play).build())
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        GameAccessibilityService.stopAutomation()
        display?.release(); reader?.close(); projection?.stop()
        display = null; reader = null; projection = null
        super.onDestroy()
    }
}
