package io.github.swastikamondal24.chatsmadeeasier.core.model

import java.time.LocalDateTime

/**
 * One message exactly as parsed from the export, before any masking.
 *
 * PRIVACY: this type holds real names and real text. It exists only in memory
 * during an import and is never stored, logged or given to a model. It shares
 * no supertype with [MaskedMessage], so code that accepts a MaskedMessage
 * cannot be handed a RawMessage by mistake: the compiler refuses.
 *
 * @property sequence position in the export, starting at 0. Keeps the original
 *   order even when several messages share the same minute.
 * @property dateTime wall-clock time as written in the export. No timezone is
 *   attached, because the export does not record one.
 * @property sender the name or number shown in the export; null for system lines.
 * @property sourceLines the export's line numbers (from 1) this message came
 *   from; more than one line for multi-line messages.
 */
data class RawMessage(
    val sequence: Long,
    val dateTime: LocalDateTime,
    val precision: TimestampPrecision,
    val sender: String?,
    val text: String,
    val kind: MessageKind,
    val sourceLines: IntRange,
    val parseStatus: ParseStatus
) {
    init {
        requireCommonInvariants(sequence, sourceLines)
        if (kind.requiresSender) {
            require(!sender.isNullOrBlank()) { "$kind message must have a sender" }
        }
        require(sender == null || sender.isNotBlank()) { "sender must be null or non-blank" }
    }

    /**
     * Overrides the generated toString, which would print every field. One
     * careless `Log.d("x", message.toString())` would otherwise put a private
     * chat into the system log. Only non-identifying fields are printed.
     */
    override fun toString(): String = "RawMessage(sequence=$sequence, dateTime=$dateTime, kind=$kind, " +
        "sender=${if (sender == null) "null" else "<redacted>"}, text=<redacted ${text.length} chars>, " +
        "sourceLines=$sourceLines, parseStatus=$parseStatus)"
}

/** Rules shared by [RawMessage] and [MaskedMessage]. */
internal fun requireCommonInvariants(sequence: Long, sourceLines: IntRange) {
    require(sequence >= 0) { "sequence must be 0 or more" }
    require(!sourceLines.isEmpty()) { "sourceLines must not be empty" }
    require(sourceLines.first >= 1) { "line numbers start at 1" }
}
