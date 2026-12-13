package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * A date (and maybe a time) a message talks about, worked out from when it
 * was sent. [approximate]: a guess ("next week", or a time with no day).
 */
data class DateMention(val date: LocalDate, val time: LocalTime?, val approximate: Boolean)

/** A message that mentions a date: one possible timetable row. */
class Plan(val message: AnalysisMessage, val mention: DateMention) {
    val who: Alias? get() = message.senderAlias

    override fun toString(): String = "Plan(${message.sequence}, $mention)"
}

/**
 * Dates and times in chat messages, in code, so the timetable has real
 * calendar dates instead of whatever the model writes.
 *
 * "kal 5 baje" sent on Thu 19 Mar means Fri 20 Mar 17:00: relative words are
 * resolved from the day the message was SENT, not from today. Understood:
 * - today, tonight, tomorrow, day after tomorrow, next week; aaj, kal, parso.
 *   ("kal" also means yesterday; in plans it nearly always means tomorrow.)
 * - weekdays in English and Hindi (the next one after the message).
 * - 15 March, March 15, 15th mar, 15/3, 15/03/2026 (day first, as in India).
 * - 5 pm, 5:30, 17:00, 5 baje, saade 5, dhai baje.
 * A time without am or pm from 1 to 7 is taken as afternoon or evening
 * (group plans rarely mean 5 in the morning), unless the message says morning.
 *
 * Why not the model: small models get weekday arithmetic wrong often, and a
 * wrong date in a timetable is worse than none.
 */
object Dates {
    private val MONTHS = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9,
        "oct" to 10, "nov" to 11, "dec" to 12
    )

    /** Whole month names or their usual short forms only: "10 marks" is not 10 March. */
    private const val MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|" +
        "sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\.?(?![a-z])"
    private val DAY_MONTH = Regex("(?<![\\d/])(\\d{1,2})(?:st|nd|rd|th)?\\s*(?:of\\s+)?$MONTH(?:\\s+(\\d{4}))?")
    private val MONTH_DAY = Regex("(?<![a-z])$MONTH\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b(?:,?\\s*(\\d{4}))?")

    /** 15/3, 15/03/2026, 15-03-2026. A dash needs the year: "1-2 hours" is not a date. */
    private val NUMERIC = Regex(
        "(?<![\\d/:.])(\\d{1,2})(?:/(\\d{1,2})(?:/(\\d{2,4}))?|-(\\d{1,2})-(\\d{2,4}))(?![\\d/:])" +
            "(?!\\s*(?:hrs?|hours?|kg|km|cups?|people|log|baje|pm|am)\\b)"
    )

    private val WEEKDAYS: Map<String, DayOfWeek> = buildMap {
        fun add(day: DayOfWeek, words: String) = words.split(' ').forEach { put(it, day) }
        add(DayOfWeek.MONDAY, "monday somvar somwar \u0938\u094B\u092E\u0935\u093E\u0930")
        add(DayOfWeek.TUESDAY, "tuesday tues tue mangalvar mangalwar \u092E\u0902\u0917\u0932\u0935\u093E\u0930")
        add(DayOfWeek.WEDNESDAY, "wednesday budhvar budhwar \u092C\u0941\u0927\u0935\u093E\u0930")
        add(
            DayOfWeek.THURSDAY,
            "thursday thurs thur thu guruvar guruwar brihaspativar \u0917\u0941\u0930\u0941\u0935\u093E\u0930"
        )
        add(DayOfWeek.FRIDAY, "friday fri shukravar shukrawar \u0936\u0941\u0915\u094D\u0930\u0935\u093E\u0930")
        add(DayOfWeek.SATURDAY, "saturday shanivar shaniwar \u0936\u0928\u093F\u0935\u093E\u0930")
        add(DayOfWeek.SUNDAY, "sunday ravivar raviwar itvaar itwar \u0930\u0935\u093F\u0935\u093E\u0930")
    }

    private val DAY_AFTER = Regex("\\b(?:day after tomorrow|parso|parson)\\b|\u092A\u0930\u0938\u094B\u0902")
    private val TOMORROW = Regex("\\b(?:tomorrow|tmrw|tmr|tomorow|kal)\\b|\u0915\u0932")
    private val TODAY = Regex("\\b(?:today|tonight|aaj|abhi)\\b|\u0906\u091C")
    private val NEXT_WEEK = Regex("\\b(?:next week|agle hafte|agle week)\\b")

    private val CLOCK = Regex("(?<![\\d/])(\\d{1,2})[:.](\\d{2})\\s*(am|pm|a\\.m\\.|p\\.m\\.|baje|bje)?(?![\\d/])")
    private val HOUR = Regex("(?<![\\d/:.])(\\d{1,2})\\s*(am|pm|a\\.m\\.|p\\.m\\.|baje|bje|o'?clock)\\b")
    private val HALF_PAST = Regex("\\b(?:saade|sadhe|saadhe)\\s+(\\d{1,2})\\b")
    private val MORNING = Regex("\\b(?:morning|subah|savere)\\b")
    private val EVENING = Regex("\\b(?:evening|shaam|sham|raat|night|tonight)\\b")

    private const val LAST_AFTERNOON_HOUR = 7
    private const val NOON = 12
    private const val DAYS_IN_WEEK = 7L
    private const val YEAR_ROLLOVER_DAYS = 60L
    private const val MAX_WHAT_CHARS = 120

    /** The first date (and time) [text] mentions, read from [sent], or null when it names no day or time. */
    fun find(text: String, sent: LocalDateTime): DateMention? {
        val lower = text.lowercase()
        val time = timeIn(lower)
        val day = absolute(lower, sent.toLocalDate()) ?: weekday(lower, sent.toLocalDate())
            ?: relative(lower, sent.toLocalDate())
        if (day != null) return DateMention(day.first, time, day.second)
        if (time == null) return null
        // A time and no day: later today if it is still ahead, else tomorrow. A guess, marked as one.
        val date = if (time.isAfter(sent.toLocalTime())) sent.toLocalDate() else sent.toLocalDate().plusDays(1)
        return DateMention(date, time, approximate = true)
    }

    /** Every text message in [messages] that mentions a date or time, oldest first. */
    fun plans(messages: List<AnalysisMessage>): List<Plan> = messages.asSequence()
        .filter { it.kind == MessageKind.TEXT }
        .mapNotNull { m -> find(m.maskedText, m.dateTime)?.let { Plan(m, it) } }
        .toList()

    /** A short "what" for a row made from a message with no model: its text, tidied and cut. */
    fun what(m: AnalysisMessage): String {
        val text = m.maskedText.replace('\n', ' ').trim()
        return if (text.length > MAX_WHAT_CHARS) text.take(MAX_WHAT_CHARS - 3) + "..." else text
    }

    private fun absolute(lower: String, sentDay: LocalDate): Pair<LocalDate, Boolean>? {
        DAY_MONTH.find(lower)?.let { m ->
            dateOf(m.groupValues[1].toInt(), MONTHS.getValue(m.groupValues[2].take(3)), m.groupValues[3], sentDay)
                ?.let { return it to false }
        }
        MONTH_DAY.find(lower)?.let { m ->
            dateOf(m.groupValues[2].toInt(), MONTHS.getValue(m.groupValues[1].take(3)), m.groupValues[3], sentDay)
                ?.let { return it to false }
        }
        NUMERIC.find(lower)?.let { m ->
            val g = m.groupValues
            val month = (g[2].ifEmpty { g[4] }).toInt()
            dateOf(g[1].toInt(), month, g[3].ifEmpty { g[5] }, sentDay)?.let { return it to false }
        }
        return null
    }

    /** A day and month with an optional year; without one, the next such date around the message. */
    private fun dateOf(day: Int, month: Int, year: String, sentDay: LocalDate): LocalDate? {
        val y = when (year.length) {
            4 -> year.toInt()
            2 -> 2000 + year.toInt()
            else -> sentDay.year
        }
        val date = try {
            LocalDate.of(y, month, day)
        } catch (_: DateTimeException) {
            return null
        }
        // "5 Jan" said in late December is next January.
        return if (year.isEmpty() && date.isBefore(sentDay.minusDays(YEAR_ROLLOVER_DAYS))) date.plusYears(1) else date
    }

    private fun weekday(lower: String, sentDay: LocalDate): Pair<LocalDate, Boolean>? {
        val words = Words.of(lower)
        val index = words.indexOfFirst { it in WEEKDAYS }
        if (index < 0) return null
        val day = WEEKDAYS.getValue(words[index])
        var date = sentDay.with(TemporalAdjusters.next(day))
        // "next friday" said on a wednesday usually still means the coming one; said on thursday, too.
        if (index > 0 && words[index - 1] == "next" && date.isBefore(sentDay.plusDays(2))) {
            date = date.plusDays(DAYS_IN_WEEK)
        }
        return date to false
    }

    private fun relative(lower: String, sentDay: LocalDate): Pair<LocalDate, Boolean>? = when {
        DAY_AFTER.containsMatchIn(lower) -> sentDay.plusDays(2) to false
        TOMORROW.containsMatchIn(lower) -> sentDay.plusDays(1) to false
        TODAY.containsMatchIn(lower) -> sentDay to false
        NEXT_WEEK.containsMatchIn(lower) -> sentDay.plusDays(DAYS_IN_WEEK) to true
        else -> null
    }

    private fun timeIn(lower: String): LocalTime? {
        val morning = MORNING.containsMatchIn(lower)
        val evening = EVENING.containsMatchIn(lower)
        CLOCK.find(lower)?.let { m ->
            return clock(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3], morning, evening)
        }
        // "saade 5 baje" before "5 baje": half past.
        HALF_PAST.find(lower)?.let { m -> return clock(m.groupValues[1].toInt(), HALF, "", morning, evening) }
        HOUR.find(lower)?.let { m -> return clock(m.groupValues[1].toInt(), 0, m.groupValues[2], morning, evening) }
        if (Regex("\\bdhai\\b").containsMatchIn(lower)) return clock(2, HALF, "", morning, evening)
        if (Regex("\\bdedh\\b").containsMatchIn(lower)) return clock(1, HALF, "", morning, evening)
        return null
    }

    private const val HALF = 30
    private const val MINUTES = 59
    private const val HOURS = 23

    private fun clock(hour: Int, minute: Int, marker: String, morning: Boolean, evening: Boolean): LocalTime? {
        if (hour > HOURS || minute > MINUTES) return null
        val pm = marker.startsWith("p")
        val am = marker.startsWith("a")
        val h = when {
            hour >= NOON -> if (am && hour == NOON) 0 else hour
            pm -> hour + NOON
            am -> hour
            evening -> hour + NOON
            morning -> hour
            hour in 1..LAST_AFTERNOON_HOUR -> hour + NOON
            else -> hour
        }
        return LocalTime.of(h % (HOURS + 1), minute)
    }
}
