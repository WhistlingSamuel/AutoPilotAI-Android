package com.autopilotai.mobile

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class OverlayService : Service() {
    private var wm: WindowManager? = null
    private var root: LinearLayout? = null
    private var taskEditor: EditText? = null
    private var output: TextView? = null
    private var outputScroll: ScrollView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private val listener: (String) -> Unit = { appendLine(it) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("task")?.let { SessionConfig.setTask(it) }
        if (root != null) {
            taskEditor?.setText(SessionConfig.task)
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) {
            SessionBus.post("Overlay permission is missing. Enable Display over other apps.")
            stopSelf()
            return START_NOT_STICKY
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        try {
            buildPanel()
            SessionBus.addListener(listener)
            SessionBus.post("Floating control panel ready.")
        } catch (e: Exception) {
            SessionBus.post("Could not create floating panel: ${e.javaClass.simpleName}: ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun buildPanel() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(8))
            setBackgroundColor(Color.rgb(31, 31, 31))
        }

        val header = TextView(this).apply {
            text = "AUTOPILOT AI   |   DRAG TO MOVE"
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(11), dp(8), dp(11))
            setBackgroundColor(Color.rgb(68, 68, 68))
        }
        container.addView(header, LinearLayout.LayoutParams(-1, -2))

        val editor = EditText(this).apply {
            hint = "Type what you want the assistant to do..."
            setText(SessionConfig.task)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            textSize = 13f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(Color.rgb(48, 48, 48))
        }
        taskEditor = editor
        editor.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) setOverlayFocusable(true)
            false
        }
        editor.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) setOverlayFocusable(false)
        }
        container.addView(editor, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        val apply = makeButton("UPDATE TASK NOW") {
            val task = taskEditor?.text?.toString()?.trim().orEmpty()
            if (task.isBlank()) {
                SessionBus.post("Task not changed: enter an instruction first.")
            } else {
                val revision = SessionConfig.setTask(task)
                SessionBus.post(if (CaptureService.isCaptureActive()) "TASK UPDATED (v$revision). The next Groq scan will use this task." else "TASK SAVED (v$revision), but automation is NOT running. Open the main app and press START to begin screen capture.")
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(taskEditor?.windowToken, 0)
                taskEditor?.clearFocus()
                setOverlayFocusable(false)
            }
        }
        container.addView(apply, LinearLayout.LayoutParams(-1, -2))

        val rowOne = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rowOne.addView(makeButton("PAUSE") {
            if (GameAccessibilityService.isRunning()) GameAccessibilityService.pauseAutomation()
            else SessionBus.post("Nothing is running to pause.")
        }, LinearLayout.LayoutParams(0, -2, 1f))
        rowOne.addView(makeButton("RESUME") {
            if (GameAccessibilityService.resumeAutomation()) SessionBus.post("Resume requested.")
            else SessionBus.post(if (!CaptureService.isCaptureActive()) "Cannot resume: no screen-capture session is running. Open the main AutoPilot app and press START, then approve screen capture." else "Cannot resume: Accessibility is not connected. Re-enable it in Android Settings.")
        }, LinearLayout.LayoutParams(0, -2, 1f))
        container.addView(rowOne)

        val rowTwo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rowTwo.addView(makeButton("STOP SESSION") {
            GameAccessibilityService.stopAutomation()
            stopService(Intent(this@OverlayService, CaptureService::class.java))
            SessionBus.post("Stop requested from floating panel.")
        }, LinearLayout.LayoutParams(0, -2, 1f))
        rowTwo.addView(makeButton("OPEN APP") {
            val launch = packageManager.getLaunchIntentForPackage(packageName)
            launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (launch != null) startActivity(launch)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        container.addView(rowTwo)

        val label = TextView(this).apply {
            text = "LIVE OUTPUT"
            textSize = 11f
            setTextColor(Color.rgb(150, 215, 160))
            setPadding(dp(4), dp(8), dp(4), dp(4))
        }
        container.addView(label)

        output = TextView(this).apply {
            text = "Waiting for events..."
            textSize = 11f
            setTextColor(Color.LTGRAY)
            setPadding(dp(6), dp(5), dp(6), dp(5))
        }
        outputScroll = ScrollView(this).apply {
            addView(output)
            setBackgroundColor(Color.rgb(16, 16, 16))
        }
        container.addView(outputScroll, LinearLayout.LayoutParams(-1, dp(145)))

        container.addView(makeButton("HIDE PANEL") { stopSelf() }, LinearLayout.LayoutParams(-1, -2))

        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            dp(305),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
            y = dp(100)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        layoutParams = params

        header.setOnTouchListener(object : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var originX = 0
            private var originY = 0
            override fun onTouch(view: View, event: MotionEvent): Boolean {
                val p = layoutParams ?: return false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        originX = p.x
                        originY = p.y
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        p.x = (originX - (event.rawX - downX).toInt()).coerceAtLeast(0)
                        p.y = (originY + (event.rawY - downY).toInt()).coerceAtLeast(0)
                        root?.let { runCatching { wm?.updateViewLayout(it, p) } }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        })

        root = container
        wm?.addView(container, params)
    }

    private fun setOverlayFocusable(focusable: Boolean) {
        val params = layoutParams ?: return
        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        params.flags = if (focusable) baseFlags
        else baseFlags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { root?.let { wm?.updateViewLayout(it, params) } }
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setOnClickListener { action() }
        }

    private fun appendLine(line: String) {
        val view = output ?: return
        val lines = (view.text.toString() + "\n" + line).lines().takeLast(50)
        view.text = lines.joinToString("\n")
        outputScroll?.post { outputScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        SessionBus.removeListener(listener)
        root?.let { view -> runCatching { wm?.removeView(view) } }
        root = null
        wm = null
        super.onDestroy()
    }
}
