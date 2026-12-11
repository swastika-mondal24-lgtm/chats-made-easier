package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.ClockFormat
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.model.ExportFormat
import java.time.LocalDateTime

/**
 * The header style that most of the file uses. Headers in any other style are
 * treated as ordinary text (someone pasting an old message into a chat).
 */
internal data class HeaderStyle(val format: ExportFormat, val separator: Char, val yearDigits: Int) {
    fun matches(header: HeaderCandidate): Boolean =
        header.format == format && header.separator == separator && header.yearDigits == yearDigits
}

/** What pass 1 learned. */
internal sealed interface Detection {
    data class Found(
        val style: HeaderStyle,
        val clock: ClockFormat,
        val dateOrder: DateOrderEvidence,
        val senders: SenderDirectory
    ) : Detection

    data class Failed(val reason: UnsupportedReason) : Detection
}

internal sealed interface DateOrderEvidence {
    data class Decided(val order: DateOrder) : DateOrderEvidence

    data class Undecided(val preview: DateOrderPreview) : DateOrderEvidence

    data object Conflicting : DateOrderEvidence
}

/**
 * Pass 1: reads every line once and decides the export's format, clock, and
 * date order for the whole file. Deciding per file (not per line) matters: in
 * a day-first file, "03/04" must mean 3 April on every line, even though that
 * line alone could be read either way.
 *
 * Date order comes from lines where one number is above 12 ("23/04" can only be
 * day-first). If at least [AGREEMENT] of that evidence points one way, that way
 * wins and the rest are treated as damaged lines. Below that, the file is
 * contradictory and we refuse it rather than guess.
 */
internal class FormatDetector {
    private class StyleStats {
        var headers = 0
        var withMeridiem = 0
        var dayFirstOnly = 0
        var monthFirstOnly = 0
        val dayFirstSpan = SpanTracker()
        val monthFirstSpan = SpanTracker()
    }

    private class SpanTracker {
        var first: LocalDateTime? = null
        var last: LocalDateTime? = null

        fun add(t: LocalDateTime?) {
            if (t == null) return
            if (first == null || t < first) first = t
            if (last == null || t > last) last = t
        }

        fun span(): DateSpan? = first?.let { f -> last?.let { l -> DateSpan(f, l) } }
    }

    private val stats = HashMap<HeaderStyle, StyleStats>()
    private val senders = SenderDirectory()
    private var nonBlankLines = 0
    private var yearFirstLines = 0

    fun accept(line: String) {
        if (line.isNotBlank()) nonBlankLines++
        val header = HeaderGrammar.match(line)
        if (header == null) {
            if (HeaderGrammar.looksYearFirst(line)) yearFirstLines++
            return
        }
        val style = HeaderStyle(header.format, header.separator, header.yearDigits)
        val s = stats.getOrPut(style) { StyleStats() }
        s.headers++
        if (header.meridiem != null) s.withMeridiem++
        if (header.first > 12 && header.second <= 12) s.dayFirstOnly++
        if (header.second > 12 && header.first <= 12) s.monthFirstOnly++
        s.dayFirstSpan.add(TimestampParser.toDateTime(header, DateOrder.DAY_FIRST))
        s.monthFirstSpan.add(TimestampParser.toDateTime(header, DateOrder.MONTH_FIRST))
        senders.learn(line.substring(header.restStart))
    }

    fun result(): Detection {
        if (nonBlankLines == 0) return Detection.Failed(UnsupportedReason.EMPTY_FILE)
        // maxByOrNull: like Python's max(items, key=...), returning null for an empty map.
        val best = stats.maxByOrNull { it.value.headers }
        if (best == null || yearFirstLines > best.value.headers) {
            val reason = if (yearFirstLines > 0) {
                UnsupportedReason.YEAR_FIRST_DATES
            } else {
                UnsupportedReason.NOT_A_WHATSAPP_EXPORT
            }
            return Detection.Failed(reason)
        }
        val s = best.value
        val clock = if (s.withMeridiem * 2 > s.headers) ClockFormat.H12 else ClockFormat.H24
        return Detection.Found(best.key, clock, dateOrder(s), senders)
    }

    private fun dateOrder(s: StyleStats): DateOrderEvidence {
        val evidence = s.dayFirstOnly + s.monthFirstOnly
        return when {
            evidence == 0 -> DateOrderEvidence.Undecided(
                DateOrderPreview(s.dayFirstSpan.span(), s.monthFirstSpan.span())
            )

            s.dayFirstOnly >= evidence * AGREEMENT -> DateOrderEvidence.Decided(DateOrder.DAY_FIRST)

            s.monthFirstOnly >= evidence * AGREEMENT -> DateOrderEvidence.Decided(DateOrder.MONTH_FIRST)

            else -> DateOrderEvidence.Conflicting
        }
    }

    private companion object {
        const val AGREEMENT = 0.95
    }
}
