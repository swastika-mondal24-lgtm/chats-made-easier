package io.github.swastikamondal24.chatsmadeeasier.core.model

import java.time.LocalDateTime

/** Order of day and month in the export's dates, which depends on the exporting phone's locale. */
enum class DateOrder {
    /** 03/04/26 is 3 April 2026. */
    DAY_FIRST,

    /** 03/04/26 is 4 March 2026. */
    MONTH_FIRST
}

/** How the date order was decided. */
enum class DateOrderSource {
    /** A date in the file only fits one order (for example 23/04/26). */
    INFERRED_FROM_FILE,

    /** Every date fitted both orders, so the user chose. */
    CONFIRMED_BY_USER
}

/** Which app produced the export. Header formats differ between the two. */
enum class ExportFormat {
    ANDROID,
    IOS
}

/** 12-hour (with AM/PM) or 24-hour clock in the export. */
enum class ClockFormat {
    H12,
    H24
}

/**
 * What an import found, shown to the user before anything is saved.
 *
 * It exists so the app never silently analyses an incomplete chat: if the
 * parser lost 15% of the messages, the user sees it here.
 *
 * Counts describe what the parser observed. They cannot prove the export holds
 * the whole WhatsApp history (exports can be partial, and some messages, such
 * as view-once media, are never exported), so the app never claims completeness.
 *
 * @property physicalLines lines in the transcript file.
 * @property recognisedRecords lines recognised as the start of a message or system event.
 * @property ambiguousRecords recognised records marked [ParseStatus.AMBIGUOUS].
 * @property failedRecords lines that looked like a header but could not be parsed.
 * @property orphanLines non-empty lines before the first recognised record, which
 *   belong to no message.
 * @property firstMessageAt earliest time seen; null when no message was recognised.
 */
data class ImportReport(
    val physicalLines: Int,
    val recognisedRecords: Int,
    val ambiguousRecords: Int,
    val failedRecords: Int,
    val orphanLines: Int,
    val firstMessageAt: LocalDateTime?,
    val lastMessageAt: LocalDateTime?,
    val exportFormat: ExportFormat,
    val clockFormat: ClockFormat,
    val dateOrder: DateOrder,
    val dateOrderSource: DateOrderSource,
    val parserVersion: Int
) {
    init {
        require(physicalLines >= 0 && recognisedRecords >= 0 && ambiguousRecords >= 0) { "counts must be 0 or more" }
        require(failedRecords >= 0 && orphanLines >= 0) { "counts must be 0 or more" }
        require(ambiguousRecords <= recognisedRecords) { "ambiguous records are a subset of recognised records" }
        require(recognisedRecords + failedRecords + orphanLines <= physicalLines) {
            "records and orphan lines cannot exceed the number of lines"
        }
        require((firstMessageAt == null) == (lastMessageAt == null)) { "date range needs both ends or neither" }
        if (firstMessageAt != null && lastMessageAt != null) {
            require(!firstMessageAt.isAfter(lastMessageAt)) { "firstMessageAt must not be after lastMessageAt" }
        }
        require(parserVersion >= 1) { "parserVersion starts at 1" }
    }

    /** Records the user should know about before trusting an analysis. */
    val recordsNeedingAttention: Int get() = ambiguousRecords + failedRecords

    /** True when nothing was ambiguous, failed or orphaned. Not a claim that the export is complete. */
    val isClean: Boolean get() = recordsNeedingAttention == 0 && orphanLines == 0
}
