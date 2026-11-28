package com.autopilotai.mobile

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {
    private lateinit var apiKeyInput: EditText
    private lateinit var taskInput: EditText
    private lateinit var status: TextView
    private lateinit var logView: TextView
    private val projectionRequest = 7301

    private val logListener: (String) -> Unit = { line ->
        runOnUiThread {
            if (::logView.isInitialized) {
                val lines = (logView.text.toString() + "\n" + line).lines().takeLast(100)
                logView.text = lines.joinToString("\n")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(22, 22, 22)
        window.navigationBarColor = Color.BLACK

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(Color.rgb(29, 29, 29))
        }

        fun addLabel(text: String, size: Float = 14f, color: Int = Color.LTGRAY) {
            root.addView(TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(color)
                setPadding(0, dp(7), 0, dp(7))
            })
        }
        fun addButton(text: String, action: () -> Unit) {
            root.addView(Button(this).apply {
                this.text = text
                isAllCaps = false
                setOnClickListener { action() }
            }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        addLabel("AUTOPILOT AI", 25f, Color.WHITE)
        addLabel("SCREEN ASSISTANT / LIVE SESSION")
        addLabel("GROQ API KEY")
        apiKeyInput = EditText(this).apply {
            hint = "gsk_..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            singleLine = true
        }
        root.addView(apiKeyInput, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        addButton("SAVE ENCRYPTED KEY") {
            val value = apiKeyInput.text.toString().trim()
            if (!value.startsWith("gsk_") || value.length < 20) {
                setStatus("Enter your Groq key first.")
            } else {
                try {
                    SecretStore.save(this, value)
                    apiKeyInput.setText("")
                    setStatus("Key encrypted and saved on this device.")
                    SessionBus.post("Groq API key saved.")
                } catch (e: Exception) {
                    setStatus("Key save failed: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }
        addButton("CLEAR SAVED KEY") {
            SecretStore.clear(this)
            apiKeyInput.setText("")
            setStatus("Saved key cleared.")
            SessionBus.post("Saved API key cleared.")
        }

        addLabel("TASK")
        taskInput = EditText(this).apply {
            hint = "Describe one clear task for the assistant..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP
            setPadding(dp(9), dp(8), dp(9), dp(8))
            setBackgroundColor(Color.rgb(48, 48, 48))
        }
        root.addView(taskInput, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        addButton("OPEN FLOATING TASK GUI") {
            if (ensureOverlayPermission()) {
                SessionConfig.task = taskInput.text.toString().trim()
                startOverlay(SessionConfig.task)
            }
        }
        addButton("START SCREEN RECORD + AI") {
            if (SecretStore.read(this).isBlank()) {
                setStatus("No saved API key. Save it first.")
                return@addButton
            }
            val task = taskInput.text.toString().trim()
            if (task.isBlank()) {
                setStatus("Write a task first.")
                return@addButton
            }
            if (!ensureOverlayPermission()) return@addButton
            if (!isAccessibilityEnabled()) {
                setStatus("AutoPilot Accessibility is not enabled. Enable it, then return here.")
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@addButton
            }
            if (!GameAccessibilityService.isConnected()) {
                setStatus("Accessibility is enabled but not connected. Toggle it off and on in Settings, then retry.")
                SessionBus.post("Start blocked: Accessibility service is not connected.")
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@addButton
            }
            SessionConfig.task = task
            startOverlay(task)
            setStatus("Waiting for Android screen-recording approval...")
            SessionBus.post("Requesting Android screen-capture permission.")
            try {
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), projectionRequest)
            } catch (e: Exception) {
                setStatus("Screen-capture prompt failed: ${e.javaClass.simpleName}: ${e.message}")
                SessionBus.post("Screen-capture request failed: ${e.message}")
            }
        }
        addButton("OPEN ACCESSIBILITY SETTINGS") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        addButton("OPEN OVERLAY PERMISSION") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        addButton("STOP ALL") {
            GameAccessibilityService.stopAutomation()
            stopService(Intent(this, CaptureService::class.java))
            setStatus("Stop requested.")
            SessionBus.post("STOP ALL pressed.")
        }

        status = TextView(this).apply {
            text = "STATUS: READY"
            setTextColor(Color.rgb(120, 220, 145))
            textSize = 14f
            setPadding(0, dp(12), 0, dp(8))
        }
        root.addView(status)
        addLabel("LIVE OUTPUT", 13f, Color.rgb(150, 210, 160))
        logView = TextView(this).apply {
            text = "Waiting for events..."
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val logScroll = ScrollView(this).apply {
            addView(logView)
            setBackgroundColor(Color.rgb(17, 17, 17))
        }
        root.addView(logScroll, LinearLayout.LayoutParams(-1, dp(190)))
        addLabel("Screen images are sent to Groq for analysis. Only use this on apps where automation is permitted. Stop on private messages, login screens, payments, or unexpected prompts.")

        setContentView(ScrollView(this).apply { addView(root) })
        SessionBus.addListener(logListener)
        SessionBus.snapshot().takeLast(60).forEach { logListener(it) }
    }

    private fun startOverlay(task: String) {
        val intent = Intent(this, OverlayService::class.java).putExtra("task", task)
        try {
            startService(intent)
            setStatus("Floating task panel opened.")
            SessionBus.post("Floating task panel started.")
        } catch (e: Exception) {
            setStatus("Floating panel failed: ${e.javaClass.simpleName}: ${e.message}")
            SessionBus.post("Overlay start failed: ${e.message}")
        }
    }

    private fun ensureOverlayPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            setStatus("Allow display over other apps, then press the button again.")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return false
        }
        return true
    }

    private fun isAccessibilityEnabled(): Boolean {
        val target = ComponentName(this, GameAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return enabled.split(':').any { it.equals(target, ignoreCase = true) }
    }

    @Deprecated("Android result callback retained for compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != projectionRequest) return
        if (resultCode != RESULT_OK || data == null) {
            setStatus("Screen-recording permission was cancelled.")
            SessionBus.post("Screen-recording permission denied or cancelled.")
            return
        }
        if (!GameAccessibilityService.isConnected()) {
            setStatus("Accessibility disconnected before start. Reconnect it in Settings.")
            SessionBus.post("Start aborted: Accessibility disconnected after permission prompt.")
            return
        }
        val task = taskInput.text.toString().trim()
        if (task.isBlank()) {
            setStatus("Task is empty.")
            return
        }
        SessionConfig.task = task
        try {
            val service = Intent(this, CaptureService::class.java).apply {
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_PROJECTION_DATA, data)
                putExtra(CaptureService.EXTRA_TASK, task)
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
            setStatus("Capture service starting. Watch LIVE OUTPUT and the floating panel.")
            SessionBus.post("Capture service launch requested.")
        } catch (e: Exception) {
            setStatus("Capture start failed: ${e.javaClass.simpleName}: ${e.message}")
            SessionBus.post("Capture service launch failed: ${e.message}")
        }
    }

    private fun setStatus(message: String) {
        if (::status.isInitialized) status.text = "STATUS: $message"
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        SessionBus.removeListener(logListener)
        super.onDestroy()
    }
}
