package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.CHECKSUM_INVALID
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.CHECKSUM_VALID
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.CONTEXT_KEYWORD
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.PARTIAL_IDENTIFIER
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.PATTERN

/**
 * Identifiers with a recognisable shape: contact details, payment and identity
 * numbers, vehicle plates, coordinates. Each rule runs on the folded text, so
 * digits are already 0-9 whatever script they were typed in.
 *
 * Every regex avoids nested unbounded repetition, so a hostile message cannot
 * make matching take exponential time (ReDoS). Repeated *groups* are also bounded
 * ({1,8} rather than +), because Java's regex engine recurses once per group
 * repetition and a long hostile input would otherwise overflow the stack.
 */
internal object StructuredRules {
    private const val NO_DIGIT_BEFORE = "(?<![0-9])"
    private const val NO_DIGIT_AFTER = "(?![0-9])"

    private val KNOWN_UPI_HANDLES = setOf(
        "upi", "ybl", "ibl", "axl", "okaxis", "okhdfcbank", "okicici", "oksbi", "paytm", "apl", "yapl",
        "axisbank", "icici", "hdfcbank", "sbi", "kotak", "barodampay", "freecharge", "jupiteraxis", "slice"
    )

    private val AADHAAR_WORDS =
        words("aadhaar", "aadhar", "adhaar", "uid", "uidai", "\u0906\u0927\u093E\u0930", "\u0986\u09A7\u09BE\u09B0")
    private val CARD_WORDS =
        words("card", "debit", "credit", "visa", "mastercard", "master card", "rupay", "amex", "cc")
    private val ACCOUNT_WORDS =
        words("a/c", "ac", "acct", "account", "acc", "acc no", "khata", "bank", "\u0916\u093E\u0924\u093E")
    private val PAN_WORDS = words("pan", "pan card", "pan no")
    private val PASSPORT_WORDS = words("passport")
    private val ADDRESS_WORDS = words(
        "pin ?code", "pincode", "pin", "address", "addr", "flat", "house", "road", "rd", "street", "lane", "nagar",
        "colony", "sector", "block", "apartment", "apt", "p\\.?o", "dist", "district", "kolkata", "delhi", "mumbai"
    )

    val ALL: List<Rule> = listOf(
        // Credentials with fixed vendor prefixes. Generic "token: ..." values are in ContextualRules.
        Rule(PiiType.API_KEY, Regex("\\bsk-(?:ant-|proj-)?[A-Za-z0-9_\\-]{20,512}")) { Score(0.99) },
        Rule(PiiType.API_KEY, Regex("\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b")) { Score(0.99) },
        Rule(PiiType.API_KEY, Regex("\\bAIza[0-9A-Za-z_\\-]{35}")) { Score(0.99) },
        // Google's newer "Auth keys" (AI Studio, 2026): "AQ." then "Ab" and a long tail.
        Rule(PiiType.API_KEY, Regex("\\bAQ\\.Ab[0-9A-Za-z_\\-]{20,512}")) { Score(0.99) },
        Rule(PiiType.API_KEY, Regex("\\b(?:gh[pousr]_[A-Za-z0-9]{36,512}|github_pat_[A-Za-z0-9_]{50,512})")) {
            Score(0.99)
        },
        Rule(PiiType.API_KEY, Regex("\\bxox[abprs]-[A-Za-z0-9\\-]{10,512}")) { Score(0.99) },
        Rule(PiiType.API_KEY, Regex("\\beyJ[A-Za-z0-9_\\-]{8,512}\\.[A-Za-z0-9_\\-]{8,512}\\.[A-Za-z0-9_\\-]{8,512}")) {
            Score(0.97)
        },

        // Links, including invite links. The last character may not be closing punctuation.
        Rule(PiiType.URL, Regex("(?i)\\b(?:https?://|www\\.)[^\\s<>\"]{0,2048}[^\\s<>\".,!?;:)'\\]]")) { Score(0.98) },
        Rule(
            PiiType.URL,
            Regex(
                "(?i)(?<![@\\w.\\-])(?:[a-z0-9\\-]{1,63}\\.){1,8}" +
                    "(?:com|in|org|net|io|co|me|ly|gl|app|dev|edu|gov|info|link)" +
                    "\\b(?:/[^\\s<>\"]{0,2048}[^\\s<>\".,!?;:)'\\]])?"
            )
        ) { Score(0.9) },

        Rule(
            PiiType.EMAIL,
            Regex(
                "(?<![A-Za-z0-9._%+\\-])[A-Za-z0-9._%+\\-]{1,64}@[A-Za-z0-9\\-]{1,63}(?:\\.[A-Za-z0-9\\-]{1,63}){0,8}\\.[A-Za-z]{2,24}\\b"
            )
        ) {
            Score(0.98)
        },

        // name@handle with no ".tld": that is a UPI ID, not an email.
        Rule(
            PiiType.UPI,
            Regex("(?<![\\w.\\-])[A-Za-z0-9._\\-]{2,64}@[A-Za-z][A-Za-z0-9]{1,512}(?![\\w@\\-]|\\.[A-Za-z0-9])")
        ) { c ->
            if (c.value.substringAfter('@').lowercase() in KNOWN_UPI_HANDLES) Score(0.97) else Score(0.85)
        },

        // Indian mobiles: optional +91 / 0091 / (+91) / 0, then 10 digits starting 6-9, in 5-5 or 3-3-4 groups.
        Rule(
            PiiType.PHONE,
            Regex(
                "(?<![0-9+])(?:(?:\\+|00)?91[ \\-]?|\\(\\+?91\\)[ \\-]?|0)?" +
                    "(?:[6-9][0-9]{4}[ \\-]?[0-9]{5}|[6-9][0-9]{2}[ \\-][0-9]{3}[ \\-][0-9]{4})$NO_DIGIT_AFTER"
            )
        ) { Score(0.95) },
        // International numbers written with a leading +.
        Rule(PiiType.PHONE, Regex("(?<![0-9\\w+])\\+[0-9](?:[ \\-()]{0,2}[0-9]){7,14}$NO_DIGIT_AFTER")) { c ->
            if (c.digits.length in 8..15) Score(0.9) else null
        },
        // Landlines with an STD code: 033-2345 6789.
        Rule(
            PiiType.PHONE,
            Regex("${NO_DIGIT_BEFORE}0[0-9]{2,4}[ \\-][0-9]{3,4}[ \\-]?[0-9]{3,4}$NO_DIGIT_AFTER")
        ) { c ->
            if (c.digits.length in 10..12) Score(0.8) else null
        },

        // Aadhaar: 12 digits. Checksum or context is enough; neither means "leave it to the fallback".
        Rule(
            PiiType.AADHAAR,
            Regex("$NO_DIGIT_BEFORE[2-9][0-9]{3}[ \\-]?[0-9]{4}[ \\-]?[0-9]{4}$NO_DIGIT_AFTER")
        ) { c ->
            val valid = Checksums.verhoeff(c.digits)
            when {
                valid -> Score(0.98, setOf(PATTERN, CHECKSUM_VALID), true)
                c.near(AADHAAR_WORDS) -> Score(0.9, setOf(PATTERN, CHECKSUM_INVALID, CONTEXT_KEYWORD), false)
                else -> null
            }
        },
        Rule(PiiType.AADHAAR, Regex("(?i)(?<![x*\u2022])(?:[x*\u2022]{4}[ \\-]?){2}[0-9]{4}$NO_DIGIT_AFTER")) { c ->
            if (c.near(AADHAAR_WORDS)) Score(0.85, setOf(PATTERN, PARTIAL_IDENTIFIER, CONTEXT_KEYWORD)) else null
        },

        // Cards: 13-19 digits. Luhn or card words.
        Rule(PiiType.CARD, Regex("$NO_DIGIT_BEFORE[0-9](?:[ \\-]?[0-9]){12,18}$NO_DIGIT_AFTER")) { c ->
            val valid = Checksums.luhn(c.digits)
            when {
                valid -> Score(0.97, setOf(PATTERN, CHECKSUM_VALID), true)
                c.near(CARD_WORDS) -> Score(0.85, setOf(PATTERN, CHECKSUM_INVALID, CONTEXT_KEYWORD), false)
                else -> null
            }
        },
        // Partly hidden cards: XXXX XXXX XXXX 4821.
        Rule(PiiType.CARD, Regex("(?i)(?<![x*\u2022#])(?:[x*\u2022#]{4}[ \\-]?){2,3}[0-9]{4}$NO_DIGIT_AFTER")) { c ->
            if (c.near(CARD_WORDS)) Score(0.85, setOf(PATTERN, PARTIAL_IDENTIFIER, CONTEXT_KEYWORD)) else null
        },
        Rule(
            PiiType.CARD,
            Regex("(?i)\\b(?:ending|ends)\\s+(?:in|with)\\s+([0-9]{4})$NO_DIGIT_AFTER"),
            group = 1
        ) { c ->
            if (c.near(CARD_WORDS, before = 40)) Score(0.8, setOf(PARTIAL_IDENTIFIER, CONTEXT_KEYWORD)) else null
        },

        // Bank accounts have no fixed format: 9-18 digits next to account words.
        Rule(PiiType.BANK_ACCOUNT, Regex("$NO_DIGIT_BEFORE[0-9]{9,18}$NO_DIGIT_AFTER")) { c ->
            if (c.near(ACCOUNT_WORDS)) Score(0.88, setOf(PATTERN, CONTEXT_KEYWORD)) else null
        },
        Rule(PiiType.BANK_ACCOUNT, Regex("(?i)(?<![x*])[x*]{2,12}[0-9]{3,6}$NO_DIGIT_AFTER")) { c ->
            if (c.near(ACCOUNT_WORDS)) Score(0.8, setOf(PATTERN, PARTIAL_IDENTIFIER, CONTEXT_KEYWORD)) else null
        },

        Rule(PiiType.IFSC, Regex("\\b[A-Z]{4}0[A-Z0-9]{6}\\b")) { Score(0.95) },

        // PAN: 5 letters, 4 digits, 1 letter; the 4th letter is the holder type.
        Rule(PiiType.PAN, Regex("\\b[A-Z]{3}[ABCFGHLJPT][A-Z][0-9]{4}[A-Z]\\b")) { Score(0.95) },
        Rule(PiiType.PAN, Regex("(?i)\\b[a-z]{5}[0-9]{4}[a-z]\\b")) { c ->
            if (c.near(PAN_WORDS)) Score(0.85, setOf(PATTERN, CONTEXT_KEYWORD)) else null
        },

        Rule(PiiType.PASSPORT, Regex("(?i)\\b[A-PR-WY][1-9][0-9]{6}\\b")) { c ->
            if (c.near(PASSPORT_WORDS)) Score(0.9, setOf(PATTERN, CONTEXT_KEYWORD)) else null
        },
        // Voter ID (EPIC): 3 letters and 7 digits.
        Rule(PiiType.VOTER_ID, Regex("\\b[A-Z]{3}[0-9]{7}\\b")) { Score(0.85) },
        // Driving licence: state code, RTO code, year of issue, 7 digits.
        Rule(PiiType.DRIVING_LICENCE, Regex("\\b[A-Z]{2}[ \\-]?[0-9]{2}[ \\-]?(?:19|20)[0-9]{2}[ \\-]?[0-9]{7}\\b")) {
            Score(0.9)
        },
        // Vehicle plates: WB 02 AB 1234.
        Rule(PiiType.VEHICLE, Regex("\\b[A-Z]{2}[ \\-]?[0-9]{1,2}[ \\-]?[A-Z]{1,3}[ \\-]?[0-9]{4}\\b")) { Score(0.85) },
        // Latitude, longitude with at least 4 decimals (roughly 10 m).
        Rule(PiiType.GPS, Regex("[-+]?[0-9]{1,2}\\.[0-9]{4,512}\\s*,\\s*[-+]?[0-9]{1,3}\\.[0-9]{4,512}")) {
            Score(0.92)
        },

        // Indian PIN codes next to address words, and house or flat numbers.
        Rule(PiiType.ADDRESS, Regex("$NO_DIGIT_BEFORE[1-9][0-9]{2} ?[0-9]{3}$NO_DIGIT_AFTER")) { c ->
            if (c.near(ADDRESS_WORDS, before = 60, after = 0)) Score(0.85, setOf(PATTERN, CONTEXT_KEYWORD)) else null
        },
        Rule(
            PiiType.ADDRESS,
            Regex(
                "(?i)\\b(?:flat|house|h\\.? ?no|plot|door|apartment|apt|room)\\b\\.?\\s*(?:no\\.?\\s*)?" +
                    "([0-9]{1,6}[A-Za-z]?(?:[/\\-][0-9A-Za-z]{1,6})?)"
            ),
            group = 1
        ) { Score(0.8, setOf(PATTERN, CONTEXT_KEYWORD)) },

        // Social handles. A handle that is also a participant's name is reported by NameDetector as well.
        Rule(PiiType.HANDLE, Regex("(?<![\\w.@])@[A-Za-z0-9_.]{3,30}")) { Score(0.8) }
    )
}
