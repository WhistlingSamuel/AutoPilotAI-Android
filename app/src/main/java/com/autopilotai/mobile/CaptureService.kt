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
    @Volatile private var apiKey = ""
    private var lastFrameError = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (projection != null) return START_NOT_STICKY
        try {
            createNotification()
            SessionBus.post("Capture service started. Checking permissions...")
            SessionConfig.task = intent?.getStringExtra("task")?.trim().orEmpty()
            apiKey = SecretStore.read(this)

            val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
            val data = if (Build.VERSION.SDK_INT >= 33)
                intent?.getParcelableExtra("projectionData", Intent::class.java)
            else @Suppress("DEPRECATION") (intent?.getParcelableExtra("projectionData") as? Intent)

            if (resultCode != Activity.RESULT_OK || data == null) {
                fail("Screen-capture permission data is missing. Press START and approve the Android prompt.")
                return START_NOT_STICKY
            }
            if (apiKey.isBlank()) {
                fail("No saved Groq API key. Return to the app and save it.")
                return START_NOT_STICKY
            }
            if (SessionConfig.task.isBlank()) {
                fail("Task is empty. Enter a task in the floating panel.")
                return START_NOT_STICKY
            }
            if (!GameAccessibilityService.isConnected()) {
                fail("Accessibility is enabled in Settings but Android has not connected it yet. Toggle AutoPilot Accessibility off/on, reopen the app, then retry.")
                return START_NOT_STICKY
            }

            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = mgr.getMediaProjection(resultCode, data)
            if (projection == null) {
                fail("Android did not create a screen-capture session.")
                return START_NOT_STICKY
            }
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    SessionBus.post("Android ended screen capture.")
                    stopSelf()
                }
            }, handler)

            val metrics = resources.displayMetrics
            reader = ImageReader.newInstance(
                metrics.widthPixels.coerceAtLeast(1),
                metrics.heightPixels.coerceAtLeast(1),
                android.graphics.PixelFormat.RGBA_8888, 3
            )
            display = projection?.createVirtualDisplay(
                "AutoPilotCapture", metrics.widthPixels, metrics.heightPixels,
                metrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface, null, handler
            )
            if (display == null) {
                fail("Android could not create the virtual display.")
                return START_NOT_STICKY
            }
            if (!GameAccessibilityService.beginSession()) {
                fail("Accessibility disconnected during startup. Reopen Accessibility settings and retry.")
                return START_NOT_STICKY
            }
            SessionBus.post("Screen capture active. Waiting for first frame...")
            handler.postDelayed(captureLoop, 900)
            return START_NOT_STICKY
        } catch (e: Exception) {
            fail("Startup error: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
            return START_NOT_STICKY
        }
    }

    private fun fail(message: String) {
        SessionBus.post(message)
        stopSelf()
    }

    private val captureLoop = object : Runnable {
        override fun run() {
            val activeProjection = projection ?: return
            try {
                if (!GameAccessibilityService.isAutomationRunning()) {
                    handler.postDelayed(this, 800)
                    return
                }
                val image = reader?.acquireLatestImage()
                if (image == null) {
                    if (!lastFrameError) SessionBus.post("Waiting for screen frame...")
                    lastFrameError = true
                } else if (busy.compareAndSet(false, true)) {
                    lastFrameError = false
                    val frame = try {
                        val plane = image.planes[0]
                        val paddedWidth = image.width + (plane.rowStride - plane.pixelStride * image.width) / plane.pixelStride
                        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
                        padded.copyPixelsFromBuffer(plane.buffer)
                        Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also { padded.recycle() }
                    } finally {
                        image.close()
                    }
                    SessionBus.post("Screenshot captured. Sending to Groq vision...")
                    GroqVisionAgent.inspect(apiKey, SessionConfig.task, frame) { decision ->
                        handler.post {
                            try {
                                if (projection == null || decision == null) {
                                    SessionBus.post("No AI decision returned.")
                                } else {
                                    SessionBus.post("AI: ${decision.reason.ifBlank { decision.action }}")
                                    when (decision.action) {
                                        "tap" -> {
                                            val ok = GameAccessibilityService.tap(
                                                decision.x / 1000f * resources.displayMetrics.widthPixels,
                                                decision.y / 1000f * resources.displayMetrics.heightPixels
                                            )
                                            SessionBus.post(if (ok) "Action sent: TAP." else "Tap was not dispatched; check Accessibility.")
                                        }
                                        "swipe" -> {
                                            val ok = GameAccessibilityService.swipe(
                                                decision.x / 1000f * resources.displayMetrics.widthPixels,
                                                decision.y / 1000f * resources.displayMetrics.heightPixels,
                                                decision.endX / 1000f * resources.displayMetrics.widthPixels,
                                                decision.endY / 1000f * resources.displayMetrics.heightPixels,
                                                decision.durationMs
                                            )
                                            SessionBus.post(if (ok) "Action sent: SWIPE." else "Swipe was not dispatched; check Accessibility.")
                                        }
                                        "wait" -> SessionBus.post("Waiting for a clearer screen or next frame.")
                                        "stop" -> {
                                            SessionBus.post("AI requested STOP because the screen may need your attention.")
                                            GameAccessibilityService.stopAutomation()
                                            stopService(Intent(this@CaptureService, OverlayService::class.java))
                                            stopSelf()
                                        }
                                    }
                                }
                            } finally {
                                busy.set(false)
                            }
                        }
                    }
                } else {
                    image.close()
                }
            } catch (e: Exception) {
                busy.set(false)
                SessionBus.post("Capture error: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
            }
            if (projection === activeProjection) handler.postDelayed(this, 1700)
        }
    }

    private fun createNotification() {
        val channel = "autopilot_capture"
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(channel, "AutoPilot screen capture", NotificationManager.IMPORTANCE_LOW))
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        val built = builder.setContentTitle("AutoPilot AI active")
            .setContentText("Screen capture is active. Stop from the floating panel.")
            .setSmallIcon(android.R.drawable.ic_media_play).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(73, built, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(73, built)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        GameAccessibilityService.stopAutomation()
        GroqVisionAgent.stop()
        display?.release()
        reader?.close()
        projection?.stop()
        display = null; reader = null; projection = null
        apiKey = ""
        SessionBus.post("Capture service stopped.")
        super.onDestroy()
    }
}
