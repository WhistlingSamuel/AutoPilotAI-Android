package com.autopilotai.mobile

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.security.MessageDigest

class SurveyTestAccessibilityService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    private var lastFingerprint = ""
    private var lastScanAt = 0L

    data class Control(
        val node: AccessibilityNodeInfo,
        val label: String,
        val editable: Boolean,
        val checkable: Boolean,
        val clickable: Boolean
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        showNotification()
        SessionBus.post("Survey test accessibility connected.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!SurveyTestSettings.enabled(this) || busy) return
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == packageName) return
        val allowed = SurveyTestSettings.allowedPackage(this)
        if (allowed.isBlank() || pkg != allowed) return

        val now = System.currentTimeMillis()
        if (now - lastScanAt < 900L) return
        lastScanAt = now
        main.removeCallbacks(scanRunnable)
        main.postDelayed(scanRunnable, 450L)
    }

    private val scanRunnable = Runnable { scanCurrentWindow() }

    private fun scanCurrentWindow() {
        if (!SurveyTestSettings.enabled(this) || busy) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != SurveyTestSettings.allowedPackage(this)) return

        val allText = mutableListOf<String>()
        val controls = mutableListOf<Control>()
        collect(root, allText, controls, 0)
        if (controls.isEmpty()) return

        val question = allText.lastOrNull { it.contains("?") }
            ?: allText.lastOrNull { it.length in 8..240 }
            ?: return
        val fingerprintSource = question + "|" + controls.joinToString("|") { it.label }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(fingerprintSource.toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (fingerprint == lastFingerprint) return
        lastFingerprint = fingerprint

        val controlText = controls.mapIndexed { index, c ->
            "$index: label=\"${c.label}\", editable=${c.editable}, checkable=${c.checkable}, clickable=${c.clickable}"
        }.joinToString("\n")
        val prompt = """
            This is a controlled synthetic survey-form test in an app explicitly allowlisted by the user.
            Current question: $question
            Synthetic test profile (fictional, not the device owner's real identity):
            ${SurveyMemory.asPromptText(this)}
            Visible interactive controls:
            $controlText

            Choose one sensible action. For personal fields, use only the synthetic profile.
            For general factual questions, reason from knowledge. If insufficient information, choose unknown.
            Do not invent real personal facts. Return the required JSON only.
        """.trimIndent()

        busy = true
        SessionBus.post("Question detected: $question")
        SurveyBrain.ask(prompt) { raw, error ->
            main.post {
                busy = false
                if (error != null) {
                    SessionBus.post("LOCAL AI ERROR: $error")
                    return@post
                }
                val decision = parseDecision(raw.orEmpty())
                if (decision == null) {
                    SessionBus.post("AI response could not be parsed; no control changed.")
                    return@post
                }
                applyDecision(decision, fingerprint)
            }
        }
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        texts: MutableList<String>,
        controls: MutableList<Control>,
        depth: Int
    ) {
        if (depth > 18 || !node.isVisibleToUser) return
        val label = listOf(
            node.text?.toString(),
            node.contentDescription?.toString(),
            node.hintText?.toString()
        ).filterNotNull().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
        if (label.isNotBlank()) texts += label
        if (node.isEditable || node.isCheckable || node.isClickable) {
            controls += Control(
                node = AccessibilityNodeInfo.obtain(node),
                label = label.ifBlank { node.className?.toString().orEmpty() },
                editable = node.isEditable,
                checkable = node.isCheckable,
                clickable = node.isClickable
            )
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                collect(child, texts, controls, depth + 1)
                child.recycle()
            }
        }
    }

    private fun parseDecision(raw: String): JSONObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
    }

    private fun applyDecision(decision: JSONObject, fingerprint: String) {
        val kind = decision.optString("kind", "unknown").lowercase()
        val target = decision.optInt("target", -1)
        val answer = decision.optString("answer", "")
        val confidence = decision.optDouble("confidence", 0.0)
        val memoryKey = decision.optString("memoryKey", "")
        val memoryValue = decision.optString("memoryValue", "")
        val reason = decision.optString("reason", "")

        if (kind == "unknown" || confidence < 0.45) {
            SessionBus.post("NEEDS INPUT: ${reason.ifBlank { "Not enough confidence." }}")
            return
        }

        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != SurveyTestSettings.allowedPackage(this)) return
        val texts = mutableListOf<String>()
        val controls = mutableListOf<Control>()
        collect(root, texts, controls, 0)
        val currentFingerprint = MessageDigest.getInstance("SHA-256")
            .digest((texts.lastOrNull { it.contains("?") }.orEmpty() + "|" + controls.joinToString("|") { it.label }).toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (currentFingerprint != fingerprint) {
            SessionBus.post("Screen changed while the model was thinking; stale answer discarded.")
            return
        }

        if (target !in controls.indices && kind !in listOf("unknown")) {
            SessionBus.post("AI selected a control that is not available. Nothing was changed.")
            return
        }
        val control = controls.getOrNull(target)
        val acted = when (kind) {
            "text" -> {
                if (control?.editable != true || answer.isBlank()) false
                else {
                    val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, answer) }
                    control.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
            }
            "choice" -> {
                if (control?.checkable != true && control?.clickable != true) false
                else control.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            "next" -> {
                val label = control?.label.orEmpty().lowercase()
                if (control?.clickable != true || !(label.contains("next") || label.contains("continue"))) false
                else control.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            "submit" -> {
                val label = control?.label.orEmpty().lowercase()
                val allowed = SurveyTestSettings.allowSubmit(this)
                if (!allowed || control?.clickable != true || !(label.contains("submit") || label.contains("finish"))) false
                else control.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            else -> false
        }
        controls.forEach { runCatching { it.node.recycle() } }

        if (acted) {
            SessionBus.post("TEST ACTION: $kind | confidence ${"%.2f".format(confidence)} | $reason")
            if (memoryKey.isNotBlank() && memoryValue.isNotBlank() && confidence >= 0.75) {
                SurveyMemory.put(this, memoryKey, memoryValue)
                SessionBus.post("Synthetic test memory updated: $memoryKey")
            }
            lastFingerprint = ""
        } else {
            SessionBus.post("Action not performed. Check the control type or the test-submit setting.")
        }
    }

    private fun showNotification() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = "survey_test_agent"
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(channel, "Survey test agent", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        manager.notify(
            7309,
            builder.setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle("Survey Test Agent")
                .setContentText("Accessibility is connected. Automation is controlled from the app.")
                .setOngoing(true)
                .build()
        )
    }

    override fun onInterrupt() {
        SessionBus.post("Android interrupted the survey test service.")
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(7309)
        super.onDestroy()
    }
}

object SurveyTestSettings {
    private const val PREFS = "survey_test_settings"
    fun enabled(context: android.content.Context) =
        context.getSharedPreferences(PREFS, 0).getBoolean("enabled", false)
    fun setEnabled(context: android.content.Context, value: Boolean) =
        context.getSharedPreferences(PREFS, 0).edit().putBoolean("enabled", value).apply()
    fun allowedPackage(context: android.content.Context) =
        context.getSharedPreferences(PREFS, 0).getString("allowed_package", "").orEmpty()
    fun setAllowedPackage(context: android.content.Context, value: String) =
        context.getSharedPreferences(PREFS, 0).edit().putString("allowed_package", value.trim()).apply()
    fun allowSubmit(context: android.content.Context) =
        context.getSharedPreferences(PREFS, 0).getBoolean("allow_submit", false)
    fun setAllowSubmit(context: android.content.Context, value: Boolean) =
        context.getSharedPreferences(PREFS, 0).edit().putBoolean("allow_submit", value).apply()
}
