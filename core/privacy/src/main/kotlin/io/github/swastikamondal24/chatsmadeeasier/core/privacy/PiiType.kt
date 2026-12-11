package io.github.swastikamondal24.chatsmadeeasier.core.privacy

/** How a category behaves under [PrivacyPolicy]. */
enum class Protection {
    /** Always masked. No policy can switch it off: credentials, identity documents, contact details. */
    ESSENTIAL,

    /** Masked by default; a custom policy may leave it visible. */
    DEFAULT_ON,

    /** Visible by default; a custom policy may mask it. */
    DEFAULT_OFF
}

/**
 * The kinds of personal or sensitive information the module looks for.
 *
 * @property prefix the alias prefix, so a phone number becomes `PHONE_1`. Letters
 *   only, because aliases must match `Alias.PATTERN` (`^[A-Z]+_[1-9]...`).
 * @property rank which type wins when detections overlap: the more specific and the
 *   more sensitive, the higher. A UPI ID beats the name inside it; anything beats
 *   the generic long-number fallback. See [ConflictResolver].
 */
enum class PiiType(val prefix: String, val rank: Int, val protection: Protection) {
    API_KEY("TOKEN", 100, Protection.ESSENTIAL),
    SECRET("SECRET", 98, Protection.ESSENTIAL),
    URL("URL", 96, Protection.ESSENTIAL),
    EMAIL("EMAIL", 94, Protection.ESSENTIAL),
    UPI("UPI", 92, Protection.ESSENTIAL),
    CARD("CARD", 90, Protection.ESSENTIAL),
    AADHAAR("AADHAAR", 88, Protection.ESSENTIAL),
    BANK_ACCOUNT("ACCOUNT", 86, Protection.ESSENTIAL),
    PAN("PAN", 84, Protection.ESSENTIAL),
    IFSC("IFSC", 83, Protection.DEFAULT_ON),
    OTP("OTP", 82, Protection.ESSENTIAL),
    TRANSACTION_REF("TXN", 80, Protection.ESSENTIAL),
    PASSPORT("PASSPORT", 79, Protection.ESSENTIAL),
    VOTER_ID("VOTER", 78, Protection.ESSENTIAL),
    DRIVING_LICENCE("LICENCE", 77, Protection.ESSENTIAL),
    VEHICLE("VEHICLE", 76, Protection.DEFAULT_ON),
    GPS("GEO", 75, Protection.DEFAULT_ON),
    PHONE("PHONE", 74, Protection.ESSENTIAL),
    DATE_OF_BIRTH("DOB", 73, Protection.ESSENTIAL),
    CARD_EXPIRY("EXPIRY", 72, Protection.ESSENTIAL),
    ID_NUMBER("ID", 71, Protection.DEFAULT_ON),
    ADDRESS("ADDRESS", 70, Protection.DEFAULT_ON),
    PERSONAL_AMOUNT("AMOUNT", 69, Protection.DEFAULT_OFF),
    PERSON("PERSON", 60, Protection.ESSENTIAL),
    HANDLE("HANDLE", 55, Protection.DEFAULT_ON),
    LONG_NUMBER("NUMBER", 10, Protection.DEFAULT_ON)
    ;

    companion object {
        /** Every prefix the module can issue. Text that already looks like one of these is escaped. */
        val PREFIXES: List<String> = entries.map { it.prefix }
    }
}
