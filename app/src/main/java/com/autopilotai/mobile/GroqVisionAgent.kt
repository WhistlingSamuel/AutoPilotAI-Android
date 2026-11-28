package com.autopilotai.mobile

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.ArrayDeque
import java.util.concurrent.Executors
import android.os.SystemClock

object GroqVisionAgent {
    private const val ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"
    private const val MODEL = "qwen/qwen3.8-27b"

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
    @Volatile private var activeConnection: HttpURLConnection? = null
    private val recentActions = ArrayDeque<String>()

    @Synchronized
    private fun rememberAction(action: String) {
        recentActions.addLast(action.take(180))
        while (recentActions.size > 5) recentActions.removeFirst()
    }

    @Synchronized
    private fun actionHistory(): String =
        recentActions.toList().joinToString("\n").ifBlank { "No previous actions." }

    fun resetSession() {
        synchronized(this) { recentActions.clear() }
    }

    fun cancelCurrentRequest() {
        val connection = activeConnection
        if (connection != null) {
            SessionBus.post("Cancelling the previous Groq scan because the task changed...")
            runCatching { connection.disconnect() }
        }
    }

    fun inspect(apiKey: String, task: String, taskRevision: Long, source: Bitmap, callback: (AgentResult) -> Unit) {
        executor.execute {
            var connection: HttpURLConnection? = null
            var scaled: Bitmap? = null
            val requestStartedAt = SystemClock.elapsedRealtime()
            try {
                if (!apiKey.startsWith("gsk_")) throw IllegalStateException("Groq API key is missing or has the wrong format.")
                if (task.isBlank()) throw IllegalStateException("Task text is empty.")
                if (SessionConfig.taskRevision != taskRevision) throw IllegalStateException("Task changed before screenshot analysis started.")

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
                    scaled.compress(Bitmap.CompressFormat.JPEG, 72, stream)
                    stream.toByteArray()
                }
                if (jpeg.isEmpty()) throw IllegalStateException("Screenshot conversion produced an empty image.")
                val base64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)

                val instructions = """
You are AutoPilot, a visual AI agent controlling the user's screen only during a session they explicitly started.

USER'S GOAL:
""" + task.take(1200) + """

This is one general-purpose task prompt. Infer the app and task from the screenshot. Do not ask the user to select a mode. Continue pursuing the goal across screenshots until it is complete or the user stops the session.

RECENT ACTIONS:
""" + actionHistory() + """

Inspect the current screenshot carefully. Identify the app, visible controls, objects, current state, and what changed after previous actions. Choose exactly ONE next action, then wait for a new screenshot to verify the result. Do not repeat an action that appears to have had no effect.

Return one JSON object matching the required schema. Coordinates are normalized from 0 to 1000, origin at the top-left of the full screenshot. For tap use x/y. For swipe use x/y and end_x/end_y. duration_ms is 200 to 1000. confidence is 0 to 1.

Use wait if the screen is loading, an animation is in progress, or the next action is unclear. Use stop when the goal is complete, cannot be continued, or the screen shows a login, credential entry, permission prompt, payment/purchase, private conversation, sensitive personal information, or unexpected system dialog.

Never enter credentials, make purchases, send messages, publish content, or bypass app/game protections. Never tap the floating AutoPilot panel. For text tasks, use visible on-screen controls only; do not invent letters or text. If uncertain, wait.

Keep the reason concise. Do not output markdown or code fences.
""".trimIndent()

                if (SessionConfig.taskRevision != taskRevision) throw IllegalStateException("Task changed before the Groq request was sent.")

                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", instructions))
                    .put(JSONObject().put("type", "image_url").put(
                        "image_url", JSONObject().put("url", "data:image/jpeg;base64,$base64")
                    ))

                val schema = JSONObject()
                    .put("type", "object")
                    .put("properties", JSONObject()
                        .put("action", JSONObject().put("type", "string")
                            .put("enum", JSONArray().put("tap").put("swipe").put("wait").put("stop")))
                        .put("x", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 1000))
                        .put("y", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 1000))
                        .put("end_x", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 1000))
                        .put("end_y", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 1000))
                        .put("duration_ms", JSONObject().put("type", "integer").put("minimum", 200).put("maximum", 1000))
                        .put("confidence", JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1))
                        .put("reason", JSONObject().put("type", "string")))
                    .put("required", JSONArray().put("action").put("x").put("y").put("end_x").put("end_y")
                        .put("duration_ms").put("confidence").put("reason"))
                    .put("additionalProperties", false)

                val payload = JSONObject()
                    .put("model", MODEL)
                    .put("temperature", 0.15)
                    .put("max_tokens", 350)
                    .put("response_format", JSONObject()
                        .put("type", "json_schema")
                        .put("json_schema", JSONObject()
                            .put("name", "autopilot_screen_action")
                            .put("strict", true)
                            .put("schema", schema)))
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))

                connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 60000
                    doOutput = true
                    useCaches = false
                    setRequestProperty("Authorization", "Bearer $apiKey")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                }
                activeConnection = connection
                if (SessionConfig.taskRevision != taskRevision) {
                    connection?.disconnect()
                    throw IllegalStateException("Task changed before the Groq request was sent.")
                }
                SessionBus.post("Groq request sent to $MODEL (${jpeg.size / 1024} KB screenshot).")
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

                val status = connection.responseCode
                SessionBus.post("Groq responded: HTTP $status after ${SystemClock.elapsedRealtime() - requestStartedAt} ms.")
                val responseText = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

                if (status !in 200..299) {
                    val errorObject = try { JSONObject(responseText).optJSONObject("error") } catch (_: Exception) { null }
                    val message = errorObject?.optString("message").orEmpty().ifBlank { responseText }
                    val hint = when (status) {
                        401, 403 -> "Check that this is your Groq key and that it is active."
                        402 -> "Groq rejected this request for account or billing reasons."
                        404 -> "Groq model is unavailable. Check the model ID."
                        429 -> "Groq free-tier rate limit reached. Wait for the quota to reset."
                        else -> "Check the live output for details."
                    }
                    throw IllegalStateException("Groq HTTP " + status + ": " + message.take(180) + " " + hint)
                }

                val response = JSONObject(responseText)
                val choices = response.optJSONArray("choices")
                    ?: throw IllegalStateException("Groq response did not contain choices.")
                if (choices.length() == 0) throw IllegalStateException("Groq returned no choices.")
                val message = choices.getJSONObject(0).optJSONObject("message")
                    ?: throw IllegalStateException("Groq response did not contain a message.")
                val raw = message.optString("content").trim()
                if (raw.isBlank()) throw IllegalStateException("Groq returned an empty response.")

                val start = raw.indexOf('{')
                val end = raw.lastIndexOf('}')
                if (start < 0 || end <= start) {
                    throw IllegalStateException("AI did not return a valid action object: " + raw.take(140))
                }
                val json = JSONObject(raw.substring(start, end + 1))
                val action = json.optString("action", "wait").lowercase()
                val confidence = json.optDouble("confidence", 0.0).coerceIn(0.0, 1.0)
                if (action !in setOf("tap", "swipe", "wait", "stop")) {
                    throw IllegalStateException("AI returned an unknown action: " + action)
                }
                val decision = Decision(
                    action = action,
                    x = json.optDouble("x", 0.0).toFloat().coerceIn(0f, 1000f),
                    y = json.optDouble("y", 0.0).toFloat().coerceIn(0f, 1000f),
                    endX = json.optDouble("end_x", 0.0).toFloat().coerceIn(0f, 1000f),
                    endY = json.optDouble("end_y", 0.0).toFloat().coerceIn(0f, 1000f),
                    durationMs = json.optLong("duration_ms", 400L).coerceIn(200L, 1000L),
                    confidence = confidence,
                    reason = json.optString("reason", action).take(220)
                )
                if (SessionConfig.taskRevision != taskRevision) throw IllegalStateException("Task changed while Groq was analysing. Discarding this result.")
                val accepted = if (confidence >= 0.68) decision else decision.copy(
                    action = "wait",
                    reason = "Low confidence. Waiting for a clearer screen."
                )
                rememberAction(accepted.action + ": " + accepted.reason)
                SessionBus.post("Groq parsed ${accepted.action.uppercase()} decision in ${SystemClock.elapsedRealtime() - requestStartedAt} ms.")
                callback(AgentResult(decision = accepted))
            } catch (e: Exception) {
                if (SessionConfig.taskRevision == taskRevision) SessionBus.post("Groq pipeline failed after ${SystemClock.elapsedRealtime() - requestStartedAt} ms: ${e.javaClass.simpleName}: ${(e.message ?: "Request failed").take(220)}")
                callback(AgentResult(error = e.javaClass.simpleName + ": " + (e.message ?: "Request failed").take(420)))
            } finally {
                if (activeConnection === connection) activeConnection = null
                connection?.disconnect()
                if (scaled != null && scaled !== source) scaled?.recycle()
                source.recycle()
            }
        }
    }
}
