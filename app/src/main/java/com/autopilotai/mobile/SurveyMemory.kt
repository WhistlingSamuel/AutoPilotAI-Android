package com.autopilotai.mobile

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Small, persistent on-device profile.
 *
 * SharedPreferences lives in the app's private data directory, so normal app
 * updates and process restarts keep these facts. It is intentionally not
 * tied to the floating panel or model lifetime.
 */
object SurveyMemory {
    private const val PREFS = "survey_test_memory"
    private const val DATA = "profile"

    // Different phrasings map to one stable field, preventing duplicate facts.
    private val aliases = mapOf(
        "age" to setOf("age", "your age", "what is your age", "how old are you", "years old"),
        "date_of_birth" to setOf("date of birth", "birth date", "birthday", "dob"),
        "full_name" to setOf("name", "full name", "your name"),
        "first_name" to setOf("first name", "given name"),
        "last_name" to setOf("last name", "surname", "family name"),
        "country" to setOf("country", "where do you live", "country of residence"),
        "city" to setOf("city", "town", "which city"),
        "postcode" to setOf("postcode", "postal code", "zip code", "zip"),
        "email" to setOf("email", "email address"),
        "phone" to setOf("phone", "phone number", "mobile number", "telephone"),
        "occupation" to setOf("occupation", "job", "work", "profession"),
        "education" to setOf("education", "education level", "qualification")
    )

    private fun canonicalKey(raw: String): String {
        val key = raw.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
        if (key.isBlank()) return ""
        for ((canonical, variants) in aliases) {
            if (key == canonical || variants.any { variant ->
                key == variant.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_')
            }) return canonical
        }
        return key
    }

    @Synchronized
    fun read(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(DATA, null)
        if (raw.isNullOrBlank()) return JSONObject()
        val original = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        val profile = JSONObject()
        val keys = original.keys()
        while (keys.hasNext()) {
            val oldKey = keys.next()
            val value = original.optString(oldKey).trim()
            val key = canonicalKey(oldKey)
            if (key.isNotBlank() && value.isNotBlank()) profile.put(key, value)
        }
        profile.remove("persona")
        if (profile.toString() != original.toString()) {
            prefs.edit().putString(DATA, profile.toString()).commit()
        }
        return profile
    }

    @Synchronized
    fun write(context: Context, profile: JSONObject): Boolean {
        val clean = JSONObject()
        val keys = profile.keys()
        while (keys.hasNext()) {
            val oldKey = keys.next()
            val key = canonicalKey(oldKey)
            val value = profile.optString(oldKey).trim()
            if (key.isNotBlank() && value.isNotBlank()) clean.put(key, value)
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(DATA, clean.toString()).commit()
    }

    @Synchronized
    fun put(context: Context, key: String, value: String): Boolean {
        val canonical = canonicalKey(key)
        val cleanedValue = value.trim()
        if (canonical.isBlank() || cleanedValue.isBlank()) return false
        val profile = read(context)
        // Replace the existing canonical fact instead of creating a synonym duplicate.
        profile.put(canonical, cleanedValue)
        return write(context, profile)
    }

    fun keyForQuestion(question: String): String {
        val q = question.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
        for ((canonical, variants) in aliases) {
            if (variants.any { variant ->
                val v = variant.lowercase(Locale.ROOT)
                q == v || q.contains(v)
            }) return canonical
        }
        return ""
    }

    @Synchronized
    fun clear(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(DATA).commit()
    }

    fun factCount(context: Context): Int = read(context).length()

    fun asPromptText(context: Context): String {
        val profile = read(context)
        val lines = mutableListOf<String>()
        val keys = profile.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            lines += "$key = ${profile.optString(key)}"
        }
        return lines.sorted().joinToString("\n")
    }
}
