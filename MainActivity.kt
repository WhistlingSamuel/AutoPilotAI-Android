package com.autopilotai.mobile

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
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
        window.statusBarColor = Color.rgb(25,25,25)
        window.navigationBarColor = Color.BLACK

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 24, 20, 20)
            setBackgroundColor(Color.rgb(30,30,30))
        }
        fun label(s: String, size: Float = 15f) {
            layout.addView(TextView(this).apply {
                text = s; textSize = size; setTextColor(Color.LTGRAY)
                setPadding(0, 8, 0, 8)
            })
        }
        fun button(s: String, action: () -> Unit) {
            layout.addView(Button(this).apply {
                text = s; setOnClickListener { action() }
            }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        label("AUTOPILOT AI", 24f)
        label("NATIVE ANDROID CONTROL • MOTOROLA")
        key = EditText(this).apply {
            hint = "Groq API key"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(key)
        button("SAVE GROQ KEY") {
            getSharedPreferences("secure_settings", MODE_PRIVATE).edit()
                .putString("groq_key", key.text.toString().trim()).apply()
            status.text = "Key saved on this device."
        }
        task = EditText(this).apply {
            hint = "Goal, e.g. collect coins"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        }
        layout.addView(task)
        button("ENABLE FLOATING STOP") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")))
            } else startService(Intent(this, OverlayService::class.java))
        }
        button("ENABLE ACCESSIBILITY") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("START SCREEN CAPTURE") {
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mgr.createScreenCaptureIntent(), projectionRequest)
        }
        button("STOP ALL") {
            stopService(Intent(this, CaptureService::class.java))
            stopService(Intent(this, OverlayService::class.java))
            GameAccessibilityService.stopAutomation()
            status.text = "Stopped."
        }
        status = TextView(this).apply {
            text = "Status: waiting for permissions"; setTextColor(Color.GREEN)
            textSize = 14f; setPadding(0, 18, 0, 8)
        }
        layout.addView(status)
        label("Use only in games where automation is allowed. Android will show permission prompts. Stop immediately if the game displays an unexpected dialog.")
        setContentView(ScrollView(this).apply { addView(layout) })
        key.setText(getSharedPreferences("secure_settings", MODE_PRIVATE).getString("groq_key", ""))
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == projectionRequest && resultCode == RESULT_OK && data != null) {
            val i = Intent(this, CaptureService::class.java).apply {
                putExtra("resultCode", resultCode); putExtra("projectionData", data)
                putExtra("task", task.text.toString())
            }
            startForegroundService(i)
            status.text = "Screen capture running. Use the floating STOP control."
        }
    }
}
