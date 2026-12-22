package com.autopilotai.mobile

import android.app.Activity
import android.app.AlertDialog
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
    private lateinit var memoryStatus: TextView
    private val worker = Executors.newSingleThreadExecutor()
    private val modelFile by lazy { File(filesDir, "survey-model.litertlm") }

    private val listener: (String) -> Unit = { line ->
        runOnUiThread {
            if (::logView.isInitialized) {
                logView.text = (logView.text.toString() + "\n" + line).lines().takeLast(45).joinToString("\n")
            }
            if (::memoryStatus.isInitialized && (line.contains("profile fact", true) || line.contains("memory learned", true))) {
                updateMemoryStatus()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(18, 18, 18)
        window.navigationBarColor = Color.BLACK

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(18))
            setBackgroundColor(Color.rgb(27, 27, 27))
        }

        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_survey_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(68), dp(68)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        root.addView(TextView(this).apply {
            text = "AUTOPILOT AI"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(5), 0, dp(2))
        })
        root.addView(TextView(this).apply {
            text = "VISUAL AGENT  •  OFFLINE AI  •  LOCAL MEMORY"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.LTGRAY)
            setPadding(0, 0, 0, dp(13))
        })

        status = TextView(this).apply {
            text = "STATUS: READY"
            textSize = 13f
            setTextColor(Color.rgb(130, 220, 150))
            setPadding(dp(10), dp(11), dp(10), dp(11))
            setBackgroundColor(Color.rgb(17, 17, 17))
        }
        root.addView(status)

        downloadButton = Button(this).apply {
            text = "DOWNLOAD FREE OFFLINE AI (~586 MB)"
            isAllCaps = false
            setOnClickListener {
                if (modelFile.exists() && modelFile.length() > MIN_MODEL_BYTES) loadModel()
                else downloadModel()
            }
        }
        root.addView(downloadButton, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        root.addView(makeButton("ENABLE FLOATING AGENT") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            setStatus("Enable AutoPilot AI under Accessibility. The floating control will appear.")
        })

        root.addView(makeButton("PAUSE AGENT") {
            SurveyTestSettings.setEnabled(this, false)
            SurveyTestSettings.clearTarget(this)
            SessionBus.post("Automation paused from the main app.")
            setStatus("AGENT PAUSED")
        })

        root.addView(TextView(this).apply {
            text = "LOCAL MEMORY"
            textSize = 12f
            setTextColor(Color.rgb(160, 210, 165))
            setPadding(0, dp(13), 0, dp(4))
        })
        memoryStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setBackgroundColor(Color.rgb(17, 17, 17))
        }
        root.addView(memoryStatus)
        updateMemoryStatus()

        // Memory clearing exists only inside the main app, never on the floating panel.
        root.addView(makeButton("CLEAR SAVED MEMORY") {
            AlertDialog.Builder(this)
                .setTitle("Clear saved memory?")
                .setMessage("This permanently removes the profile facts stored on this phone. It does not delete the offline AI model. This cannot be undone.")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("CLEAR MEMORY") { _, _ ->
                    if (SurveyMemory.clear(this)) {
                        updateMemoryStatus()
                        SessionBus.post("Saved profile memory was cleared by the user.")
                        setStatus("SAVED MEMORY CLEARED")
                    } else {
                        setStatus("Could not clear saved memory.")
                    }
                }
                .show()
        })

        root.addView(TextView(this).apply {
            text = "LIVE ACTIVITY"
            textSize = 12f
            setTextColor(Color.rgb(160, 210, 165))
            setPadding(0, dp(13), 0, dp(4))
        })
        logView = TextView(this).apply {
            text = "Waiting for the agent..."
            textSize = 11f
            setTextColor(Color.LTGRAY)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        root.addView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(13, 13, 13))
            addView(logView)
        }, LinearLayout.LayoutParams(-1, dp(145)))

        root.addView(TextView(this).apply {
            text = "FICTIONAL CHARACTER TEST MODE. The app starts with a synthetic BitLife-style profile and can invent consistent fictional details for missing questions. Generated details are saved locally so the character stays consistent. The postcode is a deliberately fictional placeholder, not a real address. Use only with forms and apps you own or are authorised to test; never use simulated answers to misrepresent yourself in real surveys."
            textSize = 10f
            setTextColor(Color.GRAY)
            setPadding(0, dp(11), 0, 0)
        })

        setContentView(ScrollView(this).apply { addView(root) })
        SessionBus.addListener(listener)

        if (modelFile.exists() && modelFile.length() > MIN_MODEL_BYTES) loadModel()
        else setStatus("READY — download the offline AI once.")
    }

    private fun makeButton(label: String, action: () -> Unit) =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        }

    private fun updateMemoryStatus() {
        if (::memoryStatus.isInitialized) {
            val count = SurveyMemory.factCount(this)
            memoryStatus.text = if (count == 1) "1 saved fact • Stored on this phone"
                else "$count saved facts • Stored on this phone"
        }
    }

    private fun downloadModel() {
        downloadButton.isEnabled = false
        downloadButton.text = "DOWNLOADING MODEL..."
        setStatus("Downloading Qwen3 0.6B from Hugging Face. About 586 MB.")
        SessionBus.post("Downloading local Qwen3 model (about 586 MB).")
        worker.execute {
            val temp = File(filesDir, "survey-model.download")
            var connection: HttpURLConnection? = null
            try {
                temp.delete()
                connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 60000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "AutoPilotAI-Android")
                }
                connection.connect()
                require(connection.responseCode in 200..299) {
                    "Download server returned HTTP " + connection.responseCode
                }
                val expected = connection.contentLengthLong
                require(expected <= 0L || expected in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                    "Unexpected model size: $expected bytes."
                }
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
                                val progress = if (expected > 0L) "${total * 100 / expected}%"
                                    else "${total / (1024L * 1024L)} MB"
                                runOnUiThread { setStatus("DOWNLOADING OFFLINE AI: $progress") }
                            }
                        }
                    }
                }
                require((expected <= 0L || total == expected) && total in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                    "Download incomplete or size mismatch."
                }
                val replacement = File(filesDir, "survey-model.ready")
                replacement.delete()
                check(temp.renameTo(replacement)) { "Could not stage downloaded model." }
                if (modelFile.exists()) check(modelFile.delete()) { "Could not replace old model file." }
                check(replacement.renameTo(modelFile)) { "Could not move model into app storage." }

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
                    setStatus("Download failed: ${e.message ?: e.javaClass.simpleName}")
                }
                SessionBus.post("Model download failed: ${e.message}")
            } finally {
                connection?.disconnect()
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

    private fun setStatus(value: String) {
        if (::status.isInitialized) status.text = "STATUS: $value"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        SessionBus.removeListener(listener)
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val MODEL_URL =
            "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm"
        private const val MIN_MODEL_BYTES = 500L * 1024L * 1024L
        private const val MAX_MODEL_BYTES = 650L * 1024L * 1024L
    }
}
