package com.autopilotai.mobile

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Read-only answer suggestions for authorised test forms.
 * When visible choices are detected, an answer MUST be copied from that list.
 * It never invents a choice label.
 */
object SurveyAnswerEngine {
    private data class Item(
        val question: String,
        val answer: String,
        val source: String,
        val choices: List<String>
    )

    fun build(context: Context, screenLines: List<String>): String {
        val profile = SurveyMemory.read(context)
        val lines = screenLines.map(::cleanLine).filter { it.length in 2..260 && !isNoise(it) }
        val items = mutableListOf<Item>()
        val seen = linkedSetOf<String>()

        for (index in lines.indices) {
            val raw = lines[index]
            val next = lines.getOrNull(index + 1)
            val question = if (next != null && raw.length < 90 && !raw.contains("?") &&
                startsLikeQuestion(raw) && next.length < 140) "$raw $next" else raw

            if (question.length !in 3..300) continue
            val key = SurveyMemory.keyForQuestion(question)
            if (!question.contains("?") && key.isBlank() && !startsLikeQuestion(question)) continue

            val identity = if (key.isNotBlank()) "key:$key" else normalise(question)
            if (!seen.add(identity)) continue

            // Collect the short labels immediately following this question.
            // Stop at the next question or a long explanatory sentence.
            val choices = mutableListOf<String>()
            for (j in index + 1 until minOf(lines.size, index + 10)) {
                val candidate = lines[j]
                if (candidate.contains("?") || startsLikeQuestion(candidate) ||
                    SurveyMemory.keyForQuestion(candidate).isNotBlank()) break
                if (candidate.length > 65 || isNoise(candidate)) {
                    if (choices.isNotEmpty()) break
                    continue
                }
                if (looksLikeChoice(candidate) && choices.none { normalise(it) == normalise(candidate) }) {
                    choices += candidate
                }
            }

            val profileValue = if (key.isNotBlank() && profile.has(key)) profile.optString(key).trim() else ""
            val answer: String
            val source: String
            if (choices.isNotEmpty()) {
                val matched = chooseVisibleOption(question, profileValue, choices)
                answer = matched ?: "NO SUITABLE VISIBLE OPTION"
                source = if (matched != null) "MATCHED VISIBLE CHOICE" else "NEEDS REVIEW"
            } else if (profileValue.isNotBlank()) {
                answer = profileValue
                source = "PROFILE • TEXT FIELD"
            } else {
                answer = makeFictionalTextAnswer(question, profile)
                source = "SIMULATED • TEXT FIELD"
            }

            items += Item(question, answer, source, choices)
            if (items.size >= 18) break
        }

        if (items.isEmpty()) {
            return "NO CLEAR QUESTION DETECTED. Open the actual question page in your authorised test app and scan again."
        }

        val out = StringBuilder("SUGGESTED ANSWERS • FICTIONAL TEST CHARACTER\n")
        items.forEachIndexed { index, item ->
            out.append("\n").append(index + 1).append(". ").append(item.question)
            if (item.choices.isNotEmpty()) {
                out.append("\n   VISIBLE CHOICES: ").append(item.choices.joinToString(" | "))
                out.append("\n   CHOOSE EXACTLY: ").append(item.answer)
            } else {
                out.append("\n   TEXT-FIELD SUGGESTION: ").append(item.answer)
            }
            out.append("\n   SOURCE: ").append(item.source).append("\n")
        }
        out.append("\n").append(items.size).append(" suggestion(s).")
        out.append("\nChoice rule: answers for detected multiple-choice questions are restricted to the visible options.")
        return out.toString().trim()
    }

    private fun chooseVisibleOption(question: String, profileValue: String, choices: List<String>): String? {
        val q = normalise(question)
        val value = normalise(profileValue)

        // Exact/near-exact profile match always takes priority.
        choices.firstOrNull { normalise(it) == value }?.let { return it }
        choices.firstOrNull {
            val option = normalise(it)
            option.isNotBlank() && (option.contains(value) || value.contains(option))
        }?.let { return it }

        // Match common demographic/profile concepts to the wording actually shown.
        val terms = when {
            "gender" in q || "sex" in q -> when {
                "male" in value -> setOf("male", "man")
                "female" in value -> setOf("female", "woman")
                else -> setOf(value)
            }
            "ethnic" in q -> setOf("white", "white british", "white other").filter { it in value || value in it }.toSet()
            "employment" in q || "work status" in q || "working status" in q ->
                if ("student" in value) setOf("student", "in education", "not working", "unemployed") else setOf(value)
            "education" in q || "qualification" in q ->
                if ("a level" in value) setOf("a level", "a-level", "advanced level", "equivalent") else setOf(value)
            "relationship" in q || "marital" in q ->
                if ("single" in value) setOf("single", "never married", "not married") else setOf(value)
            "children" in q || "parent" in q ->
                if ("no children" in value || "no children" in normalise(profileValue)) setOf("no children", "none", "0", "no") else setOf(value)
            "household income" in q || "family income" in q ->
                setOf("50,000", "50000", "54,999", "54999").filter { it in normalise(profileValue) }.toSet()
            else -> setOf(value)
        }.filter { it.isNotBlank() }

        choices.firstOrNull { option ->
            val n = normalise(option)
            terms.any { term -> n == term || n.contains(term) || term.contains(n) }
        }?.let { return it }

        // For binary questions, only use a choice if the fictional profile gives a clear answer.
        val isNegativeProfile = listOf("no children", "single, never married", "i don't work", "student")
            .any { it in value }
        if (isNegativeProfile && (q.contains("do you have") || q.contains("are you") ||
                q.contains("have you ever") || q.contains("is your"))) {
            choices.firstOrNull { normalise(it) in setOf("no", "nope", "none", "not applicable") }?.let { return it }
        }

        // No guess: a visible-choice question must never receive an invented answer.
        return null
    }

    private fun looksLikeChoice(value: String): Boolean {
        val q = normalise(value)
        if (q.length !in 1..65) return false
        if (q in setOf("next", "continue", "back", "submit", "other questions", "prefer not to say")) return true
        return !q.startsWith("please ") && !q.startsWith("select ") &&
            !q.startsWith("we use ") && !q.startsWith("by continuing")
    }

    private fun cleanLine(value: String): String =
        value.replace(Regex("^\\s*[•*\\-]\\s*"), "")
            .replace(Regex("^\\s*\\d+[.)]\\s*"), "")
            .replace(Regex("\\s+"), " ")
            .trim().trim('|', '•', '-', ':').trim()

    private fun normalise(value: String) =
        value.lowercase(Locale.ROOT)
            .replace("£", "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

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
        if (q.length < 2) return true
        if (q in setOf("next", "continue", "back", "submit", "save", "cancel", "settings", "home")) return true
        if (q.startsWith("privacy policy") || q.startsWith("terms and conditions")) return true
        return false
    }

    private fun makeFictionalTextAnswer(question: String, profile: JSONObject): String {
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
            "address" in q -> "1 Example Road, Northbridge (fictional address)"
            "household income" in q || "family income" in q -> p("household_income", "£50,000 to £54,999")
            "personal income" in q || "annual salary" in q || "your salary" in q -> p("personal_income", "No regular employment income; full-time student")
            "employment" in q || "work status" in q || "employed" in q -> p("employment_status", "Student")
            "job title" in q || "occupation" in q || "profession" in q -> p("occupation", "None of the above")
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
            "why " in q || "reason" in q -> "Convenience, reliability and good value for money"
            "tell us about" in q || "describe" in q || "please explain" in q -> "I am a fictional test character interested in technology, gaming, football and learning practical skills."
            else -> "No reliable text-field suggestion for this question."
        }
    }
}
