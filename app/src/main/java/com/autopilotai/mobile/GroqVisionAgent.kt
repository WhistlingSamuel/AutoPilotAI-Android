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
        val action: String,
        val x: Float = 0f,
        val y: Float = 0f,
        val endX: Float = 0f,
        val endY: Float = 0f,
        val durationMs: Long = 400L,
        val confidence: Double = 0.0,
        val reason: String = ""
    )
    data class AgentResult(val decision: Decision? = null, val error: String? = null)

    private val executor = Executors.newSingleThreadExecutor()

    fun inspect(apiKey: String, task: String, source: Bitmap, callback: (AgentResult) -> Unit) {
        executor.execute {
            var connection: HttpURLConnection? = null
            var scaled: Bitmap? = null
            try {
                if (apiKey.isBlank()) throw IllegalStateException("No Groq API key is saved.")
                if (task.isBlank()) throw IllegalStateException("Task text is empty.")

                val targetWidth = minOf(source.width, 768)
                scaled = if (source.width > targetWidth) {
                    Bitmap.createScaledBitmap(
                        source,
                        targetWidth,
                        (source.height * targetWidth.toFloat() / source.width).toInt().coerceAtLeast(1),
                        true
                    )
                } else source

                val jpeg = ByteArrayOutputStream().use { stream ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 68, stream)
                    stream.toByteArray()
                }
                if (jpeg.isEmpty()) throw IllegalStateException("Screenshot conversion produced an empty image.")
                val base64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)

                val instructions = """
You are a cautious visual assistant operating the user's own device during a session they explicitly started.
USER TASK: ${task.take(700)}

Look at the screenshot and choose only ONE next action.
Return exactly one JSON object with these keys:
{"action":"tap|swipe|wait|stop","x":0,"y":0,"end_x":0,"end_y":0,"duration_ms":400,"confidence":0.0,"reason":"short explanation"}

Coordinates are normalized integers from 0 to 1000, origin at the top-left of the FULL screenshot.
For tap use x and y. For swipe use x,y,end_x,end_y. duration_ms must be 200 to 1000.
confidence must be a number from 0 to 1.
Use wait if the screen is unclear, loading, or the task does not indicate a safe next action.
Use stop immediately if you see a login, password field, permission request, payment, purchase, personal conversation, sensitive personal data, or unexpected system dialog.
Never type text, never enter credentials, never make purchases, and never try to bypass app/game protections.
A floating AutoPilot control panel may be visible; do not interact with it. Do not tap controls belonging to that panel.
If uncertain, return action wait and low confidence.
""".trimIndent()

                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", instructions))
                    .put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$base64"))
                    )

                val payload = JSONObject()
                    .put("model", "qwen/qwen3.8-27b")
                    .put("temperature", 0.2)
                    .put("max_completion_tokens", 512)
                    .put("response_format", JSONObject().put("type", "json_object"))
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))

                connection = (URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 45000
                    doOutput = true
                    useCaches = false
                    setRequestProperty("Authorization", "Bearer $apiKey")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                }
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

                val status = connection.responseCode
                val responseText = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

                if (status !in 200..299) {
                    val message = try {
                        JSONObject(responseText).optJSONObject("error")?.optString("message")
                    } catch (_: Exception) { null }
                    throw IllegalStateException("Groq HTTP $status: ${message?.take(220) ?: responseText.take(220)}")
                }

                val response = JSONObject(responseText)
                val choices = response.optJSONArray("choices")
                    ?: throw IllegalStateException("Groq response did not contain choices.")
                if (choices.length() == 0) throw IllegalStateException("Groq returned no choices.")
                val message = choices.getJSONObject(0).optJSONObject("message")
                    ?: throw IllegalStateException("Groq response did not contain a message.")
                val raw = message.optString("content").trim()
                if (raw.isBlank()) throw IllegalStateException("Groq returned an empty message.")

                val start = raw.indexOf('{')
                val end = raw.lastIndexOf('}')
                if (start < 0 || end <= start) {
                    throw IllegalStateException("AI response was not valid JSON: ${raw.take(160)}")
                }
                val json = JSONObject(raw.substring(start, end + 1))
                val action = json.optString("action", "wait").lowercase()
                val confidence = json.optDouble("confidence", 0.0).coerceIn(0.0, 1.0)
                if (action !in setOf("tap", "swipe", "wait", "stop")) {
                    throw IllegalStateException("AI returned an unknown action: $action")
                }
                val decision = Decision(
                    action = action,
                    x = json.optDouble("x", 0.0).toFloat().coerceIn(0f, 1000f),
                    y = json.optDouble("y", 0.0).toFloat().coerceIn(0f, 1000f),
                    endX = json.optDouble("end_x", 0.0).toFloat().coerceIn(0f, 1000f),
                    endY = json.optDouble("end_y", 0.0).toFloat().coerceIn(0f, 1000f),
                    durationMs = json.optLong("duration_ms", 400L).coerceIn(200L, 1000L),
                    confidence = confidence,
                    reason = json.optString("reason", action).take(200)
                )
                callback(AgentResult(decision = if (confidence >= 0.72) decision else decision.copy(action = "wait", reason = "Low confidence (${"%.2f".format(confidence)}). Waiting.")))
            } catch (e: Exception) {
                callback(AgentResult(error = "${e.javaClass.simpleName}: ${e.message ?: "Request failed"}".take(300)))
            } finally {
                connection?.disconnect()
                if (scaled != null && scaled !== source) scaled?.recycle()
                source.recycle()
            }
        }
    }
}
