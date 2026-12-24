package com.autopilotai.mobile

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Persistent fictional test-character profile.
 * Starter and generated facts are synthetic and remain local to this app.
 */
object SurveyMemory {
    private const val PREFS = "survey_test_memory"
    private const val DATA = "profile"

    private val aliases = mapOf(
        "age" to setOf("age", "your age", "what is your age", "how old are you", "years old", "age group"),
        "name" to setOf("name", "full name", "first name", "surname"),
        "nationality" to setOf("nationality", "national identity"),
        "country" to setOf("country", "country of residence", "where do you live", "which country"),
        "city" to setOf("city", "town", "which city", "which town"),
        "address" to setOf("address", "street address", "home address"),
        "personal_income" to setOf("personal income", "your income", "annual salary", "personal salary", "what is your income"),
        "gender" to setOf("gender", "sex"),
        "ethnicity" to setOf("ethnicity", "ethnic group", "ethnic background"),
        "household_income" to setOf("household income", "annual household income", "income band", "total household income"),
        "education" to setOf("education", "education level", "highest qualification", "qualification", "educational attainment"),
        "employment_status" to setOf("employment status", "employment", "are you employed", "work status"),
        "industry" to setOf("industry", "sector", "industry you work in"),
        "occupation" to setOf("occupation", "job", "profession", "job title", "what do you do for work"),
        "company_size" to setOf("company size", "number of employees", "employees at your company", "organisation size"),
        "company_revenue" to setOf("company revenue", "business revenue", "annual company revenue", "company turnover"),
        "department" to setOf("department", "which department", "team"),
        "purchasing_decisions" to setOf("purchasing decisions", "purchase decisions", "buying decisions", "purchasing authority"),
        "parental_status" to setOf("parental status", "are you a parent", "do you have children", "children living with you"),
        "children" to setOf("children", "number of children", "how many children"),
        "relationship_status" to setOf("relationship status", "marital status", "are you single", "married or single"),
        "household" to setOf("household", "living arrangement", "who do you live with", "who lives in your home"),
        "social_grade" to setOf("social grade", "social class", "socio economic group"),
        "postcode" to setOf("postcode", "postal code", "zip code", "zip", "what is your postcode"),
        "date_of_birth" to setOf("date of birth", "dob", "birthday", "birth date"),
        "interests" to setOf("interests", "hobbies", "what do you enjoy"),
        "favourite_subject" to setOf("favourite subject", "favorite subject", "best subject")
    )

    private fun canonicalKey(raw: String): String {
        val key = raw.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_").trim('_')
        if (key.isBlank()) return ""
        for ((canonical, variants) in aliases) {
            if (key == canonical || variants.any { variant ->
                key == variant.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_')
            }) return canonical
        }
        return key
    }

    private fun starterProfile(): JSONObject = JSONObject().apply {
        put("age", "19")
        put("name", "Alex Taylor (fictional character)")
        put("nationality", "British")
        put("country", "United Kingdom")
        put("city", "Northbridge (fictional town)")
        put("date_of_birth", "14 August 2007 (fictional)")
        put("interests", "Gaming, football, technology and music")
        put("favourite_subject", "Science")
        put("personal_income", "No regular employment income; full-time student")
        put("gender", "Male")
        put("ethnicity", "White")
        put("household_income", "£50,000 to £54,999")
        put("education", "A-levels or equivalent")
        put("employment_status", "Student")
        put("industry", "I don't work")
        put("occupation", "None of the above")
        put("company_size", "I don't work / I don't know")
        put("company_revenue", "£100,000 - £249,999")
        put("department", "Administration / General Staff")
        put("purchasing_decisions", "Training")
        put("parental_status", "No children living with me")
        put("children", "No children")
        put("relationship_status", "Single, never married")
        put("household", "Living with parents")
        put("social_grade", "Intermediate managerial, administrative and professional")
        put("postcode", "ZZ99 9ZZ (fictional test placeholder; not a valid personal address)")
    }

    @Synchronized
    fun read(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(DATA, null)
        val original = if (raw.isNullOrBlank()) JSONObject() else
            runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        val profile = JSONObject()
        val keys = original.keys()
        while (keys.hasNext()) {
            val oldKey = keys.next()
            val value = original.optString(oldKey).trim()
            val key = canonicalKey(oldKey)
            if (key.isNotBlank() && value.isNotBlank()) profile.put(key, value)
        }
        val defaults = starterProfile()
        val defaultKeys = defaults.keys()
        while (defaultKeys.hasNext()) {
            val key = defaultKeys.next()
            if (!profile.has(key) || profile.optString(key).isBlank()) {
                profile.put(key, defaults.optString(key))
            }
        }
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
        profile.put(canonical, cleanedValue)
        return write(context, profile)
    }

    /** Save generated fictional facts only when the character has no value yet. */
    @Synchronized
    fun putIfAbsent(context: Context, key: String, value: String): Boolean {
        val canonical = canonicalKey(key)
        val cleanedValue = value.trim()
        if (canonical.isBlank() || cleanedValue.isBlank() || cleanedValue.length > 180) return false
        val profile = read(context)
        if (profile.has(canonical) && profile.optString(canonical).isNotBlank()) return false
        profile.put(canonical, cleanedValue)
        return write(context, profile)
    }

    fun keyForQuestion(question: String): String {
        val q = question.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()
        return aliases.entries
            .flatMap { (canonical, variants) -> variants.map { variant -> canonical to variant.lowercase(Locale.ROOT) } }
            .filter { (_, variant) ->
                q == variant || q.startsWith("$variant ") || q.endsWith(" $variant") || q.contains(" $variant ")
            }
            .maxByOrNull { (_, variant) -> variant.length }?.first.orEmpty()
    }

    @Synchronized
    fun clear(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(DATA).commit()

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
