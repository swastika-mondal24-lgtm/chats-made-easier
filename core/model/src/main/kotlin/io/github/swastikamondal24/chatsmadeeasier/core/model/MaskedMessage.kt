package io.github.swastikamondal24.chatsmadeeasier.core.model

import java.time.LocalDateTime

/**
 * One message after masking: the only form of a message that is ever stored
 * or given to an AI model.
 *
 * Real names are replaced by aliases ([senderAlias], and inside [maskedText]);
 * the alias-to-name map lives in the privacy module, not here.
 *
 * @property privacyStatus only [PrivacyStatus.MASKED] messages may reach a
 *   model; see [isEligibleForAi].
 * @property parserVersion the parser version that produced it, so an improved
 *   parser can find and re-process older imports.
 * @property fingerprint keyed hash for duplicate detection (v1.1); null until then.
 */
data class MaskedMessage(
    val id: MessageId,
    val chatId: ChatId,
    val sequence: Long,
    val dateTime: LocalDateTime,
    val precision: TimestampPrecision,
    val senderAlias: Alias?,
    val maskedText: String,
    val kind: MessageKind,
    val sourceLines: IntRange,
    val parseStatus: ParseStatus,
    val privacyStatus: PrivacyStatus,
    val parserVersion: Int,
    val fingerprint: Fingerprint? = null
) {
    init {
        requireCommonInvariants(sequence, sourceLines)
        if (kind.requiresSender) {
            require(senderAlias != null) { "$kind message must have a sender alias" }
        }
        require(parserVersion >= 1) { "parserVersion starts at 1" }
    }

    /** True if this message may be given to an AI model. */
    val isEligibleForAi: Boolean get() = privacyStatus.isEligibleForAi

    /**
     * The text is left out even though it is masked: a message marked
     * REVIEW_REQUIRED may still contain private data the residual scan found.
     */
    override fun toString(): String = "MaskedMessage(id=$id, sequence=$sequence, dateTime=$dateTime, kind=$kind, " +
        "senderAlias=$senderAlias, text=<${maskedText.length} chars>, privacyStatus=$privacyStatus, " +
        "parseStatus=$parseStatus)"
}
