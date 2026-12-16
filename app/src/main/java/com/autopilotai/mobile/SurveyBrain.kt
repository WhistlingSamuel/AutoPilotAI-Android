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
                            "You are a careful offline assistant for forms the user owns or is authorised to test. " +
                            "Only operate in the app the user explicitly armed. " +
                            "Read the complete OCR page, not just the final question. Several questions may be visible. " +
                            "OCR_BOX entries give the pixel bounds of recognised text lines. " +
                            "The controls list gives accessibility control types, bounds and capabilities. " +
                            "Match an answer to the correct visible control; never invent a control or coordinate. " +
                            "Use persistent profile facts when differently worded questions ask for the same fact. " +
                            "For example, 'how old are you' and 'what is your age' both refer to age. " +
                            "Never invent personal details. If a personal fact is absent from the profile, return unknown. " +
                            "For ordinary knowledge questions, answer only when reliable. If confidence is low, return unknown. " +
                            "Respond with one JSON object only, no markdown. " +
                            "Schema: {\\"kind\\":\\"text|choice|click|scroll|next|unknown\\"," +
                            "\\"target\\":0,\\"answer\\":\\"\\",\\"direction\\":\\"forward\\"," +
                            "\\"confidence\\":0.0,\\"reason\\":\\"\\"}. " +
                            "target is a zero-based index from the supplied controls list. " +
                            "Use text for editable fields; choice for a matching radio or checkbox; " +
                            "click to open a visible control such as a date field; scroll for a scrollable container; " +
                            "next only for a visible Next or Continue control. Re-scan after every action. " +
                            "Do not submit real paid/reward surveys or misrepresent identity. " +
                            "Do not save profile facts from your own generated answers. Profile memory is learned from user-entered fields."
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
