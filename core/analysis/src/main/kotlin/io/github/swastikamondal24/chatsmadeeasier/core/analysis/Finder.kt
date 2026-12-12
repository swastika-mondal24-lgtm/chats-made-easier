package io.github.swastikamondal24.chatsmadeeasier.core.analysis

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.LocalDateTime

/** What kind of message a search or a "found" count is about. */
enum class FindFilter { ALL, LINKS, MEDIA, QUESTIONS, MONEY, DATES, MENTIONS }

/** The period analysed, counted back from the chat's last message (an export is a snapshot, not live). */
enum class Period(val days: Long?) {
    ALL(null),
    MONTH(30),
    WEEK(7),
    DAY(1);

    /** The first moment included, or null for the whole chat. */
    fun since(last: LocalDateTime?): LocalDateTime? = days?.let { d -> last?.minusDays(d) }
}

/**
 * A search. [text] holds words and "quoted phrases"; every one must appear
 * (case ignored, part of a word is enough). [me] is the member the person said
 * they are; needed for [FindFilter.MENTIONS].
 */
data class FindQuery(
    val text: String = "",
    val filter: FindFilter = FindFilter.ALL,
    val sender: Alias? = null,
    val period: Period = Period.ALL,
    val me: Alias? = null
)

/** Matches newest first, at most [ChatFinder.MAX_RESULTS]; [total] counts them all. */
class FindResult(val matches: List<AnalysisMessage>, val total: Int)

/** How many messages of each kind the period holds; [mentions] is null until the person says who they are. */
data class Found(val links: Int, val media: Int, val questions: Int, val money: Int, val dates: Int, val mentions: Int?)

/**
 * Search and the "found in this chat" counts, over masked messages in memory.
 *
 * Search is display, not analysis: it may run on a saved chat that is marked
 * "Check again" (the person can scroll that chat anyway). Statistics may not.
 * That is why this takes a plain list and not an [AnalysisInput].
 */
object ChatFinder {
    const val MAX_RESULTS = 200

    /**
     * @param names saved or session names, so that typing "Ravi" also finds
     *   messages that mention Ravi's tag (the masked text says PERSON_2, not Ravi).
     */
    fun find(messages: List<AnalysisMessage>, query: FindQuery, names: Map<Alias, String> = emptyMap()): FindResult {
        val terms = terms(query.text).map { term ->
            Term(term, names.filterValues { it.contains(term, ignoreCase = true) }.keys.map { it.value }.toSet())
        }
        val since = query.period.since(messages.lastOrNull()?.dateTime)
        val hits = ArrayList<AnalysisMessage>()
        var total = 0
        for (i in messages.indices.reversed()) {
            val m = messages[i]
            if (since != null && m.dateTime < since) break // chat order: everything earlier is older
            if (query.sender != null && m.senderAlias != query.sender) continue
            if (!matches(m, query.filter, query.me)) continue
            if (terms.isNotEmpty() && !terms.all { it.matches(m.maskedText) }) continue
            total++
            if (hits.size < MAX_RESULTS) hits += m
        }
        return FindResult(hits, total)
    }

    fun found(messages: List<AnalysisMessage>, period: Period, me: Alias?): Found {
        val since = period.since(messages.lastOrNull()?.dateTime)
        val inPeriod = if (since == null) messages else messages.filter { it.dateTime >= since }
        fun count(f: FindFilter) = inPeriod.count { matches(it, f, me) }
        return Found(
            links = count(FindFilter.LINKS),
            media = count(FindFilter.MEDIA),
            questions = count(FindFilter.QUESTIONS),
            money = count(FindFilter.MONEY),
            dates = count(FindFilter.DATES),
            mentions = me?.let { count(FindFilter.MENTIONS) }
        )
    }

    fun matches(m: AnalysisMessage, filter: FindFilter, me: Alias?): Boolean {
        val text = m.maskedText
        return when (filter) {
            FindFilter.ALL -> true

            FindFilter.MEDIA -> m.kind == MessageKind.MEDIA_OMITTED

            FindFilter.LINKS -> Signals.hasLink(text)

            FindFilter.QUESTIONS -> m.kind == MessageKind.TEXT && Signals.isQuestion(text)

            FindFilter.MONEY -> m.kind == MessageKind.TEXT && Signals.hasMoney(text)

            FindFilter.DATES -> m.kind == MessageKind.TEXT && Signals.hasDate(text)

            // Someone else naming me; my own messages naming myself are not mentions.
            FindFilter.MENTIONS -> me != null && m.senderAlias != me && Signals.mentions(text, me.value)
        }
    }

    /** Splits `exam "lab report" friday` into exam, lab report, friday. */
    internal fun terms(text: String): List<String> {
        val out = ArrayList<String>()
        val quoted = Regex("\"([^\"]*)\"")
        val rest = quoted.replace(text) { m ->
            m.groupValues[1].trim().takeIf { it.isNotEmpty() }?.let(out::add)
            " "
        }
        rest.split(' ', '\t', '\n').filter { it.isNotBlank() }.forEach { out += it.replace("\"", "") }
        return out.filter { it.isNotEmpty() }.distinct()
    }

    private class Term(val text: String, val tags: Set<String>) {
        fun matches(masked: String): Boolean =
            masked.contains(text, ignoreCase = true) || (tags.isNotEmpty() && Text.tags(masked).any { it in tags })
    }
}
