package io.github.swastikamondal24.chatsmadeeasier.core.analysis

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** A word or emoji and how often it appears. */
data class Counted(val item: String, val count: Int)

/** Messages on one day. */
data class DayCount(val date: LocalDate, val messages: Int)

/** One member's numbers. Identified by alias only; the screen may show their saved name. */
data class MemberStats(
    val alias: Alias,
    val messages: Int,
    val textMessages: Int,
    /** Share of all members' messages, 0.0 to 1.0. */
    val share: Double,
    val words: Int,
    val media: Int,
    val deleted: Int,
    /** First message after a gap of [ChatStats.CONVERSATION_GAP] or more (or the very first). */
    val conversationsStarted: Int,
    /** Median time to answer someone else, within a conversation; null if they never did. */
    val medianReply: Duration?
) {
    /** Average words per text message. */
    val averageWords: Double get() = if (textMessages == 0) 0.0 else words.toDouble() / textMessages
}

/**
 * Exact statistics of one chat (Phase 1, step 11, ADR 0017). Pure function of
 * an [AnalysisInput]: same input, same numbers. No model, no estimates.
 *
 * Counting rules (documented once, here):
 * - "Messages" are a person's contributions: text, media and deleted
 *   messages. Joins, leaves, group changes, security notices and calls are
 *   [systemEvents], not messages.
 * - Times are the export's own local times (WhatsApp writes the phone's local
 *   time), so "by hour" means the hour shown in the chat.
 * - Links are URL tags (URL_1...): masking replaced every link with a tag.
 * - Words skip tags (PERSON_1 is not a word), numbers, one-letter words and a
 *   list of common English and Hinglish filler words.
 */
data class ChatStats(
    val messages: Int,
    val textMessages: Int,
    val media: Int,
    val deleted: Int,
    val links: Int,
    val systemEvents: Int,
    val first: LocalDateTime?,
    val last: LocalDateTime?,
    val activeDays: Int,
    val members: List<MemberStats>,
    /** 24 entries, hour 0 to 23. */
    val byHour: List<Int>,
    /** 7 entries, Monday first. */
    val byWeekday: List<Int>,
    val busiestDay: DayCount?,
    val longestStreakDays: Int,
    val longestStreakStart: LocalDate?,
    val longestSilence: Duration?,
    val longestSilenceStart: LocalDateTime?,
    val topWords: List<Counted>,
    val topEmoji: List<Counted>
) {
    /** Calendar days from the first to the last message, both included. */
    val spanDays: Int get() = if (first == null || last == null) {
        0
    } else {
        ChronoUnit.DAYS.between(first.toLocalDate(), last.toLocalDate()).toInt() + 1
    }

    companion object {
        /** A gap this long ends a conversation; the next message starts a new one. */
        val CONVERSATION_GAP: Duration = Duration.ofHours(6)
        const val TOP_WORDS = 20
        const val TOP_EMOJI = 10

        fun of(input: AnalysisInput): ChatStats = Calculator().run(input.messages)
    }
}

/** One pass over the messages, then a few small sorts. */
private class Calculator {
    private class Member(val alias: Alias) {
        var messages = 0
        var text = 0
        var words = 0
        var media = 0
        var deleted = 0
        var starts = 0
        val replies = ArrayList<Long>()
    }

    fun run(all: List<AnalysisMessage>): ChatStats {
        val members = LinkedHashMap<Alias, Member>()
        val byHour = IntArray(24)
        val byWeekday = IntArray(7)
        val byDay = HashMap<LocalDate, Int>()
        val words = HashMap<String, Int>()
        val emoji = HashMap<String, Int>()
        var messages = 0
        var text = 0
        var media = 0
        var deleted = 0
        var links = 0
        var system = 0
        var first: LocalDateTime? = null
        var last: LocalDateTime? = null
        var previous: AnalysisMessage? = null
        var silence: Duration? = null
        var silenceStart: LocalDateTime? = null

        for (m in all) {
            val sender = m.senderAlias
            if (!m.kind.countsAsContribution || sender == null) {
                system++
                continue
            }
            messages++
            val member = members.getOrPut(sender) { Member(sender) }
            member.messages++
            if (first == null) first = m.dateTime
            last = m.dateTime
            byHour[m.dateTime.hour]++
            byWeekday[m.dateTime.dayOfWeek.value - 1]++
            byDay.merge(m.dateTime.toLocalDate(), 1, Int::plus)

            when (m.kind) {
                MessageKind.MEDIA_OMITTED -> {
                    media++
                    member.media++
                }

                MessageKind.DELETED -> {
                    deleted++
                    member.deleted++
                }

                else -> if (m.kind.hasAnalysableText) {
                    text++
                    member.text++
                    val stripped = Text.withoutTags(m.maskedText) { category -> if (category == "URL") links++ }
                    member.words += Text.wordCount(m.maskedText)
                    Text.words(stripped) { words.merge(it, 1, Int::plus) }
                    Text.emoji(stripped) { emoji.merge(it, 1, Int::plus) }
                }
            }

            // Conversations: a long gap (or the start) means this message opens one;
            // otherwise a change of sender is a reply, timed from the previous message.
            val before = previous
            if (before == null) {
                member.starts++
            } else {
                val gap = Duration.between(before.dateTime, m.dateTime)
                if (silence == null || gap > silence) {
                    silence = gap
                    silenceStart = before.dateTime
                }
                if (gap >= ChatStats.CONVERSATION_GAP) {
                    member.starts++
                } else if (before.senderAlias != sender && !gap.isNegative) {
                    member.replies += gap.seconds
                }
            }
            previous = m
        }

        val streak = longestStreak(byDay.keys)
        val busiest = byDay.entries.maxWithOrNull(
            compareBy<Map.Entry<LocalDate, Int>> {
                it.value
            }.thenByDescending { it.key }
        )
        return ChatStats(
            messages = messages,
            textMessages = text,
            media = media,
            deleted = deleted,
            links = links,
            systemEvents = system,
            first = first,
            last = last,
            activeDays = byDay.size,
            members = members.values
                .map { m ->
                    MemberStats(
                        m.alias,
                        m.messages,
                        m.text,
                        if (messages == 0) 0.0 else m.messages.toDouble() / messages,
                        m.words,
                        m.media,
                        m.deleted,
                        m.starts,
                        median(m.replies)?.let(Duration::ofSeconds)
                    )
                }
                .sortedWith(compareByDescending<MemberStats> { it.messages }.thenBy { it.alias.value }),
            byHour = byHour.toList(),
            byWeekday = byWeekday.toList(),
            busiestDay = busiest?.let { DayCount(it.key, it.value) },
            longestStreakDays = streak?.second ?: 0,
            longestStreakStart = streak?.first,
            // A "silence" needs at least two messages.
            longestSilence = silence?.takeIf { !it.isNegative && !it.isZero },
            longestSilenceStart = silenceStart.takeIf { silence?.let { s -> !s.isNegative && !s.isZero } == true },
            topWords = top(words, ChatStats.TOP_WORDS),
            topEmoji = top(emoji, ChatStats.TOP_EMOJI)
        )
    }

    private fun longestStreak(days: Set<LocalDate>): Pair<LocalDate, Int>? {
        if (days.isEmpty()) return null
        val sorted = days.sorted()
        var bestStart = sorted[0]
        var best = 1
        var runStart = sorted[0]
        var run = 1
        for (i in 1 until sorted.size) {
            if (sorted[i] == sorted[i - 1].plusDays(1)) {
                run++
            } else {
                runStart = sorted[i]
                run = 1
            }
            if (run > best) {
                best = run
                bestStart = runStart
            }
        }
        return bestStart to best
    }

    private fun median(values: List<Long>): Long? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    // Ties broken alphabetically, so the order never depends on hash-map iteration.
    private fun top(counts: Map<String, Int>, n: Int): List<Counted> = counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(n)
        .map { Counted(it.key, it.value) }
}
