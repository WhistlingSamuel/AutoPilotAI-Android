package com.autopilotai.mobile

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object GroqVisionAgent {
    data class Decision(
        val action: String, val x: Float = 0f, val y: Float = 0f,
        val endX: Float = 0f, val endY: Float = 0f,
        val durationMs: Long = 350L, val reason: String = ""
    )

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var enabled = false
    fun stop() { enabled = false }
    fun start() { enabled = true }

    fun inspect(apiKey: String, task: String, frame: Bitmap, callback: (Decision?) -> Unit) {
        val width = minOf(frame.width, 768)
        val safeFrame = Bitmap.createScaledBitmap(
            frame, width, (frame.height * (width.toFloat() / frame.width)).toInt().coerceAtLeast(1), true
        )
        if (safeFrame !== frame) frame.recycle()

        executor.execute {
            var decision: Decision? = null
            var connection: HttpURLConnection? = null
            try {
                if (!enabled || apiKey.isBlank() || task.isBlank()) return@execute
                val bytes = ByteArrayOutputStream().use { out ->
                    safeFrame.compress(Bitmap.CompressFormat.JPEG, 65, out)
                    out.toByteArray()
                }
                val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val prompt = """
You are a cautious visual assistant controlling the user's own device only during an explicitly started session.
User's goal: ${task.take(500)}
Choose one small next action. Return exactly one JSON object with keys: action, x, y, end_x, end_y, duration_ms, confidence, reason.
Allowed actions: tap, swipe, wait, stop. Coordinates are normalized 0..1000 from the top-left.
Use wait when uncertain, loading, or no useful action is clear. Use stop if a login, permission prompt, purchase, payment, personal message, sensitive information, or unexpected system dialog is visible.
Never enter personal information, passwords, or payment details. Never bypass app protections or anti-cheat.
Only act when confidence is at least 0.78.
""".trimIndent()
                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", prompt))
                    .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$encoded")))
                val body = JSONObject()
                    .put("model", "qwen/qwen3.8-27b")
                    .put("temperature", 0.1)
                    .put("max_completion_tokens", 320)
                    .put("reasoning_effort", "low")
                    .put("response_format", JSONObject().put("type", "json_object"))
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))

                connection = URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 20000
                connection.readTimeout = 45000
                connection.doOutput = true
                connection.setRequestProperty("Authorization", "Bearer $apiKey")
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val detail = try { JSONObject(response).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                    throw IllegalStateException("Groq HTTP $code: ${detail?.take(180) ?: response.take(180)}")
                }
                val raw = JSONObject(response).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").optString("content")
                if (raw.isBlank()) throw IllegalStateException("Groq returned an empty answer.")
                val obj = JSONObject(raw)
                val confidence = obj.optDouble("confidence", 0.0)
                val action = obj.optString("action", "wait").lowercase()
                decision = if (enabled && confidence >= 0.78 && action in setOf("tap", "swipe", "wait", "stop")) {
                    Decision(
                        action,
                        obj.optDouble("x", 0.0).toFloat().coerceIn(0f, 1000f),
                        obj.optDouble("y", 0.0).toFloat().coerceIn(0f, 1000f),
                        obj.optDouble("end_x", 0.0).toFloat().coerceIn(0f, 1000f),
                        obj.optDouble("end_y", 0.0).toFloat().coerceIn(0f, 1000f),
                        obj.optLong("duration_ms", 350L).coerceIn(200L, 900L),
                        obj.optString("reason", action).take(180)
                    )
                } else Decision("wait", reason = "Low confidence; waiting.")
            } catch (e: Exception) {
                if (enabled) decision = Decision("wait", reason = e.message?.take(180) ?: "Request failed")
            } finally {
                connection?.disconnect()
                safeFrame.recycle()
                if (enabled) callback(decision)
            }
        }
    }
}
