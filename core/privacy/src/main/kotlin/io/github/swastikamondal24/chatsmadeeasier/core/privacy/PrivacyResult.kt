package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MaskedMessage

/** Why a message needs a person to look at it before it may reach a model. */
enum class ReviewReason {
    /** A name part belongs to more than one participant; it was masked with its own alias. */
    AMBIGUOUS_NAME,

    /** The original text already contained one of our aliases, so a reader could confuse it with a real one. */
    PLACEHOLDER_COLLISION,

    /** The sender was not in the directory, so earlier messages may contain their name unmasked. */
    NEW_PARTICIPANT
}

/**
 * One masked span. Holds no text.
 *
 * [start] and [end] are positions in the original text; [outputStart] and
 * [outputEnd] are where the alias sits in the masked text. The residual scanner
 * (step 6) trusts an alias only at exactly those output positions, so text that
 * merely looks like an alias cannot hide a leak.
 */
class MaskedSpan(
    val type: PiiType,
    val alias: Alias,
    val start: Int,
    val end: Int,
    val confidence: Double,
    val outputStart: Int,
    val outputEnd: Int
) {
    override fun toString(): String =
        "MaskedSpan(type=$type, alias=$alias, start=$start, end=$end, output=$outputStart..$outputEnd)"
}

/** The result of masking one piece of text. */
class MaskResult(val text: String, val spans: List<MaskedSpan>, val reviewReasons: Set<ReviewReason>) {
    override fun toString(): String = "MaskResult(<${text.length} chars>, spans=${spans.size}, review=$reviewReasons)"
}

/**
 * The result of masking one message. Fail-closed: when masking fails, the caller
 * gets [Failed], which carries no text at all, and must stop the import. There is
 * no code path that hands raw text onward.
 */
sealed interface MaskOutcome {
    class Masked(val message: MaskedMessage, val spans: List<MaskedSpan>, val reviewReasons: Set<ReviewReason>) :
        MaskOutcome

    /** [errorType] is the exception's class name only; its message might contain text and is dropped. */
    class Failed(val sequence: Long, val errorType: String) : MaskOutcome {
        override fun toString(): String = "Failed(sequence=$sequence, errorType=$errorType)"
    }
}
