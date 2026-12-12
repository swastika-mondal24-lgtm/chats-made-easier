package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import java.time.LocalDateTime

/** An answer, with the messages it cited (only ones that were really in the prompt). */
class Answer(val text: String, val sources: List<Pair<Int, AnalysisMessage>>, val read: Int) {
    override fun toString(): String = "Answer(<${text.length} chars>, ${sources.size} sources, read $read)"
}

/** One decision on the timeline, tied to the message where it was made. */
class Decision(val sequence: Long, val dateTime: LocalDateTime, val text: String) {
    override fun toString(): String = "Decision($sequence, $dateTime, <${text.length} chars>)"
}

/**
 * The timeline, oldest first. [read] of [total] slices were read: a long
 * period is cut to the newest slices (see [Assistant.MAX_CHUNKS]) and the
 * screen says from when it covers.
 */
class Timeline(val decisions: List<Decision>, val read: Int, val total: Int, val coveredFrom: LocalDateTime?)

/** One timetable row. [suggested]: the model proposed it; the chat did not say it. */
data class Slot(val day: String, val time: String, val what: String, val who: String, val suggested: Boolean)

/** A timetable; [raw] is kept for when no row could be read, so the person still sees the text. */
class Timetable(val slots: List<Slot>, val raw: String)

/**
 * Turns the model's line-based text into results, keeping what is checkable and
 * dropping the rest. Small models drift from the format ("1)" for "1.", a
 * bullet before "[3]"), so each reader accepts the common variants.
 */
object Read {
    private val CITATION = Regex("\\[(\\d{1,4})]")
    private val DECISION = Regex("^\\s*(?:[-*\\u2022]\\s*)?\\[?(\\d{1,4})]?\\s*[|:.)\\-]\\s*(.+)$")
    private val NUMBERED = Regex("^\\s*(?:\\d{1,2}[.)]|[-*\\u2022])\\s+(.+)$")
    private const val SUGGESTED = "(suggested)"

    /** Cited messages, in order of first citation; numbers outside the prompt are ignored. */
    fun citations(text: String, context: ChatContext): List<Pair<Int, AnalysisMessage>> =
        CITATION.findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }
            .distinct()
            .mapNotNull { n -> context.messageOf(n)?.let { n to it } }
            .toList()

    /** Removes citations that point nowhere, so the screen never shows a dead "[57]". */
    fun withoutBadCitations(text: String, context: ChatContext): String = CITATION.replace(text) { m ->
        val n = m.groupValues[1].toIntOrNull()
        if (n != null && context.messageOf(n) != null) m.value else ""
    }

    fun decisions(output: String, chunk: ChatContext): List<Decision> = output.lineSequence().mapNotNull { line ->
        val m = DECISION.find(line) ?: return@mapNotNull null
        val message = chunk.messageOf(m.groupValues[1].toInt()) ?: return@mapNotNull null
        val text = m.groupValues[2].trim().trim('|').trim()
        if (text.length < 4 || text.equals("NONE", ignoreCase = true)) return@mapNotNull null
        Decision(message.sequence, message.dateTime, text)
    }.toList()

    /** The numbered replies; if the model ignored the numbering, its whole text is one reply. */
    fun replies(output: String): List<String> {
        val numbered = output.lineSequence().mapNotNull { NUMBERED.find(it)?.groupValues?.get(1) }
            .map { it.trim().removeSurrounding("\"").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_REPLIES)
            .toList()
        if (numbered.isNotEmpty()) return numbered
        return listOfNotNull(output.trim().takeIf { it.isNotEmpty() })
    }

    fun timetable(output: String): Timetable {
        val slots = output.lineSequence().mapNotNull { line ->
            val cells = line.trim().trim('|').split('|').map { it.trim() }
            if (cells.size < 3) return@mapNotNull null
            val padded = cells.take(4) + List((4 - cells.size).coerceAtLeast(0)) { "-" }
            // The header row the prompt showed as a format example.
            if (padded[0].lowercase().startsWith("day") && padded[2].lowercase() == "what") return@mapNotNull null
            if (padded.all { it.trim('-', ' ', ':').isEmpty() }) return@mapNotNull null // a markdown rule |---|
            val suggested = padded.any { it.contains(SUGGESTED, ignoreCase = true) }
            val clean = padded.map { it.replace(SUGGESTED, "", ignoreCase = true).trim().ifEmpty { "-" } }
            Slot(clean[0], clean[1], clean[2], clean[3], suggested)
        }.take(MAX_SLOTS).toList()
        return Timetable(slots, output.trim())
    }

    /** Same decision said twice (two slices, or reworded): keep the first. */
    fun dedupe(decisions: List<Decision>): List<Decision> {
        val seen = HashSet<String>()
        return decisions.filter { seen.add(key(it.text)) }
    }

    private fun key(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() || it == '_' }.take(KEY_LENGTH)

    private const val MAX_REPLIES = 3
    private const val MAX_SLOTS = 20
    private const val KEY_LENGTH = 60
}
