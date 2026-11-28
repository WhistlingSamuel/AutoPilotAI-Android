package com.autopilotai.mobile

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "capture_result_code"
        const val EXTRA_PROJECTION_DATA = "capture_projection_data"
        const val EXTRA_TASK = "capture_task"
        private const val NOTIFICATION_ID = 7302
        private const val CHANNEL_ID = "autopilot_screen_capture"
        private const val MIN_REQUEST_INTERVAL_MS = 20000L
        @Volatile private var captureActive = false
        fun isCaptureActive(): Boolean = captureActive
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private val main = Handler(Looper.getMainLooper())
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val requestBusy = AtomicBoolean(false)
    @Volatile private var apiKey: String = ""
    @Volatile private var lastRequestAt = 0L
    private var noFrameReported = false
    private var tearingDown = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (projection != null) {
            intent?.getStringExtra(EXTRA_TASK)?.let { SessionConfig.setTask(it) }
            SessionBus.post("Capture service is already active.")
            return START_NOT_STICKY
        }

        try {
            startCaptureNotification()
            SessionBus.post("Capture service started. Validating setup...")
            SessionConfig.setTask(intent?.getStringExtra(EXTRA_TASK).orEmpty())
            apiKey = SecretStore.read(this)

            if (!apiKey.startsWith("gsk_")) return fail("No valid-looking Groq API key is saved. Return to the app and save your Groq key.")
            if (SessionConfig.task.isBlank()) return fail("Task is empty. Type a task before starting.")
            if (!GameAccessibilityService.isConnected()) {
                return fail("Accessibility is not connected. Re-enable AutoPilot AI in Android Accessibility settings.")
            }

            val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                ?: Activity.RESULT_CANCELED
            val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                intent?.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(EXTRA_PROJECTION_DATA) as? Intent
            }
            if (resultCode != Activity.RESULT_OK || data == null) {
                return fail("Screen-capture approval data is missing. Press START and approve Android's prompt.")
            }

            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
                ?: return fail("Android did not create a MediaProjection session.")

            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    SessionBus.post("Android stopped screen capture.")
                    stopSelf()
                }
            }, main)

            val metrics = resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            captureThread = HandlerThread("AutoPilot-Capture").also { it.start() }
            captureHandler = Handler(captureThread!!.looper)
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader?.setOnImageAvailableListener({ source -> onFrameAvailable(source) }, captureHandler)

            virtualDisplay = projection?.createVirtualDisplay(
                "AutoPilotAI-Screen",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface,
                null,
                main
            )
            if (virtualDisplay == null) return fail("Android failed to create the virtual display.")
            captureActive = true
            SessionBus.post("Capture pipeline attached to the display. Waiting for screenshot frames...")

            SessionConfig.onTaskChanged = {
                lastRequestAt = 0L
                GroqVisionAgent.cancelCurrentRequest()
            }
            GroqVisionAgent.resetSession()
            if (!GameAccessibilityService.startAutomation()) {
                return fail("Accessibility disconnected while starting. Reconnect it and try again.")
            }
            noFrameReported = false
            SessionBus.post("Screen capture is active (${width}x$height). Open the app you described.")
            SessionBus.post("Groq Qwen vision loop ready. Free-tier quotas apply; scans are spaced to reduce rate-limit errors.")
            return START_NOT_STICKY
        } catch (e: Exception) {
            return fail("Startup exception: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
        }
    }

    private fun onFrameAvailable(source: ImageReader) {
        val image: Image = try {
            source.acquireLatestImage() ?: run {
                if (!noFrameReported) {
                    noFrameReported = true
                    SessionBus.post("Waiting for the first screen frame...")
                }
                return
            }
        } catch (e: Exception) {
            SessionBus.post("ImageReader error: ${e.message}")
            return
        }

        if (!GameAccessibilityService.isRunning() || GameAccessibilityService.isPaused()) {
            image.close()
            return
        }
        if (!requestBusy.compareAndSet(false, true)) {
            image.close()
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (now - lastRequestAt < MIN_REQUEST_INTERVAL_MS) {
            requestBusy.set(false)
            image.close()
            return
        }
        lastRequestAt = now

        val bitmap = try {
            imageToBitmap(image)
        } catch (e: Exception) {
            requestBusy.set(false)
            SessionBus.post("Screenshot conversion failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        } finally {
            image.close()
        }
        if (bitmap == null) return

        noFrameReported = false
        val (taskSnapshot, revisionSnapshot) = SessionConfig.snapshotTask()
        SessionBus.post("Screen scanned. Sending screenshot to Groq Vision...")
        GroqVisionAgent.inspect(apiKey, taskSnapshot, revisionSnapshot, bitmap) { result ->
            main.post {
                requestBusy.set(false)
                if (projection == null || !GameAccessibilityService.isRunning() || GameAccessibilityService.isPaused()) {
                    return@post
                }
                if (revisionSnapshot != SessionConfig.taskRevision) {
                    SessionBus.post("Old scan discarded. The updated task is active; analysing a fresh screenshot.")
                    return@post
                }
                handleAgentResult(result)
            }
        }
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val paddedWidth = image.width + (rowStride - pixelStride * image.width) / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        val buffer = plane.buffer
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    private fun handleAgentResult(result: GroqVisionAgent.AgentResult) {
        if (result.error != null) {
            SessionBus.post("AI REQUEST ERROR: ${result.error}")
            return
        }
        val decision = result.decision
        if (decision == null) {
            SessionBus.post("AI returned no decision. Waiting for the next frame.")
            return
        }
        SessionBus.post("AI decision: ${decision.action.uppercase()} | confidence ${"%.2f".format(decision.confidence)} | ${decision.reason}")

        val metrics = resources.displayMetrics
        fun px(value: Float, extent: Int) = value / 1000f * extent.toFloat()

        when (decision.action) {
            "tap" -> {
                val sent = GameAccessibilityService.tap(px(decision.x, metrics.widthPixels), px(decision.y, metrics.heightPixels))
                SessionBus.post(if (sent) "TAP dispatched to Android." else "TAP failed: Accessibility is not ready.")
            }
            "swipe" -> {
                val sent = GameAccessibilityService.swipe(
                    px(decision.x, metrics.widthPixels),
                    px(decision.y, metrics.heightPixels),
                    px(decision.endX, metrics.widthPixels),
                    px(decision.endY, metrics.heightPixels),
                    decision.durationMs
                )
                SessionBus.post(if (sent) "SWIPE dispatched to Android." else "SWIPE failed: Accessibility is not ready.")
            }
            "wait" -> SessionBus.post("AI is waiting. It will inspect the next frame.")
            "stop" -> {
                SessionBus.post("AI requested STOP: ${decision.reason}")
                GameAccessibilityService.stopAutomation()
                stopSelf()
            }
        }
    }

    private fun fail(message: String): Int {
        SessionBus.post("START ERROR: $message")
        stopSelf()
        return START_NOT_STICKY
    }

    private fun startCaptureNotification() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "AutoPilot screen capture", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        val notification = builder
            .setContentTitle("AutoPilot AI screen session")
            .setContentText("Screen capture is active. Stop it from the floating panel.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        tearingDown = true
        captureActive = false
        GameAccessibilityService.stopAutomation()
        requestBusy.set(false)
        reader?.setOnImageAvailableListener(null, null)
        captureHandler?.removeCallbacksAndMessages(null)
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        virtualDisplay?.release()
        reader?.close()
        projection?.let { runCatching { it.stop() } }
        virtualDisplay = null
        reader = null
        projection = null
        apiKey = ""
        SessionConfig.onTaskChanged = null
        SessionBus.post("Capture service stopped.")
        if (Build.VERSION.SDK_INT >= 24) {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(NOTIFICATION_ID)
        }
        super.onDestroy()
    }
}
