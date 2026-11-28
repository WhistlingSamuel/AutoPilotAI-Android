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
    @Volatile private var enabled = true
    fun stop() { enabled = false }
    fun start() { enabled = true }

    fun inspect(apiKey: String, task: String, frame: Bitmap, callback: (Decision?) -> Unit) {
        val width = minOf(frame.width, 768)
        val safeFrame = Bitmap.createScaledBitmap(frame, width, (frame.height * (width.toFloat() / frame.width)).toInt().coerceAtLeast(1), true)
        if (safeFrame !== frame) frame.recycle()
        executor.execute {
            var decision: Decision? = null
            try {
                if (!enabled || apiKey.isBlank() || task.isBlank()) return@execute
                val bytes = ByteArrayOutputStream().use { out ->
                    safeFrame.compress(Bitmap.CompressFormat.JPEG, 65, out); out.toByteArray()
                }
                val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val prompt = """
You are a cautious visual assistant operating a user's own screen after they explicitly started a session.
User goal: ${task.take(300)}
Choose only ONE small next action. Return exactly one JSON object with keys: action, x, y, end_x, end_y, duration_ms, confidence, reason.
Allowed action values: tap, swipe, wait, stop. Coordinates normalized 0..1000, origin top-left.
For tap use x,y. For swipe use x,y,end_x,end_y. duration_ms 200..900.
Use wait if uncertain, loading, or no useful action is clear. Use stop if a permission dialog, login, purchase, real-money prompt, personal message, or unexpected system dialog is visible.
Never request passwords, payment, or personal information. Never bypass game protections or anti-cheat.
Confidence is 0..1. Use wait unless confidence is at least 0.78.
""".trimIndent()
                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", prompt))
                    .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$encoded")))
                val body = JSONObject()
                    .put("model", "qwen/qwen3.8-27b")
                    .put("temperature", 0.1).put("max_completion_tokens", 180)
                    .put("response_format", JSONObject().put("type", "json_object"))
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
                val conn = URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection
                conn.requestMethod = "POST"; conn.connectTimeout = 15000; conn.readTimeout = 25000; conn.doOutput = true
                conn.setRequestProperty("Authorization", "Bearer $apiKey")
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val response = stream.bufferedReader().use { it.readText() }
                if (code !in 200..299) throw IllegalStateException("Groq HTTP $code: ${response.take(200)}")
                val raw = JSONObject(response).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                val obj = JSONObject(raw)
                val confidence = obj.optDouble("confidence", 0.0)
                val action = obj.optString("action", "wait").lowercase()
                decision = if (enabled && confidence >= 0.78 && action in setOf("tap", "swipe", "wait", "stop")) {
                    Decision(action,
                        obj.optDouble("x", 0.0).toFloat().coerceIn(0f, 1000f),
                        obj.optDouble("y", 0.0).toFloat().coerceIn(0f, 1000f),
                        obj.optDouble("end_x", 0.0).toFloat().coerceIn(0f, 1000f),
                        obj.optDouble("end_y", 0.0).toFloat().coerceIn(0f, 1000f),
                        obj.optLong("duration_ms", 350L).coerceIn(200L, 900L),
                        obj.optString("reason", "").take(120))
                } else Decision("wait", reason = "Low confidence; waiting.")
                conn.disconnect()
            } catch (e: Exception) {
                android.util.Log.w("AutoPilotAI", "Vision request failed", e)
                if (enabled) decision = Decision("wait", reason = e.message?.take(120) ?: "Request failed")
            } finally {
                safeFrame.recycle()
                if (enabled) callback(decision)
            }
        }
    }
}
