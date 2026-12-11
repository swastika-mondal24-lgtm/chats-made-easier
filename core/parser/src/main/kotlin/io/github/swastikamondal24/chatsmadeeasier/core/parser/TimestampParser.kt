package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import java.time.DateTimeException
import java.time.LocalDateTime

/**
 * Turns the numbers of a [HeaderCandidate] into a [LocalDateTime], or null if
 * they do not form a real moment (31 February, 25:00, 13 PM and so on).
 *
 * WhatsApp exports carry no time zone, so the result is a wall-clock time as the
 * exporting phone showed it. We deliberately do not convert it to an Instant.
 */
internal object TimestampParser {
    fun toDateTime(header: HeaderCandidate, order: DateOrder): LocalDateTime? {
        val (day, month) = when (order) {
            DateOrder.DAY_FIRST -> header.first to header.second
            DateOrder.MONTH_FIRST -> header.second to header.first
        }
        // Two-digit years are 20xx: WhatsApp did not exist before 2009.
        val year = if (header.yearDigits == 2) 2000 + header.year else header.year
        val hour = to24Hour(header.hour, header.meridiem) ?: return null
        return try {
            // LocalDateTime.of validates every field, including the day for the month and leap years.
            LocalDateTime.of(year, month, day, hour, header.minute, header.second2 ?: 0)
        } catch (_: DateTimeException) {
            null
        }
    }

    /** 12 AM is midnight (0), 12 PM is noon (12). Returns null for impossible hours. */
    private fun to24Hour(hour: Int, meridiem: Meridiem?): Int? = when (meridiem) {
        null -> hour.takeIf { it in 0..23 }
        Meridiem.AM -> if (hour in 1..12) hour % 12 else null
        Meridiem.PM -> if (hour in 1..12) hour % 12 + 12 else null
    }
}
