package com.autopilotai.mobile

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import java.util.concurrent.atomic.AtomicBoolean

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private val handler = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)
    private var task = ""
    private var apiKey = ""

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotification()
        task = intent?.getStringExtra("task").orEmpty()
        apiKey = SecretStore.read(this)
        val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra("projectionData", Intent::class.java)
        else @Suppress("DEPRECATION") (intent?.getParcelableExtra("projectionData") as? Intent)
        if (resultCode != Activity.RESULT_OK || data == null || apiKey.isBlank() || task.isBlank()) {
            stopSelf(); return START_NOT_STICKY
        }
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mgr.getMediaProjection(resultCode, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, handler)
        val metrics = resources.displayMetrics
        reader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, android.graphics.PixelFormat.RGBA_8888, 2)
        display = projection?.createVirtualDisplay(
            "AutoPilotCapture", metrics.widthPixels, metrics.heightPixels,
            metrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader?.surface, null, handler
        )
        GameAccessibilityService.beginSession()
        handler.postDelayed(captureLoop, 1200)
        return START_NOT_STICKY
    }

    private val captureLoop = object : Runnable {
        override fun run() {
            if (projection == null) return
            val image = reader?.acquireLatestImage()
            if (image != null && GameAccessibilityService.isAutomationRunning() && busy.compareAndSet(false, true)) {
                try {
                    val plane = image.planes[0]
                    val paddedWidth = image.width + (plane.rowStride - plane.pixelStride * image.width) / plane.pixelStride
                    val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
                    padded.copyPixelsFromBuffer(plane.buffer)
                    val frame = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
                    padded.recycle()
                    image.close()
                    GroqVisionAgent.inspect(apiKey, task, frame) { decision ->
                        handler.post {
                            try {
                                if (projection != null && decision != null) {
                                    val dm = resources.displayMetrics
                                    val x = decision.x / 1000f * dm.widthPixels
                                    val y = decision.y / 1000f * dm.heightPixels
                                    when (decision.action) {
                                        "tap" -> GameAccessibilityService.tap(x, y)
                                        "swipe" -> GameAccessibilityService.swipe(
                                            x, y,
                                            decision.endX / 1000f * dm.widthPixels,
                                            decision.endY / 1000f * dm.heightPixels,
                                            decision.durationMs
                                        )
                                        "stop" -> {
                                            GameAccessibilityService.stopAutomation()
                                            stopService(Intent(this@CaptureService, OverlayService::class.java))
                                            stopSelf()
                                        }
                                    }
                                }
                            } finally { busy.set(false) }
                        }
                    }
                } catch (e: Exception) {
                    busy.set(false)
                    android.util.Log.e("AutoPilotAI", "Frame processing failed", e)
                }
            } else image?.close()
            if (projection != null) handler.postDelayed(this, 2600)
        }
    }

    private fun createNotification() {
        val channel = "autopilot_capture"
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(NotificationChannel(channel, "AutoPilot screen capture", NotificationManager.IMPORTANCE_LOW))
        val notification = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        val built = notification.setContentTitle("AutoPilot AI active")
            .setContentText("AI screen control is running. Stop from the floating control.")
            .setSmallIcon(android.R.drawable.ic_media_play).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(73, built, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(73, built)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        GameAccessibilityService.stopAutomation()
        GroqVisionAgent.stop()
        display?.release(); reader?.close(); projection?.stop()
        display = null; reader = null; projection = null
        super.onDestroy()
    }
}
