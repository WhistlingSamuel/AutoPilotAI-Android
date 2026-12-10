package com.autopilotai.mobile

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import java.io.File

class SurveyActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var packageInput: EditText
    private lateinit var profileInput: EditText
    private val pickModelRequest = 8401

    private val listener: (String) -> Unit = { line ->
        runOnUiThread {
            if (::logView.isInitialized) {
                logView.text = (logView.text.toString() + "\n" + line).lines().takeLast(80).joinToString("\n")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(20, 20, 20)
        window.navigationBarColor = Color.BLACK
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setBackgroundColor(Color.rgb(29, 29, 29))
        }
        fun label(value: String, size: Float = 13f, color: Int = Color.LTGRAY) {
            root.addView(TextView(this).apply {
                text = value; textSize = size; setTextColor(color)
                setPadding(0, dp(7), 0, dp(5))
            })
        }
        fun button(value: String, action: () -> Unit) {
            root.addView(Button(this).apply {
                text = value; isAllCaps = false; setOnClickListener { action() }
            }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        label("SURVEY TEST AGENT", 24f, Color.WHITE)
        label("LOCAL AI  /  SYNTHETIC PROFILE  /  ACCESSIBILITY")
        label("For test forms in an app you own or are authorised to test. The profile is fictional test data.")
        status = TextView(this).apply {
            text = "STATUS: WAITING FOR LOCAL MODEL"; textSize = 13f
            setTextColor(Color.rgb(130, 220, 150)); setPadding(0, dp(9), 0, dp(9))
        }
        root.addView(status)
        button("CHOOSE LOCAL AI MODEL (.litertlm)") {
            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            }
            startActivityForResult(pick, pickModelRequest)
        }
        button("OPEN ACCESSIBILITY SETTINGS") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        label("TEST APP PACKAGE NAME")
        packageInput = EditText(this).apply {
            hint = "com.example.surveytest"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            setSingleLine(true); setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(Color.rgb(48, 48, 48))
            setText(SurveyTestSettings.allowedPackage(this@SurveyActivity))
        }
        root.addView(packageInput, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        button("SAVE ALLOWED TEST APP") {
            val pkg = packageInput.text.toString().trim()
            if (!pkg.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) setStatus("Enter a valid package name.")
            else {
                SurveyTestSettings.setAllowedPackage(this, pkg)
                setStatus("Only $pkg will be scanned.")
            }
        }
        label("SYNTHETIC TEST PROFILE")
        profileInput = EditText(this).apply {
            setText(SurveyMemory.toEditorText(this@SurveyActivity))
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            minLines = 5; maxLines = 10; gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(8), dp(8), dp(8), dp(8)); setBackgroundColor(Color.rgb(48, 48, 48))
        }
        root.addView(profileInput, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        button("SAVE / CORRECT TEST MEMORY") {
            SurveyMemory.fromEditorText(this, profileInput.text.toString())
            setStatus("Synthetic test memory saved on this device.")
            SessionBus.post("Test profile manually updated.")
        }
        val autoSubmit = CheckBox(this).apply {
            text = "Allow SUBMIT / FINISH on the allowlisted test app"
            setTextColor(Color.WHITE); isChecked = SurveyTestSettings.allowSubmit(this@SurveyActivity)
            setOnCheckedChangeListener { _, checked -> SurveyTestSettings.setAllowSubmit(this@SurveyActivity, checked) }
        }
        root.addView(autoSubmit)
        button("START AUTO TESTING") {
            val pkg = SurveyTestSettings.allowedPackage(this)
            if (pkg.isBlank()) setStatus("Save the package name of your test app first.")
            else if (!SurveyBrain.isReady()) setStatus("Choose and load a local .litertlm model first.")
            else {
                SurveyTestSettings.setEnabled(this, true)
                setStatus("AUTO MODE ON — scanning only $pkg")
                SessionBus.post("Survey test automation enabled for $pkg.")
            }
        }
        button("PAUSE AUTO TESTING") {
            SurveyTestSettings.setEnabled(this, false)
            setStatus("AUTO MODE PAUSED.")
            SessionBus.post("Survey test automation paused.")
        }
        label("LIVE OUTPUT", 13f, Color.rgb(150, 210, 160))
        logView = TextView(this).apply {
            text = "No events yet."; textSize = 12f; setTextColor(Color.LTGRAY)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        root.addView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(15, 15, 15)); addView(logView)
        }, LinearLayout.LayoutParams(-1, dp(190)))
        label("The AI runs locally after the model is installed. Keep Android Accessibility enabled to let it continue when this screen is closed. Android can still stop background work. SUBMIT is off by default.")
        setContentView(ScrollView(this).apply { addView(root) })
        SessionBus.addListener(listener)
        val model = File(filesDir, "survey-model.litertlm")
        if (model.exists()) loadModel(model)
        setStatus(if (SurveyTestSettings.enabled(this)) "AUTO MODE IS ON" else "READY — choose a local model.")
    }

    private fun loadModel(file: File) {
        setStatus("Loading local model. First load can take a while...")
        SurveyBrain.load(this, file) { message ->
            runOnUiThread { setStatus(message) }
            SessionBus.post(message)
        }
    }

    @Deprecated("Document picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickModelRequest || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            val target = File(filesDir, "survey-model.litertlm")
            contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Could not open selected model." }
                target.outputStream().use { output -> input.copyTo(output) }
            }
            loadModel(target)
        } catch (e: Exception) {
            setStatus("Model copy failed: ${e.message}")
        }
    }

    private fun setStatus(value: String) {
        if (::status.isInitialized) status.text = "STATUS: $value"
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() {
        SessionBus.removeListener(listener)
        super.onDestroy()
    }
}
