package com.autopilotai.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.graphics.Rect
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.security.MessageDigest
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class SurveyTestAccessibilityService : AccessibilityService() {
    companion object {
        private const val WATCHDOG_TICK_MS = 5_000L
        private const val CAPTURE_PHASE_WATCHDOG_MS = 35_000L
        private const val AI_PHASE_WATCHDOG_MS = 75_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    @Volatile private var scanInFlight = false
    @Volatile private var scanGeneration = 0L
    @Volatile private var scanPhase = "IDLE"
    @Volatile private var phaseStartedAt = 0L
    @Volatile private var autoScrollEnabled = false
    private var lastFingerprint = ""
    private var lastScanAt = 0L
    private var ignoreUserTextUntil = 0L
    private var wm: WindowManager? = null
    private var bubble: TextView? = null
    private var panel: LinearLayout? = null
    private var panelStatus: TextView? = null
    private var outputView: TextView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var expanded = false
    private var guiUnloaded = false
    @Volatile private var sessionActive = false
    private var clickMarker: View? = null
    private val textRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    data class Control(
        val node: AccessibilityNodeInfo,
        val label: String,
        val editable: Boolean,
        val checkable: Boolean,
        val clickable: Boolean,
        val scrollable: Boolean,
        val className: String,
        val bounds: String
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        sessionActive = true
        guiUnloaded = false
        showNotification()
        createFloatingControls()
        SessionBus.post("Accessibility connected. Floating ST button is ready.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!sessionActive || guiUnloaded || !SurveyTestSettings.enabled(this)) return
        val actualEvent = event ?: return
        val pkg = actualEvent.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == packageName || isSystemPackage(pkg)) return
        var target = SurveyTestSettings.allowedPackage(this)
        if (target.isBlank()) {
            SurveyTestSettings.setAllowedPackage(this, pkg)
            target = pkg
            lastFingerprint = ""
            setPanelStatus("TEST APP LOCKED: " + pkg)
            SessionBus.post("Automatically selected test app: " + pkg)
        }
        if (pkg != target) return
        if (actualEvent.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            rememberManualProfileEntry(actualEvent)
        }
        if (busy || scanInFlight) return
        val now = System.currentTimeMillis()
        if (now - lastScanAt < 850L) return
        lastScanAt = now
        main.removeCallbacks(scanRunnable)
        main.postDelayed(scanRunnable, 350L)
    }

    private fun isSystemPackage(pkg: String) =
        pkg == "com.android.systemui" || pkg == "com.android.permissioncontroller" ||
        pkg == "com.google.android.permissioncontroller" || pkg == "com.android.launcher3" ||
        pkg.startsWith("com.motorola.launcher")

    // Learn only profile facts the user manually types into a labelled field.
    // Text set by the agent itself is ignored to avoid treating a model answer as user input.
    private fun rememberManualProfileEntry(event: AccessibilityEvent) {
        if (System.currentTimeMillis() < ignoreUserTextUntil) return
        val source = event.source ?: return
        try {
            if (!source.isEditable || source.isPassword) return
            val value = source.text?.toString()?.trim().orEmpty()
            if (value.isBlank() || value.length > 120) return

            var current = AccessibilityNodeInfo.obtain(source)
            var question = ""
            try {
                for (level in 0 until 4) {
                    val parent = current.parent ?: break
                    current.recycle()
                    current = parent
                    val nearby = mutableListOf<String>()
                    collectTextOnly(current, nearby, 0)
                    question = nearby.firstOrNull {
                        it.length in 2..220 && SurveyMemory.keyForQuestion(it).isNotBlank()
                    }.orEmpty()
                    if (question.isNotBlank()) break
                }
            } finally {
                runCatching { current.recycle() }
            }

            val key = SurveyMemory.keyForQuestion(question)
            if (key.isNotBlank() && SurveyMemory.put(this, key, value)) {
                SessionBus.post("Saved user-entered profile fact: " + key)
            }
        } catch (_: Exception) {
            // A transient or recycled accessibility node must never interrupt scanning.
        } finally {
            runCatching { source.recycle() }
        }
    }

    private fun collectTextOnly(node: AccessibilityNodeInfo, output: MutableList<String>, depth: Int) {
        if (depth > 8 || !node.isVisibleToUser) return
        val value = listOf(node.text?.toString(), node.contentDescription?.toString(), node.hintText?.toString())
            .filterNotNull().map { it.trim() }.firstOrNull { it.isNotBlank() }
        if (value != null) output.add(value)
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collectTextOnly(child, output, depth + 1)
            child.recycle()
        }
    }

    // Repeat scans for pages that update without accessibility events.
    private val scanRunnable: Runnable = object : Runnable {
        override fun run() {
            if (sessionActive && !guiUnloaded && SurveyTestSettings.enabled(this@SurveyTestAccessibilityService)) {
                scanCurrentWindow()
                main.postDelayed(this, 1800L)
            }
        }
    }

    private fun scanCurrentWindow() {
        if (!sessionActive || guiUnloaded || !SurveyTestSettings.enabled(this) || busy || scanInFlight) return
        val root = rootInActiveWindow ?: run {
            setPanelStatus("WAITING FOR APP WINDOW")
            setOutput("START is active, but Android has not exposed an app window yet. Keep the target app open and try again.")
            return
        }
        val windowId: Int
        val targetPackage = SurveyTestSettings.allowedPackage(this)
        try {
            val actualPackage = root.packageName?.toString().orEmpty()
            if (actualPackage != targetPackage) {
                setPanelStatus("WAITING FOR SELECTED APP")
                return
            }
            windowId = root.windowId
        } finally {
            runCatching { root.recycle() }
        }
        val scanId = ++scanGeneration
        scanInFlight = true
        markScanPhase("SCREEN CAPTURE")
        main.removeCallbacks(scanWatchdogRunnable)
        main.postDelayed(scanWatchdogRunnable, WATCHDOG_TICK_MS)
        setPanelStatus("CAPTURING SCREEN")
        captureScreenText(windowId) { ocrText ->
            if (scanId != scanGeneration || !scanInFlight ||
                !sessionActive || guiUnloaded || !SurveyTestSettings.enabled(this)) return@captureScreenText
            try {
                processScannedScreen(ocrText, scanId)
            } catch (e: Exception) {
                finishScan(scanId)
                lastFingerprint = ""
                setPanelStatus("SCAN ERROR — RETRYING")
                setOutput("The scan encountered an unexpected error: ${e.message ?: e.javaClass.simpleName}. The watchdog reset this scan; it is safe to try again.")
                SessionBus.post("Scan pipeline error: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun markScanPhase(value: String) {
        scanPhase = value
        phaseStartedAt = System.currentTimeMillis()
    }

    private fun finishScan(scanId: Long) {
        if (scanId != scanGeneration) return
        busy = false
        scanInFlight = false
        markScanPhase("IDLE")
        main.removeCallbacks(scanWatchdogRunnable)
    }

    // Detects stalled screenshot/OCR/model phases and invalidates late callbacks.
    private val scanWatchdogRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!scanInFlight || !sessionActive || guiUnloaded ||
                !SurveyTestSettings.enabled(this@SurveyTestAccessibilityService)) return

            val now = System.currentTimeMillis()
            val timeout = if (scanPhase == "LOCAL AI") AI_PHASE_WATCHDOG_MS else CAPTURE_PHASE_WATCHDOG_MS
            val elapsed = now - phaseStartedAt
            if (elapsed >= timeout) {
                val failedPhase = scanPhase
                scanGeneration += 1L
                scanInFlight = false
                busy = false
                markScanPhase("IDLE")
                main.removeCallbacks(this)
                lastFingerprint = ""
                setPanelStatus("WATCHDOG RESET — RETRYING")
                setOutput("The $failedPhase stage did not respond in time. I stopped waiting for this scan and reset its state. The same screen will be retried automatically. If local AI itself is stuck, its separate 60-second watchdog will cancel and rebuild the AI conversation.")
                SessionBus.post("WATCHDOG: timed out during $failedPhase after ${elapsed / 1000}s; scan state reset.")
            } else {
                main.postDelayed(this, WATCHDOG_TICK_MS)
            }
        }
    }

    // Captures only the currently armed app window. The bitmap exists in memory
    // only and is discarded after local OCR; no image file is created.
    private fun captureScreenText(windowId: Int, callback: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) {
            setPanelStatus("ACCESSIBILITY TEXT FALLBACK")
            callback("")
            return
        }
        setPanelStatus("CAPTURING SCREEN")
        val previousVisibility = panel?.visibility ?: View.VISIBLE
        // On API 30–33 display capture includes accessibility overlays. Hide the panel
        // during capture so it cannot be mistaken for page text or cover the form.
        if (Build.VERSION.SDK_INT < 34) panel?.visibility = View.INVISIBLE
        fun restorePanel() { if (Build.VERSION.SDK_INT < 34) panel?.visibility = previousVisibility }
        val screenshotCallback = object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                restorePanel()
                val buffer = screenshot.hardwareBuffer
                val hardwareBitmap = runCatching {
                    Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                }.getOrNull()
                if (hardwareBitmap == null) {
                    runCatching { buffer.close() }
                    callback("")
                    return
                }

                // ML Kit works reliably with a software ARGB bitmap. Keep it in
                // memory only; never write screenshots to shared storage.
                val bitmap = runCatching {
                    hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                }.getOrNull()
                runCatching { hardwareBitmap.recycle() }
                runCatching { buffer.close() }
                if (bitmap == null) {
                    callback("")
                    return
                }

                markScanPhase("SCREEN OCR")
                setPanelStatus("RUNNING ON-DEVICE OCR")
                val ocrTask = runCatching {
                    textRecognizer.process(InputImage.fromBitmap(bitmap, 0))
                }.getOrElse { error ->
                    runCatching { bitmap.recycle() }
                    setPanelStatus("OCR FAILED — USING ACCESSIBILITY TEXT")
                    SessionBus.post("Could not start screenshot OCR: " + (error.message ?: error.javaClass.simpleName))
                    callback("")
                    return
                }
                ocrTask
                    .addOnSuccessListener { result ->
                        setPanelStatus("OCR COMPLETE • STARTING ANALYSIS")
                        val visualLayout = result.textBlocks.flatMap { block ->
                            block.lines.mapNotNull { line ->
                                val box = line.boundingBox ?: return@mapNotNull null
                                "OCR_BOX: ${line.text} @ ${box.left},${box.top},${box.right},${box.bottom}"
                            }
                        }
                        runCatching { bitmap.recycle() }
                        callback((listOf(result.text) + visualLayout).joinToString("\n"))
                    }
                    .addOnFailureListener { error ->
                        runCatching { bitmap.recycle() }
                        setPanelStatus("OCR FAILED — USING ACCESSIBILITY TEXT")
                        SessionBus.post("Screenshot OCR failed: " + (error.message ?: error.javaClass.simpleName))
                        callback("")
                    }
            }

            override fun onFailure(errorCode: Int) {
                restorePanel()
                setPanelStatus("SCREEN CAPTURE FAILED — USING ACCESSIBILITY TEXT")
                SessionBus.post("Android screenshot capture failed with code " + errorCode)
                callback("")
            }
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                // API 34+: capture the app window without the floating overlay.
                takeScreenshotOfWindow(windowId, mainExecutor, screenshotCallback)
            } else {
                // API 30-33: only display capture is available.
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, screenshotCallback)
            }
        }.onFailure {
            restorePanel()
            callback("")
        }
    }

    private fun controlsForPrompt(root: AccessibilityNodeInfo): String {
        val controls = mutableListOf<Control>()
        val texts = mutableListOf<String>()
        collect(root, texts, controls, 0)
        val result = controls.take(80).joinToString("\n") {
            "label=${it.label}; editable=${it.editable}; checkable=${it.checkable}; clickable=${it.clickable}; bounds=${it.bounds}; class=${it.className}"
        }
        recycle(controls)
        return result.ifBlank { "No accessible controls found." }
    }

    private fun findForegroundAppPackage(): String {
        val own = packageName
        val candidates = windows.orEmpty()
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { window ->
                val root = window.root ?: return@mapNotNull null
                try {
                    val pkg = root.packageName?.toString().orEmpty()
                    if (pkg.isBlank() || pkg == own || isSystemPackage(pkg)) null else pkg
                } finally {
                    root.recycle()
                }
            }
        if (candidates.isNotEmpty()) return candidates.first()
        val root = rootInActiveWindow ?: return ""
        return try {
            root.packageName?.toString().orEmpty().takeUnless { it == own || isSystemPackage(it) }.orEmpty()
        } finally {
            root.recycle()
        }
    }

    private fun processScannedScreen(ocrText: String, scanId: Long) {
        if (scanId != scanGeneration || !scanInFlight ||
            !sessionActive || guiUnloaded || !SurveyTestSettings.enabled(this)) return
        val root = rootInActiveWindow ?: run {
            setPanelStatus("TEXT CAPTURED — WINDOW LOST")
            setOutput("Text capture finished, but Android closed the selected app window before it could be analysed.")
            finishScan(scanId)
            return
        }
        val accessibilityTexts = mutableListOf<String>()
        val controls = mutableListOf<Control>()
        val controlDescription: String
        try {
            if (root.packageName?.toString() != SurveyTestSettings.allowedPackage(this)) {
                setPanelStatus("WAITING FOR SELECTED APP")
                finishScan(scanId)
                return
            }
            collect(root, accessibilityTexts, controls, 0)
            controlDescription = controls.take(80).joinToString("\n") {
                "label=${it.label}; editable=${it.editable}; checkable=${it.checkable}; clickable=${it.clickable}; bounds=${it.bounds}; class=${it.className}"
            }.ifBlank { "No accessible controls found." }
        } finally {
            recycle(controls)
            runCatching { root.recycle() }
        }

        val ocrLines = ocrText.lines()
            .map { it.substringBefore(" @ ").removePrefix("OCR_BOX:").trim() }
            .filter { it.isNotBlank() }
        val lines = (ocrLines + accessibilityTexts)
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in 2..500 }
            .distinct()
        if (lines.isEmpty()) {
            setPanelStatus("NO TEXT FOUND")
            setOutput("The selected app is open, but neither screenshot OCR nor Android Accessibility exposed readable text.\n\nTry opening the actual question page (not a loading screen). If the page is a custom canvas or protected view, Android may not expose its text.")
            SessionBus.post("Scan completed: no readable text from OCR or Accessibility.")
            finishScan(scanId)
            return
        }

        val pageText = lines.joinToString("\n")
        val stamp = MessageDigest.getInstance("SHA-256").digest(pageText.toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (stamp == lastFingerprint) {
            setPanelStatus("SCREEN UNCHANGED")
            finishScan(scanId)
            return
        }
        lastFingerprint = stamp
        busy = true
        markScanPhase("LOCAL AI")
        main.removeCallbacks(scanWatchdogRunnable)
        main.postDelayed(scanWatchdogRunnable, WATCHDOG_TICK_MS)
        setPanelStatus("READ ${lines.size} LINES • ANALYSING")
        setOutput("Read ${lines.size} text lines (${ocrLines.size} from screenshot OCR, ${accessibilityTexts.size} from Accessibility).\n\nAnalysing questions and matching visible answer fields…")
        val prompt = """
            You are a character simulator for a fictional BitLife-style test persona in an authorised sandbox.
            Analyse the current screen and extract every actual question or answer-requesting field.
            Preserve exact question wording and attach only the relevant visible choices.
            Do not mistake headings, instructions, navigation labels, buttons, or choices for questions.
            The supplied profile is a fictional character profile, not verified information about the device owner.
            Answer EVERY extracted question. Never output UNKNOWN, blank, unavailable, or needs confirmation.
            For profile questions, use the saved profile exactly when a matching fact exists.
            For missing profile details, invent a plausible, ordinary, internally consistent fictional answer
            that fits the character's existing age/life stage, student status, household and other saved facts.
            If you invent a reusable detail, include it in profileUpdates so it is remembered on later screens.
            Keep invented details consistent across future scans. Never overwrite supplied profile facts.
            For postcode questions, use the saved fictional placeholder exactly; do not claim it is a real,
            deliverable postcode or a real person's address.
            For general knowledge, provide the best factual answer you know. For opinion questions, choose a
            reasonable fictional preference and keep it consistent. If choices are shown, choose the best fit
            and return its exact visible wording.
            Do not click, type, select, scroll, or submit anything. Only suggest answers in the output.
            Return valid compact JSON only, no markdown:
            {"questions":[{"question":"","type":"personal|general|choice|opinion","choices":[],"suggestedAnswer":"","source":"profile|simulated|knowledge","confidence":0.0,"fieldTarget":""}],"profileUpdates":{},"notes":""}
            Saved fictional character profile:
            ${SurveyMemory.asPromptText(this)}
            Visible controls:
            ${controlDescription.lines().take(30).joinToString("\n")}
            Screen text:
            ${lines.take(60).joinToString("\n").take(6500)}
        """.trimIndent()

        setPanelStatus("LOCAL AI ANALYSING • 60S WATCHDOG")
        SurveyBrain.ask(prompt) { raw, error ->
            main.post {
                if (scanId != scanGeneration) return@post
                finishScan(scanId)
                if (!sessionActive || guiUnloaded || !SurveyTestSettings.enabled(this)) return@post
                if (error != null) {
                    lastFingerprint = ""
                    setPanelStatus("AI ANALYSIS ERROR")
                    setOutput("SCREEN TEXT WAS READ SUCCESSFULLY.\n\nLocal AI analysis failed: $error\n\nRecognised text:\n" + lines.take(70).joinToString("\n"))
                    SessionBus.post("OCR completed; local AI analysis failed: " + error)
                } else {
                    val result = parseQuestionOutput(raw.orEmpty())
                    if (result.isBlank()) {
                        setPanelStatus("AI RESPONSE FORMAT ERROR")
                        setOutput("SCREEN TEXT WAS READ SUCCESSFULLY, BUT THE MODEL DID NOT RETURN USABLE QUESTION DATA.\n\nRecognised text:\n" + lines.take(70).joinToString("\n") + "\n\nRaw model response:\n" + raw.orEmpty().take(1800))
                        SessionBus.post("OCR completed; model response could not be parsed.")
                    } else {
                        setPanelStatus("COMPLETE")
                        setOutput(result)
                        SessionBus.post("Screen processed: ${lines.size} text lines; ${ocrLines.size} OCR lines.")
                    }
                }
            }
        }
    }

    private fun parseQuestionOutput(raw: String): String {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return ""
        val json = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return ""

        // Persist newly invented fictional details without replacing supplied starter facts.
        val updates = json.optJSONObject("profileUpdates")
        if (updates != null) {
            val keys = updates.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = updates.optString(key).trim()
                if (value.isNotBlank() && value.length <= 180) {
                    SurveyMemory.putIfAbsent(this, key, value)
                }
            }
        }

        val questions = json.optJSONArray("questions") ?: return ""
        val out = StringBuilder("FICTIONAL TEST CHARACTER • SUGGESTED ANSWERS\n")
        var count = 0
        for (i in 0 until questions.length()) {
            val item = questions.optJSONObject(i) ?: continue
            val question = item.optString("question").trim()
            if (question.isBlank()) continue
            count++
            out.append("\n").append(count).append(". ").append(question)
            val choices = item.optJSONArray("choices")
            if (choices != null && choices.length() > 0) {
                val labels = (0 until choices.length()).map { choices.optString(it) }.filter { it.isNotBlank() }
                if (labels.isNotEmpty()) out.append("\n   Choices: ").append(labels.joinToString(" / "))
            }
            val fieldTarget = item.optString("fieldTarget").trim()
            if (fieldTarget.isNotBlank()) out.append("\n   Matching answer box: ").append(fieldTarget)
            val answer = item.optString("suggestedAnswer").trim()
            val source = item.optString("source", "simulated")
            val displayAnswer = answer.ifBlank { "A plausible fictional answer could not be generated for this item." }
            val sourceLabel = when (source) {
                "profile" -> "PROFILE"
                "knowledge" -> "GENERAL KNOWLEDGE"
                else -> "SIMULATED"
            }
            out.append("\n   Suggested answer: ").append(displayAnswer)
            out.append("\n   Answer type: ").append(sourceLabel)
            out.append("\n")
        }
        val notes = json.optString("notes").trim()
        if (notes.isNotBlank()) out.append("\nNotes: ").append(notes)
        if (count == 0) return ""
        out.append("\nCharacter memory: ").append(SurveyMemory.factCount(this)).append(" saved details.")
        return out.toString().trim()
    }

    private fun findQuestion(texts: List<String>): String {
        val questions = texts.map { it.trim() }
            .filter { it.contains("?") && it.length in 5..300 }
            .distinct()
            .takeLast(10)
        return if (questions.isNotEmpty()) questions.joinToString("\n") {
            "QUESTION: " + it
        } else texts.lastOrNull { it.length in 12..220 }.orEmpty()
    }

    private fun fingerprint(question: String, controls: List<Control>): String {
        val source = question + "|" + controls.joinToString("|") {
            it.label + ":" + it.editable + ":" + it.checkable + ":" + it.clickable + ":" + it.scrollable + ":" + it.bounds
        }
        return MessageDigest.getInstance("SHA-256").digest(source.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun collect(node: AccessibilityNodeInfo, texts: MutableList<String>, controls: MutableList<Control>, depth: Int) {
        if (depth > 18 || !node.isVisibleToUser) return
        val label = listOf(node.text?.toString(), node.contentDescription?.toString(), node.hintText?.toString())
            .filterNotNull().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
        if (label.isNotBlank()) texts.add(label)
        if (node.isEditable || node.isCheckable || node.isClickable || node.isScrollable) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            controls.add(Control(
                AccessibilityNodeInfo.obtain(node),
                label.ifBlank { node.className?.toString().orEmpty() },
                node.isEditable,
                node.isCheckable,
                node.isClickable,
                node.isScrollable,
                node.className?.toString().orEmpty(),
                "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
            ))
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, texts, controls, depth + 1)
            child.recycle()
        }
    }

    private fun recycle(controls: List<Control>) { controls.forEach { runCatching { it.node.recycle() } } }

    // Some custom controls expose bounds but do not implement ACTION_CLICK.
    // Fall back to a short accessibility gesture at the centre of that exact node.
    private fun tapControl(node: AccessibilityNodeInfo): Boolean {
        if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.isEmpty) return false
        val path = Path().apply {
            moveTo(bounds.exactCenterX(), bounds.exactCenterY())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 90L))
            .build()
        return runCatching { dispatchGesture(gesture, null, main) }.getOrDefault(false)
    }

    // Scroll only within the selected, accessibility-exposed scroll container.
    private fun scrollControl(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (node.performAction(action)) return true
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.width() < dp(40) || bounds.height() < dp(80)) return false
        val x = bounds.exactCenterX()
        val fromY = if (forward) bounds.bottom - dp(35).toFloat() else bounds.top + dp(35).toFloat()
        val toY = if (forward) bounds.top + dp(35).toFloat() else bounds.bottom - dp(35).toFloat()
        val path = Path().apply {
            moveTo(x, fromY)
            lineTo(x, toY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 360L))
            .build()
        return runCatching { dispatchGesture(gesture, null, main) }.getOrDefault(false)
    }

    private fun parseDecision(raw: String): JSONObject? {
        val start = raw.indexOf('{'); val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
    }

    private fun applyDecision(d: JSONObject, oldStamp: String) {
        if (!sessionActive || guiUnloaded || !SurveyTestSettings.enabled(this)) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != SurveyTestSettings.allowedPackage(this)) return
        captureScreenText(root.windowId) { currentOcr ->
            main.post { applyDecisionWithFreshScreen(d, oldStamp, currentOcr) }
        }
    }

    private fun applyDecisionWithFreshScreen(d: JSONObject, oldStamp: String, ocrText: String) {
        if (!sessionActive || guiUnloaded || !SurveyTestSettings.enabled(this)) return
        val kind = d.optString("kind", "unknown").lowercase()
        val target = d.optInt("target", -1)
        val answer = d.optString("answer", "")
        val confidence = d.optDouble("confidence", 0.0)
        val memoryKey = d.optString("memoryKey", "")
        val memoryValue = d.optString("memoryValue", "")
        val reason = d.optString("reason", "")
        if (kind == "unknown" || confidence < 0.55) {
            setPanelStatus("NEEDS INPUT")
            SessionBus.post("NEEDS INPUT: " + reason.ifBlank { "Not enough confidence." })
            return
        }
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != SurveyTestSettings.allowedPackage(this)) return
        val texts = mutableListOf<String>(); val controls = mutableListOf<Control>()
        collect(root, texts, controls, 0)
        ocrText.lines().map { it.trim() }.filter { it.isNotBlank() }
            .forEach { if (!texts.contains(it)) texts.add(it) }
        if (fingerprint(findQuestion(texts), controls) != oldStamp) {
            recycle(controls); SessionBus.post("Screen changed during reasoning. Action cancelled."); return
        }
        val indexed = controls.getOrNull(target)
        val c = when (kind) {
            "text" -> indexed?.takeIf { it.editable }
            "choice" -> indexed?.takeIf {
                it.checkable || (answer.isNotBlank() && it.label.contains(answer, ignoreCase = true))
            }
            "click" -> indexed?.takeIf { it.clickable }
            "scroll" -> indexed?.takeIf { it.scrollable }
            "next" -> controls.firstOrNull {
                it.clickable && (it.label.contains("next", true) || it.label.contains("continue", true))
            } ?: indexed
            else -> indexed
        }
        val acted = when (kind) {
            "text" -> if (c?.editable == true && answer.isNotBlank()) {
                ignoreUserTextUntil = System.currentTimeMillis() + 1800L
                c.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, answer)
                })
            } else false
            "choice", "click" -> if (c != null && (c.checkable || c.clickable)) {
                tapControl(c.node)
            } else false
            "scroll" -> if (c?.scrollable == true) {
                val direction = d.optString("direction", "forward").lowercase()
                val action = if (direction == "backward") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                scrollControl(c.node, action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            } else false
            "next" -> {
                val label = c?.label.orEmpty().lowercase()
                if (c?.clickable == true && (label.contains("next") || label.contains("continue")))
                    tapControl(c.node) else false
            }
            else -> false
        }
        if (acted && c != null) showClickMarker(c.node)
        recycle(controls)
        if (acted) {
            setPanelStatus("ANSWERED — SCANNING")
            SessionBus.post("TEST ACTION: " + kind + " | " + reason)
            // Profile learning is driven by explicit user text-entry events, not
            // by the model's own generated answers. This prevents guesses becoming facts.
            lastFingerprint = ""
        } else {
            setPanelStatus("NO ACTION")
            SessionBus.post("AI target did not match an available control.")
        }
    }

    private fun scrollCurrentScreenDown(): Boolean {
        if (!sessionActive || guiUnloaded || !SurveyTestSettings.enabled(this)) return false
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != SurveyTestSettings.allowedPackage(this)) return false
        val nodes = mutableListOf<Control>()
        val texts = mutableListOf<String>()
        collect(root, texts, nodes, 0)
        val target = nodes.filter { it.scrollable }.maxByOrNull {
            val bounds = Rect()
            it.node.getBoundsInScreen(bounds)
            bounds.width().toLong() * bounds.height().toLong()
        }
        val moved = target?.let { scrollControl(it.node, true) } ?: false
        recycle(nodes)
        if (moved) {
            lastFingerprint = ""
            setPanelStatus("SCROLLED DOWN — READING NEXT SECTION")
        } else {
            setPanelStatus("NO MORE ACCESSIBLE CONTENT BELOW")
        }
        return moved
    }

    private val autoScrollRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!autoScrollEnabled || !sessionActive || guiUnloaded || !SurveyTestSettings.enabled(this@SurveyTestAccessibilityService)) return
            if (scrollCurrentScreenDown()) {
                main.postDelayed(scanRunnable, 550L)
                main.postDelayed(this, 2200L)
            } else {
                autoScrollEnabled = false
                setPanelStatus("AUTO SCROLL PAUSED — BOTTOM REACHED")
            }
        }
    }

    private fun createFloatingControls() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 24, 24))
                setStroke(dp(1), Color.rgb(78, 78, 78))
                cornerRadius = dp(12).toFloat()
            }
            elevation = dp(12).toFloat()
        }
        val header = TextView(this).apply {
            text = "AUTOPILOT AI  •  DRAG"
            textSize = 12f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(Color.WHITE)
            setPadding(dp(9), dp(10), dp(9), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(43, 43, 43))
                cornerRadius = dp(7).toFloat()
            }
            setOnTouchListener { _, event -> dragPanel(event) }
        }
        box.addView(header, LinearLayout.LayoutParams(-1, dp(38)))
        panelStatus = TextView(this).apply {
            text = "STOPPED"
            textSize = 10f
            setTextColor(Color.LTGRAY)
            setPadding(dp(3), dp(9), dp(3), dp(7))
        }
        box.addView(panelStatus)
        val output = TextView(this).apply {
            text = "Press START to extract questions from the current screen."
            textSize = 12f
            setTextColor(Color.rgb(235, 235, 235))
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setTextIsSelectable(true)
        }
        outputView = output
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            background = GradientDrawable().apply {
                setColor(Color.rgb(13, 13, 13))
                cornerRadius = dp(7).toFloat()
            }
            addView(output, ViewGroup.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        box.addView(scroll, LinearLayout.LayoutParams(-1, dp(112)))
        box.addView(makeButton("START") {
            val activePackage = findForegroundAppPackage()
            if (activePackage.isBlank()) {
                setPanelStatus("OPEN THE APP FIRST")
                setOutput("I couldn't identify the foreground app. Open the app you want to inspect, then press START again.")
            } else if (!SurveyBrain.isReady()) {
                SurveyTestSettings.setAllowedPackage(this, activePackage)
                SurveyTestSettings.setEnabled(this, true)
                setPanelStatus("APP SELECTED — AI NOT LOADED")
                setOutput("Selected: " + activePackage + "\nOpen AutoPilot AI and load its offline model, then return and press START.")
            } else {
                SurveyTestSettings.setAllowedPackage(this, activePackage)
                SurveyTestSettings.setEnabled(this, true)
                scanGeneration += 1L
                scanInFlight = false
                busy = false
                markScanPhase("IDLE")
                main.removeCallbacks(scanWatchdogRunnable)
                lastFingerprint = ""
                lastScanAt = 0L
                main.removeCallbacks(scanRunnable)
                setPanelStatus("READING " + activePackage)
                setOutput("App selected. Reading visible text and locating answer fields…")
                SessionBus.post("Selected foreground app: " + activePackage)
                main.post(scanRunnable)
            }
        })
        box.addView(makeButton("STOP") {
            autoScrollEnabled = false
            main.removeCallbacks(autoScrollRunnable)
            SurveyTestSettings.setEnabled(this, false)
            SurveyTestSettings.clearTarget(this)
            SurveyBrain.cancelCurrent()
            scanGeneration += 1L
            scanInFlight = false
            busy = false
            markScanPhase("IDLE")
            main.removeCallbacks(scanWatchdogRunnable)
            main.removeCallbacks(scanRunnable)
            setPanelStatus("STOPPED")
            setOutput("Scanning paused. Press START to scan again. Saved memory is unchanged.")
            SessionBus.post("Scanning stopped by the user.")
        })
        box.addView(makeButton("FORCE STOP") {
            autoScrollEnabled = false
            main.removeCallbacks(autoScrollRunnable)
            unloadGui()
        })
        panel = box
        panelParams = WindowManager.LayoutParams(
            dp(218), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(10)
            y = dp(110)
        }
        runCatching { wm?.addView(box, panelParams) }
        expanded = true
    }

    // FORCE STOP disarms automation, cancels queued scans, unloads the local model,
    // removes the floating panel and notification, and disables this AccessibilityService.
    // Saved profile memory is stored separately and is never cleared here.
    private fun unloadGui() {
        if (!sessionActive) return
        sessionActive = false
        guiUnloaded = true
        SurveyTestSettings.setEnabled(this, false)
        SurveyTestSettings.clearTarget(this)
        scanGeneration += 1L
        scanInFlight = false
        lastFingerprint = ""
        busy = false
        markScanPhase("IDLE")
        autoScrollEnabled = false
        main.removeCallbacksAndMessages(null)

        runCatching { panel?.let { wm?.removeView(it) } }
        runCatching { bubble?.let { wm?.removeView(it) } }
        runCatching { clickMarker?.let { wm?.removeView(it) } }
        panel = null
        bubble = null
        clickMarker = null
        expanded = false

        SurveyBrain.unload()
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(7309)
        }
        SessionBus.post("STOPPED. Automation disarmed, local AI unloading, overlays removed. Accessibility service disabled; re-enable it manually to use the agent again.")
        runCatching { disableSelf() }
    }

    private fun showClickMarker(node: AccessibilityNodeInfo) {
        val bounds = android.graphics.Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.isEmpty) return
        main.post {
            val manager = wm ?: return@post
            runCatching { clickMarker?.let { manager.removeView(it) } }
            val marker = TextView(this).apply {
                text = "CLICK"
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.argb(35, 20, 180, 90))
                    setStroke(dp(3), Color.rgb(20, 210, 100))
                    cornerRadius = dp(5).toFloat()
                }
                elevation = dp(12).toFloat()
            }
            val params = WindowManager.LayoutParams(
                maxOf(dp(44), bounds.width()), maxOf(dp(30), bounds.height()),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = bounds.left
                y = bounds.top
            }
            clickMarker = marker
            runCatching { manager.addView(marker, params) }
            main.postDelayed({
                runCatching { clickMarker?.let { manager.removeView(it) } }
                clickMarker = null
            }, 2000L)
        }
    }

    private fun makeButton(label: String, action: () -> Unit) =
        Button(this).apply { text = label; isAllCaps = false; textSize = 11f; setOnClickListener { action() } }

    private fun togglePanel() {
        val manager = wm ?: return; val view = panel ?: return
        if (expanded) { runCatching { manager.removeView(view) }; expanded = false }
        else { runCatching { manager.addView(view, panelParams) }; expanded = true }
    }

    private var startX = 0
    private var startY = 0
    private var downX = 0f
    private var downY = 0f
    private fun dragPanel(e: MotionEvent): Boolean {
        val p = panelParams ?: return false
        when (e.action) {
            MotionEvent.ACTION_DOWN -> { startX = p.x; startY = p.y; downX = e.rawX; downY = e.rawY; return true }
            MotionEvent.ACTION_MOVE -> {
                p.x = startX - (e.rawX - downX).toInt()
                p.y = startY + (e.rawY - downY).toInt()
                runCatching { wm?.updateViewLayout(panel, p) }; return true
            }
        }
        return false
    }

    private fun setPanelStatus(value: String) { main.post { panelStatus?.text = value } }

    private fun setOutput(value: String) {
        main.post { outputView?.text = value.take(16000) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showNotification() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel("survey_test_agent", "Survey test agent", NotificationManager.IMPORTANCE_LOW))
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "survey_test_agent")
            else @Suppress("DEPRECATION") Notification.Builder(this)
        manager.notify(7309, builder.setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("Survey Test Agent").setContentText("Floating controls are active.")
            .setOngoing(true).build())
    }

    override fun onInterrupt() {
        SurveyTestSettings.setEnabled(this, false)
        SurveyTestSettings.clearTarget(this)
        scanGeneration += 1L
        scanInFlight = false
        busy = false
        markScanPhase("IDLE")
        main.removeCallbacks(scanWatchdogRunnable)
        lastFingerprint = ""
        SessionBus.post("Android interrupted accessibility. Automation paused.")
    }
    override fun onDestroy() {
        sessionActive = false
        SurveyTestSettings.setEnabled(this, false)
        SurveyTestSettings.clearTarget(this)
        scanGeneration += 1L
        scanInFlight = false
        busy = false
        markScanPhase("IDLE")
        autoScrollEnabled = false
        main.removeCallbacksAndMessages(null)
        SurveyBrain.unload()
        runCatching { bubble?.let { wm?.removeView(it) } }
        runCatching { panel?.let { wm?.removeView(it) } }
        runCatching { clickMarker?.let { wm?.removeView(it) } }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(7309)
        runCatching { textRecognizer.close() }
        super.onDestroy()
    }
}

object SurveyTestSettings {
    private const val PREFS = "survey_test_settings"
    fun enabled(c: android.content.Context) = c.getSharedPreferences(PREFS, 0).getBoolean("enabled", false)
    fun setEnabled(c: android.content.Context, v: Boolean) = c.getSharedPreferences(PREFS, 0).edit().putBoolean("enabled", v).apply()
    fun allowedPackage(c: android.content.Context) = c.getSharedPreferences(PREFS, 0).getString("allowed_package", "").orEmpty()
    fun setAllowedPackage(c: android.content.Context, v: String) = c.getSharedPreferences(PREFS, 0).edit().putString("allowed_package", v.trim()).apply()
    fun clearTarget(c: android.content.Context) = c.getSharedPreferences(PREFS, 0).edit().remove("allowed_package").apply()
}
