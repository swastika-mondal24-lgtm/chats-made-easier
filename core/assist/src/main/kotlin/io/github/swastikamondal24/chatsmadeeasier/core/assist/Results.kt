package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import java.time.LocalDateTime

/**
 * An answer, with the messages it cited (only ones that were really in the
 * prompt). [people]: for a question about people, the counted ranking and
 * evidence behind it (shown even when there is no model, then with [text] blank).
 */
class Answer(
    val text: String,
    val sources: List<Pair<Int, AnalysisMessage>>,
    val read: Int,
    val people: PeopleRanking? = null
) {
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

/**
 * One timetable row. [suggested]: the model proposed it; the chat did not say
 * it. Step 13d: [date] and [start] are real calendar values worked out in code
 * ([Dates]) when the row's day can be read; [source] is the message it came
 * from (tap to open it); [past] is before today; [clash] shares its day and
 * hour with another row.
 */
data class Slot(
    val day: String,
    val time: String,
    val what: String,
    val who: String,
    val suggested: Boolean,
    val date: java.time.LocalDate? = null,
    val start: java.time.LocalTime? = null,
    val source: Long? = null,
    val past: Boolean = false,
    val clash: Boolean = false
)

/**
 * A timetable; [raw] is kept for when no row could be read, so the person
 * still sees the text. [fromChat]: rows were made in code from the chat's
 * dates (no model, or the model gave no usable row).
 */
class Timetable(val slots: List<Slot>, val raw: String, val fromChat: Boolean = false)

/**
 * Turns the model's line-based text into results, keeping what is checkable and
 * dropping the rest. Small models drift from the format ("1)" for "1.", a
 * bullet before "[3]"), so each reader accepts the common variants.
 */
object Read {
    private val CITATION = Regex("\\[(\\d{1,4})]")
    private val THINKING = Regex("(?s)<think>.*?(?:</think>|$)")
    private val HEADING = Regex("^\\s*#{1,6}\\s+")
    private val LEAD = Regex(
        "^\\s*(?:answer|replies|reply|jawab|javab|uttar|\\u0909\\u0924\\u094d\\u0924\\u0930)\\s*[:\\-]\\s*",
        RegexOption.IGNORE_CASE
    )
    private val MOOD = Regex(
        "^\\s*(?:[-*\\u2022]\\s*)?\\[?(\\d{1,4})]?\\s*[|:.)\\-]\\s*([A-Za-z]+)\\s*(?:[|:,(\\-]\\s*([1-3]))?"
    )
    private val NUMBER = Regex("\\d+")
    private val DECISION = Regex("^\\s*(?:[-*\\u2022]\\s*)?\\[?(\\d{1,4})]?\\s*[|:.)\\-]\\s*(.+)$")
    private val NUMBERED = Regex("^\\s*(?:\\d{1,2}[.)]|[-*\\u2022])\\s+(.+)$")
    private const val SUGGESTED = "(suggested)"

    /**
     * Tidies a free-text reply for the screen, without changing its meaning:
     * drops a thinking block some models write first, markdown the screen
     * would show as symbols (** and # headings), a leading "Answer:", and
     * lines repeated word for word (a model going round in circles).
     */
    fun clean(text: String): String {
        val lines = ArrayList<String>()
        val seen = HashSet<String>()
        for (raw in THINKING.replace(text, "").lines()) {
            var line = HEADING.replace(raw.replace("**", "").replace("__", ""), "").trimEnd()
            if (lines.isEmpty()) line = LEAD.replace(line, "")
            val key = line.trim().lowercase()
            when {
                key.isEmpty() -> if (lines.isNotEmpty() && lines.last().isNotEmpty()) lines += ""
                seen.add(key) -> lines += line
            }
        }
        return lines.joinToString("\n").trim()
    }

    /**
     * True when a reply that is still streaming has started repeating itself:
     * its last [LOOP_TAIL] characters already appear [LOOP_COUNT] times. The
     * app then stops the model at once instead of waiting for the length cap.
     * List outputs do not trip it: their lines carry different numbers.
     */
    fun looping(text: CharSequence): Boolean {
        if (text.length < LOOP_MIN) return false
        val tail = text.subSequence(text.length - LOOP_TAIL, text.length).toString()
        if (tail.isBlank()) return false
        var count = 0
        var at = text.indexOf(tail)
        while (at >= 0) {
            if (++count >= LOOP_COUNT) return true
            at = text.indexOf(tail, at + 1)
        }
        return false
    }

    /**
     * The model's "[n] | feeling | strength" lines for [batch]. Numbers outside
     * the batch and feelings not on the list are dropped; a missing strength
     * counts as 2 (clear); the first label for a message wins.
     */
    fun mood(output: String, batch: ChatContext): List<Labelled> {
        val out = LinkedHashMap<Long, Labelled>()
        for (line in output.lineSequence()) {
            val m = MOOD.find(line) ?: continue
            val message = batch.messageOf(m.groupValues[1].toInt()) ?: continue
            val feeling = Feeling.of(m.groupValues[2]) ?: continue
            val strength = m.groupValues[3].toIntOrNull() ?: 2
            if (message.sequence !in out) out[message.sequence] = Labelled(message, feeling, strength, byModel = true)
        }
        return out.values.toList()
    }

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

    /**
     * Step 13e: subtasks, each with the member the model chose when the
     * person gave a rule. A name outside [allowed] is dropped (the subtask
     * stays, for code to share out); repeats and over-long lines are dropped.
     */
    fun subtasks(output: String, allowed: Set<Alias>): List<Pair<String, Alias?>> {
        val out = LinkedHashMap<String, Alias?>()
        for (raw in output.lineSequence()) {
            val line = NUMBERED.find(raw)?.groupValues?.get(1) ?: continue
            val cells = line.split('|').map { it.trim() }
            val task = cells[0].trim().trimEnd('.').take(MAX_SUBTASK_CHARS)
            if (task.length < MIN_SUBTASK_CHARS || task.equals("subtask", ignoreCase = true)) continue
            val who = cells.getOrNull(1)?.let { cell -> allowed.firstOrNull { it.value.equals(cell.trim(), true) } }
            if (task !in out) out[task] = who
            if (out.size >= MAX_SUBTASKS) break
        }
        return out.toList()
    }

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

    /**
     * The model's rows: "day | time | what | who | [n]". The last cell, the
     * message the row came from, is optional; a number outside [context] is
     * dropped. A citation anywhere in the row counts too.
     */
    fun timetable(output: String, context: ChatContext? = null): Timetable {
        val slots = output.lineSequence().mapNotNull { line ->
            val source = CITATION.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { context?.messageOf(it) }
            val cells = CITATION.replace(line, "").trim().trim('|').split('|').map { it.trim() }
                .let { if (it.size > 4 && it.last().isEmpty()) it.dropLast(1) else it }
            if (cells.size < 3) return@mapNotNull null
            val padded = cells.take(4) + List((4 - cells.size).coerceAtLeast(0)) { "-" }
            // The header row the prompt showed as a format example.
            if (padded[0].lowercase().startsWith("day") && padded[2].lowercase() == "what") return@mapNotNull null
            if (padded.all { it.trim('-', ' ', ':').isEmpty() }) return@mapNotNull null // a markdown rule |---|
            val suggested = padded.any { it.contains(SUGGESTED, ignoreCase = true) }
            val clean = padded.map { it.replace(SUGGESTED, "", ignoreCase = true).trim().ifEmpty { "-" } }
            Slot(clean[0], clean[1], clean[2], clean[3], suggested, source = source?.sequence)
        }.take(MAX_SLOTS).toList()
        return Timetable(slots, output.trim())
    }

    /**
     * Same decision said twice (two slices, or reworded): keep the first. Two
     * decisions are the same when they name the same people and numbers and
     * share most other words (Jaccard similarity: shared words / all words,
     * like Python's len(a & b) / len(a | b)). "Meet at 5" and "Meet at 6" stay
     * apart: a changed time is news.
     */
    fun dedupe(decisions: List<Decision>): List<Decision> {
        val kept = ArrayList<Pair<Decision, Gist>>()
        for (d in decisions) {
            val gist = Gist.of(d.text)
            if (kept.none { (_, other) -> other.sameAs(gist) }) kept += d to gist
        }
        return kept.map { it.first }
    }

    /** What makes two decisions the same: their tags and numbers exactly, their other words mostly. */
    private class Gist(val fixed: Set<String>, val words: Set<String>) {
        fun sameAs(other: Gist): Boolean {
            if (fixed != other.fixed) return false
            if (words.isEmpty() || other.words.isEmpty()) return words == other.words
            val shared = words.count { it in other.words }
            return shared.toDouble() / (words.size + other.words.size - shared) >= SAME_DECISION
        }

        companion object {
            fun of(text: String): Gist {
                val fixed = HashSet<String>()
                val words = HashSet<String>()
                for (w in Words.of(text)) {
                    if (Words.isTag(w)) {
                        fixed += w
                        continue
                    }
                    NUMBER.findAll(w).forEach { fixed += it.value } // "5pm" -> 5
                    val letters = w.lowercase().filter { it.isLetter() }
                    if (letters.length > 2) words += Words.stem(letters)
                }
                return Gist(fixed, words)
            }
        }
    }

    private const val MAX_REPLIES = 3
    private const val MAX_SUBTASKS = 10
    private const val MIN_SUBTASK_CHARS = 3
    private const val MAX_SUBTASK_CHARS = 120
    private const val MAX_SLOTS = 20
    private const val SAME_DECISION = 0.6
    private const val LOOP_MIN = 240
    private const val LOOP_TAIL = 60
    private const val LOOP_COUNT = 3
}
