package com.autopilotai.mobile

import android.content.Context
import org.json.JSONObject

object SurveyMemory {
    private const val PREFS = "survey_test_memory"
    private const val DATA = "profile"

    @Synchronized
    fun read(context: Context): JSONObject {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(DATA, null)
        if (raw.isNullOrBlank()) {
            return JSONObject()
                .put("age", "22")
                .put("persona", "synthetic test persona; not a real person's details")
        }
        return runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
    }

    @Synchronized
    fun write(context: Context, profile: JSONObject) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(DATA, profile.toString()).apply()
    }

    @Synchronized
    fun put(context: Context, key: String, value: String) {
        if (key.isBlank() || value.isBlank()) return
        val profile = read(context)
        profile.put(key.trim(), value.trim())
        write(context, profile)
    }

    fun asPromptText(context: Context): String {
        val profile = read(context)
        val lines = mutableListOf<String>()
        val keys = profile.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            lines += "$key = ${profile.optString(key)}"
        }
        return lines.joinToString("\n")
    }

    fun toEditorText(context: Context): String {
        val profile = read(context)
        val lines = mutableListOf<String>()
        val keys = profile.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            lines += "$key=${profile.optString(key)}"
        }
        return lines.sorted().joinToString("\n")
    }

    fun fromEditorText(context: Context, text: String) {
        val profile = JSONObject()
        text.lines().forEach { line ->
            val split = line.indexOf('=')
            if (split > 0) {
                val key = line.substring(0, split).trim()
                val value = line.substring(split + 1).trim()
                if (key.isNotBlank() && value.isNotBlank()) profile.put(key, value)
            }
        }
        if (!profile.has("persona")) {
            profile.put("persona", "synthetic test persona; not a real person's details")
        }
        write(context, profile)
    }
}
