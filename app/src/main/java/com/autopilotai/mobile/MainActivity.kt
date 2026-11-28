package com.autopilotai.mobile

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.*
import android.media.projection.MediaProjectionManager

class MainActivity : Activity() {
    private lateinit var key: EditText
    private lateinit var task: EditText
    private lateinit var status: TextView
    private val projectionRequest = 41

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(25, 25, 25)
        window.navigationBarColor = Color.BLACK

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 22, 20, 20)
            setBackgroundColor(Color.rgb(30, 30, 30))
        }

        fun label(value: String, size: Float = 14f) {
            layout.addView(TextView(this).apply {
                text = value
                textSize = size
                setTextColor(Color.LTGRAY)
                setPadding(0, 7, 0, 7)
            })
        }

        fun button(value: String, action: () -> Unit) {
            layout.addView(Button(this).apply {
                text = value
                setOnClickListener { action() }
            }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        status = TextView(this).apply {
            text = "Status: idle"
            setTextColor(Color.rgb(100, 220, 130))
            textSize = 14f
            setPadding(0, 16, 0, 8)
        }

        label("AUTOPILOT AI", 25f)
        label("GROQ VISION • ANDROID SCREEN CONTROL")
        label("1. Save your Groq key")
        key = EditText(this).apply {
            hint = "Groq API key"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(key)

        button("SAVE ENCRYPTED KEY") {
            val value = key.text.toString().trim()
            if (!value.startsWith("gsk_") || value.length < 20) {
                setStatus("Enter a valid-looking Groq API key first.")
            } else {
                try {
                    SecretStore.save(this, value)
                    key.setText("")
                    setStatus("Encrypted key saved on this device.")
                } catch (e: Exception) {
                    setStatus("Could not save key: ${e.message}")
                }
            }
        }
        button("CLEAR SAVED KEY") {
            SecretStore.clear(this)
            key.setText("")
            setStatus("Saved key cleared.")
        }

        label("2. Describe the task")
        task = EditText(this).apply {
            hint = "Example: In this app, open the map and find the settings button."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            minLines = 3
            maxLines = 5
            gravity = android.view.Gravity.TOP
        }
        layout.addView(task)

        button("START SCREEN CONTROL") {
            if (SecretStore.read(this).isBlank()) {
                setStatus("Save your Groq API key first.")
                return@button
            }
            val goal = task.text.toString().trim()
            if (goal.isBlank()) {
                setStatus("Enter a task first.")
                return@button
            }
            if (!Settings.canDrawOverlays(this)) {
                setStatus("Allow display over other apps, then press START again.")
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                return@button
            }
            if (!isAccessibilityEnabled()) {
                setStatus("Enable AutoPilot AI in Accessibility, then return here.")
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@button
            }
            if (!GameAccessibilityService.isConnected()) {
                setStatus("Accessibility is enabled but not connected. Toggle AutoPilot AI OFF then ON in Accessibility, return here, and retry.")
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@button
            }
            SessionConfig.task = goal
            setStatus("Waiting for Android screen-capture approval...")
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            try {
                startActivityForResult(manager.createScreenCaptureIntent(), projectionRequest)
            } catch (e: Exception) {
                setStatus("Could not open screen-capture approval: ${e.message}")
            }
        }

        button("ENABLE FLOATING TASK PANEL") {
            if (!Settings.canDrawOverlays(this)) {
                setStatus("Allow display over other apps first.")
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                val overlay = Intent(this, OverlayService::class.java).putExtra("task", task.text.toString().trim())
                try {
                    startService(overlay)
                    setStatus("Floating task panel opened. Drag its title bar to move it.")
                } catch (e: Exception) {
                    setStatus("Could not open floating panel: ${e.message}")
                }
            }
        }

        button("OPEN ACCESSIBILITY SETTINGS") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("STOP ALL") {
            GameAccessibilityService.stopAutomation()
            stopService(Intent(this, CaptureService::class.java))
            stopService(Intent(this, OverlayService::class.java))
            setStatus("Stop requested.")
        }

        layout.addView(status)
        label("The floating panel has a task editor and live output. Screen images are sent to Groq for analysis. Use only in apps where automation is allowed. Stop if a login, payment, personal message, or unexpected prompt appears.")
        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun setStatus(message: String) {
        status.text = "Status: $message"
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = ComponentName(this, GameAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    @Deprecated("Deprecated by Android; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != projectionRequest) return

        if (resultCode != RESULT_OK || data == null) {
            setStatus("Screen-capture permission was not granted.")
            return
        }

        val goal = task.text.toString().trim()
        if (goal.isBlank()) {
            setStatus("Task is empty. Return to the app and enter a task.")
            return
        }

        try {
            SessionConfig.task = goal
            startService(Intent(this, OverlayService::class.java).putExtra("task", goal))
            val serviceIntent = Intent(this, CaptureService::class.java).apply {
                putExtra("resultCode", resultCode)
                putExtra("projectionData", data)
                putExtra("task", goal)
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent)
            else startService(serviceIntent)
            setStatus("Starting. Check the floating panel for live output.")
        } catch (e: Exception) {
            setStatus("Could not start screen control: ${e.javaClass.simpleName}: ${e.message}")
            stopService(Intent(this, OverlayService::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized && isAccessibilityEnabled() && GameAccessibilityService.isConnected()) {
            setStatus("Accessibility connected and ready.")
        }
    }
}
