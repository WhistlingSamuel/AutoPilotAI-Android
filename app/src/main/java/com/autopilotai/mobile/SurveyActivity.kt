package com.autopilotai.mobile

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import com.autopilotai.mobile.R
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class SurveyActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var downloadButton: Button
    private lateinit var memoryInput: EditText
    private val worker = Executors.newSingleThreadExecutor()
    private val modelFile by lazy { File(filesDir, "survey-model.litertlm") }

    private val listener: (String) -> Unit = { line ->
        runOnUiThread {
            if (::logView.isInitialized) {
                logView.text = (logView.text.toString() + "\n" + line).lines().takeLast(70).joinToString("\n")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(18, 18, 18)
        window.navigationBarColor = Color.BLACK
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(18))
            setBackgroundColor(Color.rgb(27, 27, 27))
        }
        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_survey_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(76), dp(76)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        root.addView(TextView(this).apply {
            text = "SURVEY TEST AGENT"; textSize = 21f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setPadding(0, dp(5), 0, dp(3))
        })
        root.addView(TextView(this).apply {
            text = "OFFLINE AI  •  AUTO-DETECT  •  LOCAL MEMORY"; textSize = 11f
            gravity = Gravity.CENTER; setTextColor(Color.LTGRAY); setPadding(0, 0, 0, dp(12))
        })
        status = TextView(this).apply {
            text = "STATUS: READY"; textSize = 13f; setTextColor(Color.rgb(130, 220, 150))
            setPadding(dp(8), dp(10), dp(8), dp(10)); setBackgroundColor(Color.rgb(17, 17, 17))
        }
        root.addView(status)
        downloadButton = Button(this).apply {
            text = "DOWNLOAD FREE OFFLINE AI (~586 MB)"; isAllCaps = false
            setOnClickListener { if (modelFile.exists() && modelFile.length() > MIN_MODEL_BYTES) loadModel() else downloadModel() }
        }
        root.addView(downloadButton, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(Button(this).apply {
            text = "ENABLE FLOATING AGENT"; isAllCaps = false
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                setStatus("Enable Survey Test Agent in Accessibility. The floating button will appear.")
            }
        }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(Button(this).apply {
            text = "PAUSE AUTOMATION"; isAllCaps = false
            setOnClickListener {
                SurveyTestSettings.setEnabled(this@SurveyActivity, false)
                SurveyTestSettings.clearTarget(this@SurveyActivity)
                SessionBus.post("Automation paused.")
                setStatus("PAUSED")
            }
        }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(TextView(this).apply {
            text = "LOCAL TEST MEMORY"; textSize = 12f; setTextColor(Color.rgb(160, 210, 165))
            setPadding(0, dp(14), 0, dp(5))
        })
        memoryInput = EditText(this).apply {
            setText(SurveyMemory.toEditorText(this@SurveyActivity))
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); minLines = 4; maxLines = 8
            gravity = Gravity.TOP; textSize = 13f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(9), dp(8), dp(9), dp(8)); setBackgroundColor(Color.rgb(43, 43, 43))
        }
        root.addView(memoryInput, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(Button(this).apply {
            text = "SAVE MEMORY / CORRECTIONS"; isAllCaps = false
            setOnClickListener {
                SurveyMemory.fromEditorText(this@SurveyActivity, memoryInput.text.toString())
                SessionBus.post("Local test memory saved.")
                setStatus("Memory saved on this phone.")
            }
        }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(TextView(this).apply {
            text = "LIVE ACTIVITY"; textSize = 12f; setTextColor(Color.rgb(160, 210, 165))
            setPadding(0, dp(14), 0, dp(5))
        })
        logView = TextView(this).apply {
            text = "Waiting for the agent..."; textSize = 12f; setTextColor(Color.LTGRAY)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        root.addView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(13, 13, 13)); addView(logView)
        }, LinearLayout.LayoutParams(-1, dp(150)))
        root.addView(TextView(this).apply {
            text = "Download once while online; the AI then runs offline. Enable Accessibility, open your test app, and tap ARM in the floating panel. It automatically locks onto that app. Use only test forms you own or are authorised to test. Personal details are left blank unless you enter them yourself."
            textSize = 11f; setTextColor(Color.GRAY); setPadding(0, dp(10), 0, 0)
        })
        setContentView(ScrollView(this).apply { addView(root) })
        SessionBus.addListener(listener)
        if (modelFile.exists() && modelFile.length() > MIN_MODEL_BYTES) loadModel()
        else setStatus("READY — download the offline AI once.")
    }

    private fun downloadModel() {
        downloadButton.isEnabled = false
        downloadButton.text = "DOWNLOADING MODEL..."
        setStatus("Downloading Qwen3 0.6B from Hugging Face. About 586 MB.")
        SessionBus.post("Downloading local Qwen3 model (about 586 MB).")
        worker.execute {
            val temp = File(filesDir, "survey-model.download")
            try {
                temp.delete()
                val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000; readTimeout = 60000; instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "SurveyTestAgent-Android")
                }
                connection.connect()
                require(connection.responseCode in 200..299) { "Download server returned HTTP " + connection.responseCode }
                val expected = connection.contentLengthLong
                require(expected <= 0L || expected in MIN_MODEL_BYTES..MAX_MODEL_BYTES) { "Unexpected model size: " + expected + " bytes." }
                var total = 0L
                connection.inputStream.use { input ->
                    temp.outputStream().buffered().use { output ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            total += count
                            if (total % (8L * 1024 * 1024) < buffer.size) {
                                val progress = if (expected > 0L) (total * 100 / expected).toInt().toString() + "%" else (total / (1024L * 1024L)).toString() + " MB"
                                runOnUiThread { setStatus("DOWNLOADING OFFLINE AI: " + progress) }
                            }
                        }
                    }
                }
                connection.disconnect()
                require((expected <= 0L || total == expected) && total in MIN_MODEL_BYTES..MAX_MODEL_BYTES) { "Download incomplete or size mismatch." }
                if (modelFile.exists()) modelFile.delete()
                check(temp.renameTo(modelFile)) { "Could not save model to app storage." }
                runOnUiThread {
                    downloadButton.isEnabled = true
                    downloadButton.text = "LOAD OFFLINE AI"
                    setStatus("Download complete. Loading model...")
                    loadModel()
                }
            } catch (e: Exception) {
                temp.delete()
                runOnUiThread {
                    downloadButton.isEnabled = true
                    downloadButton.text = "RETRY MODEL DOWNLOAD"
                    setStatus("Download failed: " + (e.message ?: e.javaClass.simpleName))
                }
                SessionBus.post("Model download failed: " + e.message)
            }
        }
    }

    private fun loadModel() {
        downloadButton.isEnabled = false
        downloadButton.text = "LOADING AI..."
        setStatus("Loading local AI. First load may take a while.")
        SurveyBrain.load(this, modelFile) { message ->
            runOnUiThread {
                setStatus(message)
                downloadButton.isEnabled = true
                downloadButton.text = if (SurveyBrain.isReady()) "OFFLINE AI READY" else "RETRY LOAD AI"
            }
            SessionBus.post(message)
        }
    }

    private fun setStatus(value: String) { if (::status.isInitialized) status.text = "STATUS: " + value }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { SessionBus.removeListener(listener); worker.shutdown(); super.onDestroy() }

    companion object {
        private const val MODEL_URL = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm"
        private const val MIN_MODEL_BYTES = 500L * 1024L * 1024L
        private const val MAX_MODEL_BYTES = 650L * 1024L * 1024L
    }
}