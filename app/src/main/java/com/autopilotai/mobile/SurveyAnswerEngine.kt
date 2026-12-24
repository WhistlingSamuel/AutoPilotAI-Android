package com.autopilotai.mobile

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Immediate deterministic answer layer. It runs as soon as OCR finishes,
 * so useful fictional-character suggestions do not depend on model output.
 */
object SurveyAnswerEngine {
    private data class Item(val question: String, val answer: String, val source: String)

    fun build(context: Context, screenLines: List<String>): String {
        val profile = SurveyMemory.read(context)
        val items = mutableListOf<Item>()
        val seen = linkedSetOf<String>()

        val cleanedLines = screenLines.map(::cleanLine)
        for (index in cleanedLines.indices) {
            val raw = cleanedLines[index]
            val next = cleanedLines.getOrNull(index + 1)
            val line = if (next != null && raw.length < 90 && !raw.contains("?") &&
                startsLikeQuestion(raw) && next.length < 140) "$raw $next" else raw
            if (line.length !in 3..260 || isNoise(line)) continue
            val key = SurveyMemory.keyForQuestion(line)
            if (!line.contains("?") && key.isBlank() && !startsLikeQuestion(line)) continue
            val identity = if (key.isNotBlank()) "key:$key" else normalise(line)
            if (!seen.add(identity)) continue

            val fromProfile = key.isNotBlank() && profile.has(key)
            val answer = if (fromProfile) profile.optString(key) else makeFictionalAnswer(line, profile)
            items += Item(line, answer, if (fromProfile) "PROFILE" else "SIMULATED")
            if (items.size >= 18) break
        }

        if (items.isEmpty()) {
            return "I READ THE SCREEN, BUT COULDN'T IDENTIFY A CLEAR QUESTION YET.\n\nOpen the page containing the actual questions. The answer engine is ready and will show suggestions when it detects question labels."
        }

        val out = StringBuilder("SUGGESTED ANSWERS • FICTIONAL TEST CHARACTER\n")
        items.forEachIndexed { index, item ->
            out.append("\n").append(index + 1).append(". ").append(item.question)
            out.append("\n   ANSWER: ").append(item.answer)
            out.append("\n   SOURCE: ").append(item.source).append("\n")
        }
        out.append("\n").append(items.size).append(" answer suggestion(s) generated immediately.")
        out.append("\nCharacter memory: ").append(SurveyMemory.factCount(context)).append(" saved details.")
        return out.toString().trim()
    }

    private fun cleanLine(value: String): String =
        value.replace(Regex("^\\s*[•*\\-]\\s*"), "")
            .replace(Regex("^\\s*\\d+[.)]\\s*"), "")
            .replace(Regex("\\s+"), " ")
            .trim().trim('|', '•', '-', ':').trim()

    private fun normalise(value: String) =
        value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun startsLikeQuestion(value: String): Boolean {
        val q = normalise(value)
        return listOf(
            "what is", "what are", "what was", "which", "where", "when", "why",
            "how old", "how many", "how much", "how often", "how frequently",
            "do you", "did you", "are you", "were you", "have you", "has your",
            "would you", "could you", "can you", "please tell us", "tell us about",
            "select your", "choose your", "indicate your"
        ).any { q.startsWith(it) }
    }

    private fun isNoise(value: String): Boolean {
        val q = normalise(value)
        if (q.length < 3) return true
        if (q in setOf("next", "continue", "back", "submit", "save", "cancel", "settings", "home")) return true
        if (q.startsWith("privacy policy") || q.startsWith("terms and conditions")) return true
        return false
    }

    private fun makeFictionalAnswer(question: String, profile: JSONObject): String {
        val q = normalise(question)
        fun p(key: String, fallback: String) = profile.optString(key, fallback).ifBlank { fallback }

        return when {
            "postcode" in q || "postal code" in q || "zip code" in q -> p("postcode", "ZZ99 9ZZ (fictional test placeholder)")
            "date of birth" in q || "birthday" in q || "birth date" in q || "dob" in q -> p("date_of_birth", "14 August 2007 (fictional)")
            "how old" in q || Regex("\\bage\\b").containsMatchIn(q) -> p("age", "19")
            "full name" in q || "first name" in q || "surname" in q || q == "what is your name" -> p("name", "Alex Taylor (fictional character)")
            "nationality" in q -> p("nationality", "British")
            "country" in q || "where do you live" in q -> p("country", "United Kingdom")
            "city" in q || "town" in q || "where are you based" in q -> p("city", "Northbridge (fictional town)")
            "address" in q -> "1 Example Road, Northbridge (fictional address; not a real residence)"
            "household income" in q || "family income" in q -> p("household_income", "£50,000 to £54,999")
            "personal income" in q || "annual salary" in q || "your salary" in q -> p("personal_income", "No regular employment income; full-time student")
            "employment" in q || "work status" in q || "employed" in q -> p("employment_status", "Student")
            "job title" in q || "occupation" in q || "profession" in q -> p("occupation", "Student")
            "industry" in q || "sector" in q -> p("industry", "I don't work")
            "company size" in q || "number of employees" in q -> p("company_size", "I don't work / I don't know")
            "company revenue" in q || "company turnover" in q -> p("company_revenue", "£100,000 - £249,999")
            "department" in q -> p("department", "Administration / General Staff")
            "children" in q || "parent" in q -> p("children", "No children")
            "relationship" in q || "marital" in q || "married" in q || "single" in q -> p("relationship_status", "Single, never married")
            "education" in q || "qualification" in q -> p("education", "A-levels or equivalent")
            "gender" in q || Regex("\\bsex\\b").containsMatchIn(q) -> p("gender", "Male")
            "ethnicity" in q || "ethnic group" in q -> p("ethnicity", "White")
            "hobbies" in q || "interests" in q || "free time" in q -> p("interests", "Gaming, football, technology and music")
            "favourite subject" in q || "favorite subject" in q -> p("favourite_subject", "Science")
            "how often" in q || "how frequently" in q -> "A few times a week"
            "how satisfied" in q || "satisfaction" in q -> "Satisfied"
            "would you recommend" in q -> "Yes, probably"
            "do you have" in q || "are you a" in q || "have you ever" in q -> "No (fictional character response)"
            "why " in q || "reason" in q -> "Convenience, reliability and good value for money"
            "tell us about" in q || "describe" in q || "please explain" in q -> "I am a student interested in technology, gaming, football and learning practical new skills."
            else -> "For this fictional character: I would choose a practical, reliable option that offers good value."
        }
    }
}
