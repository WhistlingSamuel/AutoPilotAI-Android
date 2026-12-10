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
                            "You are a careful offline assistant for authorised form testing. " +
                            "Only operate on the explicitly allowlisted test application. " +
                            "Only use personal details explicitly entered by the user. " +
                            "Use profile facts when relevant. For general knowledge, reason carefully. " +
                            "If the question needs unknown real personal information, return kind=unknown. " +
                            "Respond with one JSON object only, no markdown. " +
                            "Schema: {\"kind\":\"text|choice|next|submit|unknown\"," +
                            "\"target\":0,\"answer\":\"\",\"confidence\":0.0," +
                            "\"memoryKey\":\"\",\"memoryValue\":\"\",\"reason\":\"\"}. " +
                            "target is a zero-based index from the supplied controls list. " +
                            "Use kind=text for editable text fields, choice for one radio/checkbox option, " +
                            "next for a Next/Continue button, submit only for a test form submit button. " +
                            "Only save reusable user-approved profile notes in memoryKey/memoryValue. " +
                            "Do not save general factual answers as personal profile data."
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
                callback(active.sendMessage(prompt).toString(), null)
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
