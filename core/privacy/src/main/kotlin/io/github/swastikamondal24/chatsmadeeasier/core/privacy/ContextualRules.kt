package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.CONTEXT_KEYWORD
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.FALLBACK
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.PATTERN

/**
 * Information that is only sensitive because of the words around it: an OTP,
 * a password, a date that is a date of birth, an amount that is a salary.
 * Ordinary dates, times and amounts are left visible; these rules pick out the
 * sensitive ones (ADR 0010).
 *
 * Each regex captures the keyword and the value; only the value (group 1 or 2) is masked,
 * so "My DOB is 15/06/2004" becomes "My DOB is DOB_1".
 */
internal object ContextualRules {
    private const val CONNECTOR = "(?:\\s+(?:is|was|are))?\\s*[:=#\\-]?\\s*"
    private const val SECRET_WORDS =
        "(?:password|passwd|pwd|passcode|pass ?word|mpin|atm pin|upi pin|pin|cvv|cvc)"

    // The value: 3-64 non-space characters, ending before trailing punctuation and a space or the end.
    private const val HIDDEN_VALUE = "(\\S{3,64}?)(?=[.,!?;)]{0,8}(?:\\s|$))"
    private val SECRET_KEYWORD =
        Regex("(?i)^(?:password|passwd|pwd|passcode|pass ?word|mpin|atm pin|upi pin|pin|cvv|cvc)$")

    private val MONTH = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]{0,6}\\.?"
    private val DATE = "(?:[0-9]{1,2}[/.\\-][0-9]{1,2}[/.\\-][0-9]{2,4}|" +
        "[0-9]{1,2}(?:st|nd|rd|th)?\\s+$MONTH(?:,?\\s+[0-9]{4})?)"

    val ALL: List<Rule> = listOf(
        // OTPs and verification codes: always masked.
        Rule(
            PiiType.OTP,
            Regex(
                "(?i)\\b(?:otp|one[ \\-]time (?:password|code|pin)|verification code|" +
                    "security code|login code|(?<!pin )code)\\b" +
                    "[^0-9\\n]{0,20}?(?<![0-9])([0-9]{4,8})(?![0-9])"
            ),
            group = 1
        ) { Score(0.95, setOf(PATTERN, CONTEXT_KEYWORD)) },
        Rule(
            PiiType.OTP,
            Regex("(?i)(?<![0-9])([0-9]{4,8})(?![0-9])\\s+is\\s+(?:your|the)\\s+(?:otp|code|verification code)"),
            group = 1
        ) { Score(0.95, setOf(PATTERN, CONTEXT_KEYWORD)) },

        // Passwords, PINs, CVVs. With a connector ("is", ":", "=") any value counts; without one the value
        // must contain a digit or symbol, so "pin this message" and "I forgot my password again" mask nothing.
        Rule(
            PiiType.SECRET,
            Regex("(?i)\\b$SECRET_WORDS\\b(?!\\s*code)(?:\\s+(?:is|was)\\s*[:=\\-]?\\s*|\\s*[:=\\-]\\s*)$HIDDEN_VALUE"),
            group = 1
        ) { c -> secretScore(c) },
        Rule(
            PiiType.SECRET,
            Regex("(?i)\\b$SECRET_WORDS\\b(?!\\s*code)\\s+(?=\\S*[0-9!@#%^&*_])$HIDDEN_VALUE"),
            group = 1
        ) { c -> secretScore(c) },

        // Generic tokens and keys after a keyword.
        Rule(
            PiiType.API_KEY,
            Regex(
                "(?i)\\b(?:api[ _\\-]?key|access[ _\\-]?token|auth[ _\\-]?token|token|secret[ _\\-]?key|bearer|" +
                    "client[ _\\-]?secret)\\b$CONNECTOR([A-Za-z0-9_\\-./+=]{16,512})"
            ),
            group = 1
        ) { c -> if (c.value.any { it.isDigit() }) Score(0.9, setOf(PATTERN, CONTEXT_KEYWORD)) else null },

        // Payment and order references.
        Rule(
            PiiType.TRANSACTION_REF,
            Regex(
                "(?i)\\b(?:utr|rrn|txn ?(?:id|no\\.?)?|transaction (?:id|ref(?:erence)?(?: no\\.?| number)?)|" +
                    "ref(?:erence)? ?(?:no\\.?|number|id)|order (?:id|no\\.?))$CONNECTOR([A-Z0-9][A-Z0-9\\-]{5,29})"
            ),
            group = 1
        ) { c -> if (c.digits.length >= 4) Score(0.9, setOf(PATTERN, CONTEXT_KEYWORD)) else null },

        // Dates of birth (other dates stay visible).
        Rule(
            PiiType.DATE_OF_BIRTH,
            Regex(
                "(?i)\\b(?:dob|d\\.o\\.b\\.?|date of birth|born on|birth ?day(?: is)?)(?:\\s+(?:is|was|on))?\\s*[:\\-]?\\s*($DATE)"
            ),
            group = 1
        ) { Score(0.92, setOf(PATTERN, CONTEXT_KEYWORD)) },

        // Card expiry: MM/YY after an expiry phrase.
        Rule(
            PiiType.CARD_EXPIRY,
            Regex(
                "(?i)\\b(?:exp(?:iry|ires|\\.)?(?: date)?|valid (?:thru|through|till|upto|until)|expires on)" +
                    "(?:\\s+(?:is|on))?\\s*[:\\-]?\\s*((?:0[1-9]|1[0-2])\\s?/\\s?(?:[0-9]{4}|[0-9]{2}))(?![0-9])"
            ),
            group = 1
        ) { Score(0.92, setOf(PATTERN, CONTEXT_KEYWORD)) },

        // Student, employee, patient and policy numbers.
        Rule(
            PiiType.ID_NUMBER,
            Regex(
                "(?i)\\b(?:(?:roll|employee|emp|staff|student|enrol?l?ment|registration|reg|admission|patient|" +
                    "policy|member(?:ship)?|customer)\\s*(?:no\\.?|number|id|code|#)|" +
                    "uhid|mrn|abha(?: no\\.?| number)?)" +
                    "$CONNECTOR([A-Z0-9][A-Z0-9/\\-]{3,24})"
            ),
            group = 1
        ) { c -> if (c.digits.isNotEmpty()) Score(0.88, setOf(PATTERN, CONTEXT_KEYWORD)) else null },

        // Personal amounts: salary, balance, loan. Visible unless the policy masks them.
        Rule(
            PiiType.PERSONAL_AMOUNT,
            Regex(
                "(?i)\\b(?:salary|ctc|in-?hand|balance|bal|income|stipend|loan|emi|net worth)\\b" +
                    "[^\\n0-9\u20B9]{0,25}?" +
                    "((?:\u20B9|rs\\.?|inr)\\s?[0-9][0-9,]{0,30}(?:\\.[0-9]{1,4})?" +
                    "(?:\\s?(?:k|l|lakhs?|cr|crores?)\\b)?|" +
                    "[0-9][0-9,]{3,512}(?:\\.[0-9]{1,4})?)"
            ),
            group = 1
        ) { Score(0.85, setOf(PATTERN, CONTEXT_KEYWORD)) }
    )

    private fun secretScore(c: Candidate): Score? {
        // The regex already guarantees a keyword; re-check that the value is not itself a keyword or filler.
        if (SECRET_KEYWORD.matches(c.value)) return null
        if (c.value.lowercase() in FILLER) return null
        return Score(0.9, setOf(PATTERN, CONTEXT_KEYWORD))
    }

    // Words that commonly follow "password"/"pin" without being one.
    private val FILLER = setOf(
        "reset", "again", "change", "changed", "forgot", "please", "and", "for", "the", "was", "is", "not",
        "manager", "protected", "expired", "required", "wrong", "incorrect", "number", "code", "bhejo", "send"
    )
}

/**
 * The safety net: any run of 9 or more digits (spaces and hyphens allowed between
 * groups) that no other detector claimed. Low confidence, but masked by default,
 * because an unlabelled long number is more often an identifier than not.
 * Amounts written with a currency sign are left alone.
 */
internal object LongNumberDetector : PiiDetector {
    override val name = "long-number"
    override val supportedTypes = setOf(PiiType.LONG_NUMBER)
    private const val MIN_DIGITS = 9
    private val CURRENCY_BEFORE = Regex("(?i)(?:\u20B9|rs\\.?|inr)\\s?$")

    // A hand-written scanner rather than a regex: a pattern like (?:[ -]?[0-9]){9,512} recurses once per
    // digit in Java and overflows the stack on a hostile "1 1 1 1 ..." message.
    override fun detect(input: DetectionInput): List<PiiDetection> {
        val text = input.text.folded
        val found = ArrayList<PiiDetection>()
        var i = 0
        while (i < text.length) {
            if (!text[i].isAsciiDigit() || (i > 0 && text[i - 1].isAsciiDigit())) {
                i++
                continue
            }
            val start = i
            var end = i
            var digits = 0
            var j = i
            while (j < text.length) {
                val c = text[j]
                if (c.isAsciiDigit()) {
                    digits++
                    end = j + 1
                    j++
                } else if ((c == ' ' || c == '-') && j + 1 < text.length && text[j + 1].isAsciiDigit()) {
                    j++
                } else {
                    break
                }
            }
            val before = text.substring((start - 5).coerceAtLeast(0), start)
            if (digits >= MIN_DIGITS && !CURRENCY_BEFORE.containsMatchIn(before)) {
                found += PiiDetection(PiiType.LONG_NUMBER, start, end, 0.5, name, reasons = setOf(FALLBACK))
            }
            i = end
        }
        return found
    }

    private fun Char.isAsciiDigit() = this in '0'..'9'
}
