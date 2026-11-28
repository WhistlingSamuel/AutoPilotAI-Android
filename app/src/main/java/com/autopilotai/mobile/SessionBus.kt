package com.autopilotai.mobile

import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object SessionBus {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val history = ArrayDeque<String>()
    fun post(message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val line = "[$stamp] $message"
        synchronized(history) {
            history.addLast(line)
            while (history.size > 80) history.removeFirst()
        }
        main.post { listeners.forEach { listener -> runCatching { listener(line) } } }
    }
    fun addListener(listener: (String) -> Unit) {
        listeners.addIfAbsent(listener)
        val old = synchronized(history) { history.toList() }
        main.post { old.forEach { line -> runCatching { listener(line) } } }
    }
    fun removeListener(listener: (String) -> Unit) { listeners.remove(listener) }
    fun snapshot(): List<String> = synchronized(history) { history.toList() }
}
object SessionConfig {
    @Volatile var task: String = ""
        private set
    @Volatile var taskRevision: Long = 0L
        private set
    @Volatile var onTaskChanged: (() -> Unit)? = null

    @Synchronized
    fun setTask(value: String): Long {
        val cleaned = value.trim()
        if (cleaned == task) return taskRevision
        task = cleaned
        taskRevision += 1L
        runCatching { onTaskChanged?.invoke() }
        return taskRevision
    }

    @Synchronized
    fun snapshotTask(): Pair<String, Long> = task to taskRevision
}
