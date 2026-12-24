package com.autopilotai.mobile

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object SurveyBrain {
    private const val MAX_OUTPUT_TOKENS = 768
    private const val INFERENCE_TIMEOUT_MS = 60_000L

    // All Engine/Conversation lifecycle operations are serialized on this worker.
    private val worker = ThreadPoolExecutor(
        0, 1, 1L, TimeUnit.SECONDS, LinkedBlockingQueue()
    ).apply { allowCoreThreadTimeOut(true) }

    private val main = Handler(Looper.getMainLooper())

    @Volatile private var engine: Engine? = null
    @Volatile private var conversation: Conversation? = null
    @Volatile private var loadedPath: String? = null
    @Volatile private var inferenceActive = false

    fun isReady(): Boolean = conversation != null

    private fun newConversationConfig() = ConversationConfig(
        systemInstruction = Contents.of(
            "You are a local question reader and fictional character simulator for authorised sandbox testing. " +
            "Read all supplied screen text and identify each real question or answer-requesting field. " +
            "Do not confuse headings, instructions, buttons, navigation labels, or answer choices with questions. " +
            "Questions may lack question marks. Preserve original wording and attach choices to the right question. " +
            "The saved profile is a fictional character, not verified information about the device owner. " +
            "Use saved character facts when available; invent plausible, consistent fictional details when needed. " +
            "Never return UNKNOWN or blank answers for the fictional character. Include new reusable facts in profileUpdates. " +
            "Answer factual general-knowledge questions accurately. Do not operate controls or claim actions were performed. " +
            "Return only the JSON structure requested in the user's prompt, with no markdown."
        ),
        maxOutputToken = MAX_OUTPUT_TOKENS
    )

    fun load(context: Context, modelFile: File, callback: (String) -> Unit) {
        worker.execute {
            try {
                if (!modelFile.exists() || modelFile.length() < 1_000_000L) {
                    callback("Model file missing or too small.")
                    return@execute
                }
                if (loadedPath == modelFile.absolutePath && conversation != null) {
                    callback("Local model already loaded.")
                    return@execute
                }
                closeModel()
                val candidate = Engine(
                    EngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = Backend.CPU(),
                        cacheDir = context.cacheDir.absolutePath
                    )
                )
                try {
                    candidate.initialize()
                } catch (e: Exception) {
                    // Do not close an Engine whose initialize() failed.
                    callback("Model load failed: ${e.message ?: e.javaClass.simpleName}")
                    return@execute
                }
                engine = candidate
                conversation = candidate.createConversation(newConversationConfig())
                loadedPath = modelFile.absolutePath
                callback("Local model loaded and ready (CPU).")
            } catch (e: Exception) {
                callback("Model setup failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Uses LiteRT-LM's asynchronous callback API so the app can monitor progress.
     * A watchdog cancels a generation that never reaches a terminal callback.
     */
    fun ask(prompt: String, callback: (String?, String?) -> Unit) {
        worker.execute {
            val active = conversation
            if (active == null) {
                callback(null, "Load a .litertlm model first.")
                return@execute
            }

            val completed = AtomicBoolean(false)
            val response = StringBuilder()
            var timeoutTask: Runnable? = null

            fun finish(raw: String?, error: String?) {
                if (!completed.compareAndSet(false, true)) return
                timeoutTask?.let(main::removeCallbacks)
                inferenceActive = false
                callback(raw, error)
            }

            timeoutTask = Runnable {
                // This is queued on the same owner thread as all native lifecycle calls.
                worker.execute {
                    if (completed.get()) return@execute
                    SessionBus.post("WATCHDOG: local AI inference exceeded 60 seconds; cancelling and rebuilding its conversation.")
                    runCatching { active.cancelProcess() }
                    val resetError = resetConversation(active)
                    val message = if (resetError == null) {
                        "Local AI timed out after 60 seconds. The stuck generation was cancelled and its conversation was reset. Press START to retry."
                    } else {
                        "Local AI timed out and the conversation reset failed: $resetError. Reload the offline model from the main app."
                    }
                    finish(null, message)
                }
            }
            main.postDelayed(timeoutTask!!, INFERENCE_TIMEOUT_MS)

            try {
                inferenceActive = true
                active.sendMessageAsync(prompt, object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val chunk = message.toString()
                        if (chunk.isNotBlank()) synchronized(response) { response.append(chunk) }
                    }

                    override fun onDone() {
                        val result = synchronized(response) { response.toString() }
                        SessionBus.post("Local AI inference completed; response received (${result.length} characters).")
                        finish(result, null)
                    }

                    override fun onError(throwable: Throwable) {
                        val error = throwable.message ?: throwable.javaClass.simpleName
                        // A failed/cancelled turn may leave conversation history incomplete.
                        worker.execute { resetConversation(active) }
                        finish(null, error)
                    }
                })
            } catch (e: Exception) {
                val error = e.message ?: e.javaClass.simpleName
                resetConversation(active)
                finish(null, error)
            }
        }
    }

    // Recreate a conversation after cancellation/error; the engine and model stay loaded.
    // Returns null when the replacement was created successfully.
    private fun resetConversation(previous: Conversation): String? {
        if (conversation !== previous) return null
        runCatching { previous.close() }
        conversation = null
        return try {
            val currentEngine = engine ?: return "Engine is no longer loaded."
            conversation = currentEngine.createConversation(newConversationConfig())
            null
        } catch (e: Exception) {
            loadedPath = null
            e.message ?: e.javaClass.simpleName
        }
    }

    // STOP cancels only the current response and keeps the loaded model available.
    fun cancelCurrent() {
        worker.execute {
            val active = conversation ?: return@execute
            if (!inferenceActive) return@execute
            runCatching { active.cancelProcess() }
            resetConversation(active)
            inferenceActive = false
            SessionBus.post("WATCHDOG: active inference cancelled; a fresh conversation is ready.")
        }
    }

    // FORCE STOP and service destruction cancel an active native generation before closing.
    fun unload() {
        runCatching {
            worker.execute {
                val active = conversation
                if (active != null && inferenceActive) runCatching { active.cancelProcess() }
                closeModel()
            }
        }
    }

    private fun closeModel() {
        runCatching { conversation?.close() }
        conversation = null
        runCatching { engine?.close() }
        engine = null
        loadedPath = null
        inferenceActive = false
    }
}
