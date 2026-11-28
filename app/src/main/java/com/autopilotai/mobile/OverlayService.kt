package com.autopilotai.mobile

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object SessionBus {
    @Volatile var listener: ((String) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    fun post(message: String) {
        main.post { listener?.invoke(message) }
    }
}

object SessionConfig {
    @Volatile var task: String = ""
}

class OverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var panel: LinearLayout? = null
    private var taskInput: EditText? = null
    private var output: TextView? = null
    private var scroll: ScrollView? = null
    private var paused = false
    private var params: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (panel != null) {
            intent?.getStringExtra("task")?.let { taskInput?.setText(it); SessionConfig.task = it }
            return START_NOT_STICKY
        }
        intent?.getStringExtra("task")?.let { SessionConfig.task = it }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        buildPanel()
        SessionBus.listener = { appendOutput(it) }
        appendOutput("Floating controls ready.")
        return START_NOT_STICKY
    }

    private fun buildPanel() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            setBackgroundColor(Color.rgb(30, 30, 30))
        }

        val header = TextView(this).apply {
            text = "AUTOPILOT AI   •   DRAG HERE"
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            setBackgroundColor(Color.rgb(65, 65, 65))
        }
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        taskInput = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            hint = "Describe what you want it to do..."
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP
            setPadding(dp(8), dp(5), dp(8), dp(5))
            setBackgroundColor(Color.rgb(48, 48, 48))
            setText(SessionConfig.task)
        }
        root.addView(taskInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        val apply = Button(this).apply {
            text = "APPLY TASK"
            setOnClickListener {
                val value = taskInput?.text?.toString()?.trim().orEmpty()
                if (value.isBlank()) appendOutput("Enter a task before applying.")
                else {
                    SessionConfig.task = value
                    appendOutput("Task updated: $value")
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                        .hideSoftInputFromWindow(taskInput?.windowToken, 0)
                    taskInput?.clearFocus()
                }
            }
        }
        root.addView(apply, LinearLayout.LayoutParams(-1, -2))

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pause = Button(this).apply {
            text = "PAUSE"
            setOnClickListener {
                paused = !paused
                if (paused) {
                    GameAccessibilityService.pauseAutomation()
                    text = "RESUME"
                    appendOutput("Paused.")
                } else {
                    if (GameAccessibilityService.resumeAutomation()) {
                        text = "PAUSE"
                        appendOutput("Resumed.")
                    } else appendOutput("Cannot resume: Accessibility is disconnected.")
                }
            }
        }
        val stop = Button(this).apply {
            text = "STOP"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(145, 35, 35))
            setOnClickListener {
                appendOutput("Stop requested.")
                GameAccessibilityService.stopAutomation()
                stopService(Intent(this@OverlayService, CaptureService::class.java))
                stopSelf()
            }
        }
        controls.addView(pause, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(stop, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(controls)

        val outputLabel = TextView(this).apply {
            text = "LIVE OUTPUT"
            textSize = 11f
            setTextColor(Color.rgb(150, 210, 160))
            setPadding(dp(4), dp(7), dp(4), dp(3))
        }
        root.addView(outputLabel)

        output = TextView(this).apply {
            text = "Waiting for session..."
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(dp(6), dp(5), dp(6), dp(5))
        }
        scroll = ScrollView(this).apply {
            addView(output)
            setBackgroundColor(Color.rgb(20, 20, 20))
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, dp(112)))

        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        params = WindowManager.LayoutParams(
            dp(285), WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
            y = dp(110)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        header.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val p = params ?: return false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = p.x; startY = p.y
                        touchX = event.rawX; touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        p.x = (startX - (event.rawX - touchX).toInt()).coerceAtLeast(0)
                        p.y = (startY + (event.rawY - touchY).toInt()).coerceAtLeast(0)
                        panel?.let { windowManager?.updateViewLayout(it, p) }
                        return true
                    }
                    MotionEvent.ACTION_UP -> return true
                }
                return false
            }
        })

        panel = root
        windowManager?.addView(root, params)
    }

    private fun appendOutput(message: String) {
        val view = output ?: return
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        val old = view.text.toString()
        val lines = (old + "\n[$stamp] $message").lines().takeLast(24)
        view.text = lines.joinToString("\n")
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        SessionBus.listener = null
        panel?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        panel = null
        super.onDestroy()
    }
}
