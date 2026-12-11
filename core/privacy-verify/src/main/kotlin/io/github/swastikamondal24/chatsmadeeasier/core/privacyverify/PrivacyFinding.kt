package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

/**
 * How bad a residual finding is. Declared from least to most severe, so
 * `a >= b` compares severity (Kotlin enums are Comparable by declaration order,
 * like a C++ enum class with ordered values).
 */
enum class Severity {
    /** Worth recording, not worth stopping anyone. Example: a common word that is also a participant's name. */
    LOW,

    /** Might be private. A person should look. Example: "Mr Sharma" with a name we did not know. */
    MEDIUM,

    /** Very likely private. Example: a 9+ digit number, a payment-handle shape. */
    HIGH,

    /** Almost certainly private and harmful if leaked. Example: an OTP after "otp is", a phone shape, a credential URL. */
    CRITICAL
}

/** What kind of data a finding looks like. */
enum class FindingCategory {
    PHONE,
    CARD,
    GOVERNMENT_ID,
    BANK,
    CREDENTIAL,
    EMAIL,
    PAYMENT,
    URL,
    LOCATION,
    NAME,
    ADDRESS,
    NUMBER,
    PLACEHOLDER,
    UNSCANNABLE
}

/** Why a detector raised a finding. One reason per finding, so the review screen can explain it. */
enum class FindingReason {
    KNOWN_VALUE,
    KNOWN_NAME_FULL,
    KNOWN_NAME_PART,
    PHONE_SHAPE,
    CARD_SHAPE,
    AADHAAR_SHAPE,
    LONG_DIGIT_RUN,
    DIGITS_IN_CONTEXT,
    HOMOGLYPH_DIGITS,
    NUMBER_WORDS,
    SPLIT_ACROSS_MESSAGES,
    EMAIL_SHAPE,
    OBFUSCATED_EMAIL,
    PAYMENT_HANDLE_SHAPE,
    SOCIAL_HANDLE,
    PAN_SHAPE,
    IFSC_SHAPE,
    VEHICLE_SHAPE,
    LETTER_DIGIT_ID,
    HIGH_ENTROPY_TOKEN,
    KNOWN_KEY_PREFIX,
    URL_CREDENTIALS,
    URL_SENSITIVE_PARAMETER,
    PAYMENT_LINK,
    WHATSAPP_PHONE_LINK,
    INVITE_LINK,
    CAPABILITY_LINK,
    LOCATION_LINK,
    SHORTENED_LINK,
    UNMASKED_URL,
    CONTEXT_VALUE,
    HONORIFIC_NAME,
    UNTRUSTED_PLACEHOLDER,
    ALIAS_METADATA_MISMATCH,
    INPUT_TOO_LONG,
    TOO_MANY_FINDINGS
}

/** What the app should do about a finding. The scanner itself never changes text. */
enum class RecommendedAction {
    /** Mask the span (step 9's review screen offers this as the default). */
    MASK,

    /** Show it to the person and let them decide. */
    REVIEW,

    /** Nothing; kept for the import report. */
    NONE
    ;

    companion object {
        fun forSeverity(severity: Severity): RecommendedAction = when (severity) {
            Severity.CRITICAL, Severity.HIGH -> MASK
            Severity.MEDIUM -> REVIEW
            Severity.LOW -> NONE
        }
    }
}

/**
 * One residual finding. It never holds the matched text: only where it is,
 * what it looks like and why. That keeps findings safe to log, store in the
 * import report and show in a crash-free diagnostic.
 *
 * @property id stable within one scan: "<sequence or 'text'>:<detector>:<start>".
 * @property start UTF-16 index into the scanned (masked) text, inclusive.
 * @property end UTF-16 index, exclusive.
 * @property sequence the message's sequence number, or null for free text.
 */
class PrivacyFinding(
    val id: String,
    val sequence: Long?,
    val category: FindingCategory,
    val severity: Severity,
    val start: Int,
    val end: Int,
    val confidence: Double,
    val detectorId: String,
    val reason: FindingReason,
    val recommendedAction: RecommendedAction = RecommendedAction.forSeverity(severity)
) {
    override fun toString(): String =
        "PrivacyFinding($id, $category, $severity, $start..$end, $reason, conf=$confidence)"
}
