package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Turns timetable rows into a checked schedule (step 13d), in code:
 * - every row gets a real date and time where one can be read: from its day
 *   cell, read from the day its source message was sent ("kal" in a message
 *   from Thursday is Friday), else from the source message itself;
 * - rows are sorted by date and time, rows with no date last;
 * - a row before [today] is marked past; two rows on the same day within an
 *   hour of each other are marked as a clash;
 * - the same thing twice (same day, time and source) is shown once.
 * [fromChat] makes rows straight from [Dates.plans] when there is no model or
 * the model gave no usable row.
 */
object Schedule {
    private val CLASH: Duration = Duration.ofMinutes(59)
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    const val MAX_ROWS = 40

    fun finish(slots: List<Slot>, messages: List<AnalysisMessage>, today: LocalDate): List<Slot> {
        val bySequence = messages.associateBy { it.sequence }
        val fallbackSent = messages.lastOrNull()?.dateTime ?: today.atStartOfDay()
        val dated = slots.map { slot ->
            val sourceMessage = slot.source?.let { bySequence[it] }
            val sent = sourceMessage?.dateTime ?: fallbackSent
            val fromCells = Dates.find(slot.day + " " + slot.time, sent)?.takeUnless {
                it.approximate && slot.day != "-"
            }
            val mention = fromCells ?: sourceMessage?.let { Dates.find(it.maskedText, it.dateTime) }
            slot.copy(date = mention?.date, start = mention?.time ?: slot.start)
        }
        val unique = dated.distinctBy { Triple(it.date ?: it.day, it.start ?: it.time, it.source ?: it.what) }
        val sorted = unique.sortedWith(
            compareBy<Slot>({ it.date == null }, { it.date }, { it.start == null }, { it.start })
        )
        return sorted.map { slot ->
            val clash = slot.date != null && slot.start != null && sorted.any { other ->
                other !== slot && other.date == slot.date && other.start != null &&
                    Duration.between(other.start, slot.start).abs() <= CLASH
            }
            slot.copy(past = slot.date?.isBefore(today) == true, clash = clash)
        }.take(MAX_ROWS)
    }

    /** Rows made in code from the chat's own dates: the message text is the "what", its sender the "who". */
    fun fromChat(plans: List<Plan>): List<Slot> = plans.map { p ->
        Slot(
            day = DAY.format(p.mention.date),
            time = p.mention.time?.let { TIME.format(it) } ?: "-",
            what = Dates.what(p.message),
            who = p.who?.value ?: "-",
            suggested = false,
            date = p.mention.date,
            start = p.mention.time,
            source = p.message.sequence
        )
    }

    /** "Thu 19 Mar 2026 17:00" for the prompt's list of dates the app worked out. */
    fun label(p: Plan): String = DAY.format(p.mention.date) + " " + p.mention.date.year +
        (p.mention.time?.let { " " + TIME.format(it) } ?: "") + if (p.mention.approximate) " (about)" else ""

    /** When a row starts, for "add to calendar": its date at its time, or the start of the day. */
    fun startOf(slot: Slot): LocalDateTime? =
        slot.date?.let { d -> slot.start?.let { d.atTime(it) } ?: d.atStartOfDay() }
}
