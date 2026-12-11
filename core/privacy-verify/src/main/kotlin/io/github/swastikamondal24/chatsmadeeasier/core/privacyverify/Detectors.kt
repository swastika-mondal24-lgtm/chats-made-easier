package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

/**
 * One raw hit from a detector, in [ScanText.folded] positions. The scanner
 * maps it to original positions and turns it into a [PrivacyFinding].
 */
internal class Hit(
    val category: FindingCategory,
    val severity: Severity,
    val start: Int,
    val end: Int,
    val confidence: Double,
    val reason: FindingReason
)

/**
 * A residual detector. Each one is a Kotlin `object` (a singleton, like a C++
 * class with only static members) or a small class, holding no per-message
 * state, so one instance can scan every message.
 *
 * Detectors must be cheap and bounded: every regex repetition has an upper
 * limit and run-based patterns are anchored with a lookbehind (the ReDoS
 * lessons of step 5, ADR 0010).
 */
internal interface ResidualDetector {
    val id: String

    fun detect(text: ScanText): List<Hit>
}

/** Keyword sets shared by detectors. Matched against [ScanText.lower]. */
internal object Context {
    /** Words that make a short number a secret. "pin" alone is a PIN; "pin code" is an address. */
    val CREDENTIAL = Regex(
        "\\b(?:otp|o\\.t\\.p|cvv|cvc|mpin|m-pin|upi pin|atm pin|pin(?! ?code)|password|passcode|passwd|pwd|" +
            "pass ?word|verification code|security code|login code|one time password)\\b"
    )

    /** Weaker: "code" is often a promo code or a class code. */
    val WEAK_CREDENTIAL = Regex("\\b(?:code|verify|verification)\\b")

    val ACCOUNT = Regex(
        "\\b(?:account|acct|a/c|acc|aadhaar|aadhar|adhaar|uid|pan|passport|licen[cs]e|dl|voter|epic|card|" +
            "debit|credit|policy|customer id|cust id|ifsc|upi id|ration|bank|cif)\\b"
    )

    val ADDRESS = Regex("\\b(?:pin ?code|pincode|postal|zip|address|addr|flat|house|plot|sector|lane|road)\\b")

    val PHONE_WORDS = Regex("\\b(?:call|phone|mobile|mob|number|num|contact|whatsapp|cell|ph|landline)\\b")

    /** Money words: a number right after these is an amount, which we keep visible. */
    val AMOUNT_BEFORE = Regex(
        "(?:\u20b9|\\brs\\.?|\\binr|\\$|\\busd|\\beur|\\bpaid|\\bpay|\\bprice|\\bcost|\\bsalary|\\bfees?|" +
            "\\bbill|\\btotal|\\bbudget|\\brent|\\bworth|\\bemi|\\bbalance|\\bamount|\\bdeposit)\\W{0,3}$"
    )

    val AMOUNT_AFTER = Regex("^\\s?(?:/-|rs\\b|rupees?\\b|inr\\b|k\\b|lakhs?\\b|lacs?\\b|cr\\b|crores?\\b|only\\b)")

    fun before(text: ScanText, start: Int, width: Int = 40): String =
        text.lower.substring(maxOf(0, start - width), start)

    fun after(text: ScanText, end: Int, width: Int = 16): String =
        text.lower.substring(end, minOf(text.lower.length, end + width))
}

/** Luhn check, written again here rather than imported (ADR 0011: no shared code with step 5). */
internal fun luhnValid(digits: String): Boolean {
    var sum = 0
    var double = false
    for (i in digits.indices.reversed()) {
        var d = digits[i] - '0'
        if (double) {
            d *= 2
            if (d > 9) d -= 9
        }
        sum += d
        double = !double
    }
    return digits.length >= 12 && sum % 10 == 0
}
