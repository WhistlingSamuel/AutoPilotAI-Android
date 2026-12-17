package com.autopilotai.mobile

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

object SurveyBrain {
    // No permanent idle worker thread: it exists only while model work is queued/running.
    private val worker = ThreadPoolExecutor(
        0, 1, 1L, TimeUnit.SECONDS, LinkedBlockingQueue()
    ).apply { allowCoreThreadTimeOut(true) }
    @Volatile private var engine: Engine? = null
    @Volatile private var conversation: Conversation? = null
    @Volatile private var loadedPath: String? = null

    fun isReady(): Boolean = conversation != null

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
                conversation = candidate.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(
                            "You are a careful local screen-question extraction assistant. " +
                            "Read all supplied screen text and identify each real question or answer-requesting field. " +
                            "Do not confuse headings, instructions, buttons, navigation labels, or answer choices with questions. " +
                            "Questions may lack question marks. Preserve original wording and attach choices to the right question. " +
                            "Suggest personal answers only from the supplied saved profile. Never invent personal details. " +
                            "For general knowledge, answer only when confident; otherwise leave the answer empty. " +
                            "Do not operate controls, submit forms, or claim actions were performed. " +
                            "Return only the JSON structure requested in the user's prompt, with no markdown."
                        )
                    )
                )
                loadedPath = modelFile.absolutePath
                callback("Local model loaded and ready (CPU).")
            } catch (e: Exception) {
                callback("Model setup failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    // Close the conversation and native engine after any current inference finishes.
    // The executor stays reusable, but its worker thread times out when idle.
    fun unload() {
        runCatching {
            worker.execute { closeModel() }
        }
    }

    fun ask(prompt: String, callback: (String?, String?) -> Unit) {
        worker.execute {
            val active = conversation
            if (active == null) {
                callback(null, "Load a .litertlm model first.")
                return@execute
            }
            try {
                // Use the LiteRT-LM API form already verified by the earlier build.
                val response = active.sendMessage(prompt, maxOutputToken = 192).toString()
                SessionBus.post("Local AI inference completed; response received (${response.length} characters).")
                callback(response, null)
            } catch (e: Exception) {
                callback(null, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun closeModel() {
        runCatching { conversation?.close() }
        conversation = null
        runCatching { engine?.close() }
        engine = null
        loadedPath = null
    }
}
