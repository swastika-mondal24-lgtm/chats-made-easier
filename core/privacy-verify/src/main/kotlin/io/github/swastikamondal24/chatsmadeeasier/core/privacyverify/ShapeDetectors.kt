package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

/**
 * A detector made of regex rules. Each rule's [Rule.evaluate] looks at the
 * match and its surroundings and returns a [Hit], or null to drop it.
 */
internal class RegexDetector(override val id: String, private val rules: List<Rule>) : ResidualDetector {
    /** [applies] is a cheap pre-check; the regex runs only when it is true. */
    class Rule(
        val regex: Regex,
        val applies: (ScanText) -> Boolean = { true },
        val evaluate: (ScanText, MatchResult) -> Hit?
    )

    override fun detect(text: ScanText): List<Hit> = rules.flatMap { rule ->
        if (!rule.applies(text)) return@flatMap emptyList()
        rule.regex.findAll(text.folded).mapNotNull { rule.evaluate(text, it) }.toList()
    }
}

private fun MatchResult.hit(category: FindingCategory, severity: Severity, confidence: Double, reason: FindingReason) =
    Hit(category, severity, range.first, range.last + 1, confidence, reason)

/**
 * Shapes that look like identifiers, whatever words surround them. Written
 * case-insensitively where the first engine is case-sensitive (a lower-case
 * PAN such as abcpe1234f is still a PAN), and with obfuscated forms the first
 * engine does not try ("name at gmail dot com").
 */
internal object ShapeDetectors {
    private val STATES = "an|ap|ar|as|br|ch|cg|dd|dl|dn|ga|gj|hp|hr|jh|jk|ka|kl|la|ld|mh|ml|mn|mp|mz|nl|od|or|" +
        "pb|py|rj|sk|tn|tr|ts|uk|up|wb"

    private val EMAIL = Regex(
        "(?<![A-Za-z0-9._%+\\-])[A-Za-z0-9._%+\\-]{1,64}@[A-Za-z0-9\\-]{1,63}(?:\\.[A-Za-z0-9\\-]{1,63}){1,4}"
    )
    private val OBFUSCATED_EMAIL = Regex(
        "(?i)(?<![A-Za-z0-9._+\\-])[A-Za-z0-9._+\\-]{2,64}\\s{0,3}(?:\\(at\\)|\\[at\\]|\\{at\\}|\\sat\\s)\\s{0,3}" +
            "[A-Za-z0-9\\-]{2,63}\\s{0,3}(?:\\(dot\\)|\\[dot\\]|\\{dot\\}|\\sdot\\s|\\.)\\s{0,3}" +
            "(?:com|in|org|net|co|edu|ac|gov|io|me|co\\.in|ac\\.in)(?![A-Za-z])"
    )
    private val PAYMENT_HANDLE = Regex(
        "(?<![A-Za-z0-9._\\-])[A-Za-z0-9._\\-]{2,64}@[A-Za-z]{2,20}(?![A-Za-z0-9@_\\-]|\\.[A-Za-z0-9])"
    )
    private val SOCIAL_HANDLE = Regex("(?<![A-Za-z0-9_@.])@[A-Za-z][A-Za-z0-9_.]{2,29}(?![A-Za-z0-9_@])")
    private val PAN = Regex("(?i)(?<![A-Za-z0-9])[A-Z]{3}[PCHFATBLJG][A-Z][0-9]{4}[A-Z](?![A-Za-z0-9])")
    private val IFSC = Regex("(?i)(?<![A-Za-z0-9])[A-Z]{4}0[A-Z0-9]{6}(?![A-Za-z0-9])")
    private val VEHICLE = Regex(
        "(?i)(?<![A-Za-z0-9])(?:$STATES)[ \\-]?[0-9]{1,2}[ \\-]?[A-Z]{1,3}[ \\-]?[0-9]{4}(?![A-Za-z0-9])"
    )
    private val LETTER_DIGIT_ID = Regex("(?<![A-Za-z0-9])[A-Za-z]{1,4}-?[0-9]{6,14}(?![A-Za-z0-9])")
    private val KEY_PREFIX = Regex(
        "(?<![A-Za-z0-9])(?:sk-|sk_live_|rk_live_|pk_live_|ghp_|gho_|ghs_|github_pat_|glpat-|AKIA|ASIA|AIza|AQ\\.Ab|" +
            "xox[abpr]-|hf_)[A-Za-z0-9_\\-]{10,200}"
    )
    private val AT_WORDS = listOf(" at ", "(at)", "[at]", "{at}")
    private val TOKEN = Regex("(?<![A-Za-z0-9_\\-+/=])[A-Za-z0-9_\\-+/=]{16,256}(?![A-Za-z0-9_\\-+/=])")

    /** Shannon entropy in bits per character; random keys sit near log2(62) = 5.95, English words near 3. */
    internal fun entropy(s: String): Double {
        val counts = HashMap<Char, Int>()
        for (c in s) counts[c] = (counts[c] ?: 0) + 1
        return counts.values.sumOf {
            val p = it.toDouble() / s.length
            -p * Math.log(p) / Math.log(2.0)
        }
    }

    private fun tokenHit(m: MatchResult): Hit? {
        val s = m.value
        val upper = s.any { it.isUpperCase() }
        val lower = s.any { it.isLowerCase() }
        val digits = s.count { it.isDigit() }
        val classes = listOf(upper, lower, digits > 0).count { it }
        val e = entropy(s)
        return when {
            classes >= 2 && digits >= 2 && s.length >= 20 && e >= 3.5 ->
                m.hit(FindingCategory.CREDENTIAL, Severity.CRITICAL, 0.8, FindingReason.HIGH_ENTROPY_TOKEN)

            classes == 3 && digits >= 2 && e >= 3.2 ->
                m.hit(FindingCategory.CREDENTIAL, Severity.HIGH, 0.65, FindingReason.HIGH_ENTROPY_TOKEN)

            else -> null
        }
    }

    val detector = RegexDetector(
        "shapes",
        listOf(
            RegexDetector.Rule(EMAIL, {
                it.hasAt
            }) { _, m -> m.hit(FindingCategory.EMAIL, Severity.CRITICAL, 0.95, FindingReason.EMAIL_SHAPE) },
            RegexDetector.Rule(OBFUSCATED_EMAIL, { t -> AT_WORDS.any { it in t.lower } }) { _, m ->
                m.hit(FindingCategory.EMAIL, Severity.HIGH, 0.8, FindingReason.OBFUSCATED_EMAIL)
            },
            RegexDetector.Rule(PAYMENT_HANDLE, { it.hasAt }) { _, m ->
                m.hit(FindingCategory.PAYMENT, Severity.HIGH, 0.8, FindingReason.PAYMENT_HANDLE_SHAPE)
            },
            RegexDetector.Rule(SOCIAL_HANDLE, { it.hasAt }) { _, m ->
                m.hit(FindingCategory.NAME, Severity.MEDIUM, 0.6, FindingReason.SOCIAL_HANDLE)
            },
            RegexDetector.Rule(PAN, {
                it.hasDigit
            }) { _, m -> m.hit(FindingCategory.GOVERNMENT_ID, Severity.CRITICAL, 0.9, FindingReason.PAN_SHAPE) },
            RegexDetector.Rule(IFSC, { it.hasDigit }) { _, m ->
                if (m.value.substring(5).any { it.isDigit() }) {
                    m.hit(FindingCategory.BANK, Severity.MEDIUM, 0.7, FindingReason.IFSC_SHAPE)
                } else {
                    null
                }
            },
            RegexDetector.Rule(VEHICLE, {
                it.hasDigit
            }) { _, m -> m.hit(FindingCategory.GOVERNMENT_ID, Severity.MEDIUM, 0.7, FindingReason.VEHICLE_SHAPE) },
            RegexDetector.Rule(LETTER_DIGIT_ID, { it.hasDigit }) { text, m ->
                val digits = m.value.count { it.isDigit() }
                val severity = if (Context.ACCOUNT.containsMatchIn(
                        Context.before(text, m.range.first)
                    )
                ) {
                    Severity.HIGH
                } else {
                    Severity.MEDIUM
                }
                if (digits >=
                    6
                ) {
                    m.hit(FindingCategory.GOVERNMENT_ID, severity, 0.6, FindingReason.LETTER_DIGIT_ID)
                } else {
                    null
                }
            },
            RegexDetector.Rule(KEY_PREFIX, { it.hasDigit || "_" in it.folded }) { _, m ->
                m.hit(FindingCategory.CREDENTIAL, Severity.CRITICAL, 0.95, FindingReason.KNOWN_KEY_PREFIX)
            },
            RegexDetector.Rule(TOKEN, { it.hasDigit && it.folded.length >= 16 }) { _, m -> tokenHit(m) }
        )
    )
}

/**
 * Leftover context: a keyword that announces a private value, followed by a
 * value that is not one of our aliases. "password: tiger@123", "a/c no
 * 00123...", "otp hai 4821". The value must contain a digit, or, after a
 * credential word with an explicit connector (":", "=", "is", "hai"), be at
 * least 6 characters and not an everyday word.
 */
internal object ContextValueDetector : ResidualDetector {
    override val id = "context"

    private val CREDENTIAL_WORDS = setOf(
        "password", "passcode", "passwd", "pwd", "otp", "mpin", "pin", "cvv", "cvc", "secret", "api key", "apikey",
        "token", "login", "username", "user id", "userid", "wifi password", "wifi"
    )
    private val BANK_WORDS = setOf("account", "a/c", "acct", "ifsc", "card")
    private val PATTERN = Regex(
        "(?i)\\b(wifi password|password|passcode|passwd|pwd|otp|mpin|upi pin|atm pin|pin|cvv|cvc|secret|api ?key|" +
            "token|login|username|user ?id|wifi|aadhaa?r|adhaar|pan|passport|account|a/c|acct|ifsc|card|address|" +
            "flat no|house no)\\b(?:[ ]{0,2}(?:no\\.?|number|num|#|id))?[ ]{0,3}" +
            "(?:(:|=|->|=>|-)|\\b(is|was|hai|h)\\b)?[ ]{0,3}" +
            "([^\\s]{3,64})"
    )
    private val FILLER = setOf(
        "the", "my", "your", "his", "her", "our", "their", "is", "not", "kya", "already", "expired", "sent", "send",
        "received", "aaya", "aya", "nahi", "nhi", "please", "pls", "plz", "okay", "bhej", "dena", "dedo", "chahiye",
        "change", "changed", "reset", "forgot", "wrong", "correct", "number", "details", "share", "this", "that",
        "for", "and", "with", "from", "kar", "karo", "bata", "batao", "hai", "tha", "will", "was", "have", "has",
        "required", "needed", "mila", "mil", "gaya", "expire", "same", "new", "old", "game", "holder", "swipe",
        "payment", "bill", "limit", "block", "blocked", "verification", "verify", "code", "box", "manager"
    )

    /** Substrings one of which every keyword contains; a text with none of them is skipped. */
    private val HINTS = listOf(
        "pass", "pwd", "otp", "pin", "cvv", "cvc", "secret", "key", "token", "login", "user", "wifi", "aadha",
        "adhaar", "pan", "account", "a/c", "acct", "ifsc", "card", "address", "flat", "house"
    )

    override fun detect(text: ScanText): List<Hit> {
        if (HINTS.none { it in text.lower }) return emptyList()
        val hits = ArrayList<Hit>()
        for (m in PATTERN.findAll(text.folded)) {
            val keyword = m.groupValues[1].lowercase()
            val connector = m.groupValues[2] + m.groupValues[3]
            val valueGroup = m.groups[4] ?: continue
            val value = valueGroup.value.trimEnd('.', ',', '!', '?', ')', ';')
            if (value.isEmpty() || value[0] == ScanText.SENTINEL || ScanText.SENTINEL in value) continue
            if (value.lowercase() in FILLER) continue
            val hasDigit = value.any { it.isDigit() }
            val credential = CREDENTIAL_WORDS.any { keyword.startsWith(it) } || keyword.contains("pin")
            val start = valueGroup.range.first
            val end = start + value.length
            val hit = when {
                credential && hasDigit -> Hit(
                    FindingCategory.CREDENTIAL,
                    Severity.CRITICAL,
                    start,
                    end,
                    0.85,
                    FindingReason.CONTEXT_VALUE
                )

                credential && connector.isNotEmpty() && value.length >= 6 && value.any { !it.isLetter() } ->
                    Hit(FindingCategory.CREDENTIAL, Severity.CRITICAL, start, end, 0.8, FindingReason.CONTEXT_VALUE)

                credential && connector.isNotEmpty() && value.length >= 6 ->
                    Hit(FindingCategory.CREDENTIAL, Severity.HIGH, start, end, 0.6, FindingReason.CONTEXT_VALUE)

                keyword.startsWith("address") || keyword.endsWith("no") -> if (hasDigit) {
                    Hit(FindingCategory.ADDRESS, Severity.MEDIUM, start, end, 0.6, FindingReason.CONTEXT_VALUE)
                } else {
                    null
                }

                hasDigit && value.count { it.isDigit() } >= 4 ->
                    Hit(
                        if (keyword in
                            BANK_WORDS
                        ) {
                            FindingCategory.BANK
                        } else {
                            FindingCategory.GOVERNMENT_ID
                        },
                        Severity.HIGH,
                        start,
                        end,
                        0.75,
                        FindingReason.CONTEXT_VALUE
                    )

                else -> null
            }
            if (hit != null) hits += hit
        }
        return hits
    }
}

/**
 * A capitalised word right after an honorific ("Mr Banerjee", "Dr. Iyer") or
 * right before an Indian kinship suffix ("Sharma ji", "Rumpa di"): a name the
 * participant list could not know about. MEDIUM, so a person reviews it.
 */
internal object HonorificDetector : ResidualDetector {
    override val id = "honorific"

    private val AFTER_TITLE = Regex(
        "(?<![A-Za-z])(?:Mr|Mrs|Ms|Miss|Dr|Shri|Sri|Smt|Kumari|Prof|Mister|Madam)\\.?[ ]{1,2}([A-Z][a-z]{2,20})(?![A-Za-z])"
    )
    private val BEFORE_SUFFIX = Regex(
        "(?<![A-Za-z])([A-Z][a-z]{2,20})[ ]{1,2}(?:ji|da|di|bhai|bhaiya|didi|dada|uncle|aunty|auntie|sir|madam|mama|mami|kaku|jethu)(?![A-Za-z])"
    )
    private val NOT_NAMES = setOf(
        "Hello", "Hii", "Thanks", "Thank", "Okay", "Yes", "Good", "Sorry", "Please", "Bye", "Dear", "Namaste",
        "Morning", "Night", "Hey", "Haan", "Nahi", "Acha", "Achha", "Theek", "Ok", "Arre", "Arey", "Welcome",
        "Respected", "Sure", "Right", "Done", "Great", "Nice", "Congrats", "Congratulations", "Happy", "The", "Our",
        "Your", "Which", "What", "When", "Where", "How", "Why", "Who", "Shubho", "Pranam", "Jai", "Ram"
    )

    override fun detect(text: ScanText): List<Hit> {
        val hits = ArrayList<Hit>()
        for (regex in listOf(AFTER_TITLE, BEFORE_SUFFIX)) {
            for (m in regex.findAll(text.folded)) {
                val g = m.groups[1] ?: continue
                if (g.value in NOT_NAMES) continue
                hits +=
                    Hit(
                        FindingCategory.NAME,
                        Severity.MEDIUM,
                        g.range.first,
                        g.range.last + 1,
                        0.55,
                        FindingReason.HONORIFIC_NAME
                    )
            }
        }
        return hits
    }
}

/**
 * Alias-shaped text that the masking engine did not put there. Trusted aliases
 * are already sentinels in [ScanText.folded], so anything this matches is
 * untrusted: maybe the person typed it, maybe someone is trying to make a real
 * value look already masked ("PHONE_1 is 98...").
 */
internal object UntrustedPlaceholderDetector : ResidualDetector {
    override val id = "placeholder"

    private val ALIAS_SHAPE = Regex("(?<![A-Za-z0-9_])[A-Z]{2,12}_[1-9][0-9]{0,5}(?![A-Za-z0-9_])")

    override fun detect(text: ScanText): List<Hit> = if (!text.hasDigit ||
        '_' !in text.folded
    ) {
        emptyList()
    } else {
        ALIAS_SHAPE.findAll(text.folded).map {
            it.hit(FindingCategory.PLACEHOLDER, Severity.MEDIUM, 0.7, FindingReason.UNTRUSTED_PLACEHOLDER)
        }.toList()
    }
}
