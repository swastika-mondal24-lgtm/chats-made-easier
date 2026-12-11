package io.github.swastikamondal24.chatsmadeeasier.core.privacy

/** Why a detector reported a span. Diagnostic only; never contains the text itself. */
enum class DetectionReason {
    PATTERN,
    CHECKSUM_VALID,
    CHECKSUM_INVALID,
    CONTEXT_KEYWORD,
    PARTIAL_IDENTIFIER,
    PARTICIPANT_FULL_NAME,
    PARTICIPANT_NAME_PART,
    NICKNAME,
    AMBIGUOUS_NAME,
    COMMON_WORD_NAME,
    FALLBACK
}

/**
 * One possible piece of sensitive information, as a detector saw it.
 *
 * Positions are in the *detection* text (see [DetectionText]): `start` inclusive,
 * `end` exclusive. Short-lived: created and discarded while one message is masked.
 *
 * @property confidence a heuristic score from 0 to 1, not a calibrated probability.
 * @property identityKey set when the detector already knows who or what this is
 *   (for names: the participant). Otherwise the [Canonicalizer] derives one. Sensitive,
 *   so it is left out of [toString].
 */
class PiiDetection(
    val type: PiiType,
    val start: Int,
    val end: Int,
    val confidence: Double,
    val detector: String,
    val checksumValid: Boolean? = null,
    val reasons: Set<DetectionReason> = setOf(DetectionReason.PATTERN),
    internal val identityKey: String? = null
) {
    init {
        require(start in 0 until end) { "empty or negative span" }
        require(confidence in 0.0..1.0) { "confidence must be between 0 and 1" }
    }

    val length: Int get() = end - start

    override fun toString(): String =
        "PiiDetection(type=$type, start=$start, end=$end, confidence=$confidence, detector=$detector, reasons=$reasons)"
}
