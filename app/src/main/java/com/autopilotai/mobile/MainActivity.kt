package com.autopilotai.mobile

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.*
import android.graphics.Color
import android.text.InputType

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
                text = value; textSize = size; setTextColor(Color.LTGRAY)
                setPadding(0, 7, 0, 7)
            })
        }
        fun button(value: String, action: () -> Unit) {
            layout.addView(Button(this).apply {
                text = value; setOnClickListener { action() }
            }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        label("AUTOPILOT AI", 25f)
        label("GROQ VISION • ANDROID SCREEN CONTROL")
        key = EditText(this).apply {
            hint = "Groq API key"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(key)
        button("SAVE ENCRYPTED KEY") {
            val value = key.text.toString().trim()
            if (!value.startsWith("gsk_") || value.length < 20) {
                status.text = "Enter a valid-looking Groq API key first."
            } else {
                SecretStore.save(this, value)
                key.setText("")
                status.text = "Encrypted key saved on this device."
            }
        }
        button("CLEAR SAVED KEY") {
            SecretStore.clear(this); key.setText("")
            status.text = "Saved key cleared."
        }

        task = EditText(this).apply {
            hint = "Goal, e.g. collect coins"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            minLines = 2
        }
        layout.addView(task)

        button("START AI SESSION") {
            if (SecretStore.read(this).isBlank()) {
                status.text = "Save your Groq API key first."; return@button
            }
            if (task.text.toString().trim().isBlank()) {
                status.text = "Enter a goal first."; return@button
            }
            if (!Settings.canDrawOverlays(this)) {
                status.text = "Allow display over other apps, then press START again."
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                return@button
            }
            if (!isAccessibilityEnabled()) {
                status.text = "Enable AutoPilot AI in Accessibility, then press START again."
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@button
            }
            startService(Intent(this, OverlayService::class.java))
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(manager.createScreenCaptureIntent(), projectionRequest)
        }

        button("ENABLE FLOATING STOP") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                startService(Intent(this, OverlayService::class.java))
                status.text = "Floating STOP control enabled."
            }
        }
        button("ENABLE ACCESSIBILITY") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("STOP ALL") {
            GameAccessibilityService.stopAutomation()
            stopService(Intent(this, CaptureService::class.java))
            stopService(Intent(this, OverlayService::class.java))
            status.text = "Stopped."
        }

        status = TextView(this).apply {
            text = "Status: idle"; setTextColor(Color.rgb(100, 220, 130))
            textSize = 14f; setPadding(0, 16, 0, 8)
        }
        layout.addView(status)
        label("Screen capture is sent to Groq for visual decisions. Actions are limited to taps and swipes. Use only where automation is allowed. Stop if anything unexpected appears.")
        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = ComponentName(this, GameAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    @Deprecated("Deprecated by Android; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == projectionRequest) {
            if (resultCode == RESULT_OK && data != null) {
                val intent = Intent(this, CaptureService::class.java).apply {
                    putExtra("resultCode", resultCode)
                    putExtra("projectionData", data)
                    putExtra("task", task.text.toString().trim())
                }
                startForegroundService(intent)
                status.text = "AI session running. Floating STOP is available."
            } else {
                stopService(Intent(this, OverlayService::class.java))
                status.text = "Screen capture permission was not granted."
            }
        }
    }
}
