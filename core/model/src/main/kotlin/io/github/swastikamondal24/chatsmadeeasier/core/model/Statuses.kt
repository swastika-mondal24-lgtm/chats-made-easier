package io.github.swastikamondal24.chatsmadeeasier.core.model

/** How confident the parser is about one message. */
enum class ParseStatus {
    /** Header, timestamp and sender all parsed cleanly. */
    VALID,

    /**
     * Parsed, but a boundary or field could be read more than one way, for
     * example a continuation line that looks like a new message. Shown in the
     * import report instead of being silently guessed.
     */
    AMBIGUOUS,

    /** Some fields are missing, for example a header with no text after it. */
    PARTIAL
}

/** Whether a masked message may be given to any AI model. */
enum class PrivacyStatus {
    /** Masked, and the independent residual scan found nothing. */
    MASKED,

    /** The residual scan found something that still looks private. Never sent to a model. */
    REVIEW_REQUIRED
    ;

    val isEligibleForAi: Boolean get() = this == MASKED
}

/** How precise a message's time is. Android exports have minutes; iOS exports have seconds. */
enum class TimestampPrecision {
    MINUTE,
    SECOND
}

/** Whether a chat is kept after analysis (ADR 0004). */
enum class StorageMode {
    /** Masked messages saved in the encrypted database. The default. */
    SAVED,

    /** Analysed, then deleted when the user leaves the chat. */
    ANALYSE_ONCE
}
