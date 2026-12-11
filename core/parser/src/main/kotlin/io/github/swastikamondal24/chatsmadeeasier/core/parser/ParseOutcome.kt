package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.ImportReport
import io.github.swastikamondal24.chatsmadeeasier.core.model.RawMessage
import java.time.LocalDateTime

/** Receives each message as soon as it is parsed, so the whole chat never has to sit in memory. */
fun interface MessageSink {
    fun accept(message: RawMessage)
}

/** Told how many lines have been read, roughly every [WhatsAppParser.PROGRESS_INTERVAL] lines. */
fun interface ProgressListener {
    fun onProgress(linesRead: Int, pass: Int)
}

/** What happened when we tried to parse a file. Exactly one of these is returned. */
sealed interface ParseOutcome {
    /** Every message was sent to the sink. The report says how clean the file was. */
    data class Success(val report: ImportReport) : ParseOutcome

    /**
     * Every date in the file reads correctly as both day/month and month/day, so
     * the user must choose. Nothing was sent to the sink. Call `parse` again with
     * `dateOrderOverride` set to the user's choice.
     */
    data class NeedsDateOrder(val preview: DateOrderPreview) : ParseOutcome

    /** The file cannot be parsed. Nothing was sent to the sink. */
    data class Unsupported(val reason: UnsupportedReason) : ParseOutcome
}

/** Shown to the user so they can pick the reading that looks right ("2 Mar - 9 Apr" vs "3 Feb - 4 Sep"). */
data class DateOrderPreview(val dayFirst: DateSpan?, val monthFirst: DateSpan?)

data class DateSpan(val first: LocalDateTime, val last: LocalDateTime)

enum class UnsupportedReason {
    /** The file has no text, or only blank lines. */
    EMPTY_FILE,

    /** No line looks like a WhatsApp message header. */
    NOT_A_WHATSAPP_EXPORT,

    /** Dates are written year first (2026-04-23). Not supported in parser version 1. */
    YEAR_FIRST_DATES,

    /** Some dates only work as day/month and others only as month/day. The file was probably edited or merged. */
    CONFLICTING_DATE_ORDER
}
