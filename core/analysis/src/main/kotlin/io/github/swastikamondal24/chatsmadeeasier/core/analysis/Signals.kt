package io.github.swastikamondal24.chatsmadeeasier.core.analysis

/**
 * Step 11 (review): deterministic "something to look at" signals in masked text.
 *
 * These are candidates, not facts. "Rs 500" is an amount mentioned, not a
 * payment; "14 Dec" is a date mentioned, not a deadline; a "?" is a question
 * asked, not one left unanswered. Telling those apart needs context: that is
 * the on-device model's job in Phase 2 (ADR 0017). The screens say "mentioned".
 *
 * Regexes are compiled once (Python: module-level `re.compile`).
 */
object Signals {
    private const val MONTH =
        "(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|" +
            "sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"

    /** Currency first (Rs 500, \u20B91,200, $20, INR 5k) or after (500 rs, 500/-, 2 lakh rupees). */
    private val MONEY = Regex(
        "(?i)(?:(?:\u20B9|\\brs\\.?|\\binr|\\$|\u20AC|\u00A3)\\s?\\d[\\d,]*(?:\\.\\d+)?" +
            "|\\b\\d[\\d,]*(?:\\.\\d+)?\\s?(?:k\\s)?(?:rs\\b|rupees?\\b|inr\\b|/-))"
    )

    /**
     * Explicit dates and times: 14/12, 14/12/2026, 14-12-26, 14 Dec, 14th of December,
     * Dec 14, 6 pm, 6:30pm, 18:30, and the words tomorrow, tonight and the weekday names.
     * A bare "3/4" with no year is accepted only with "/" and a valid day and month.
     */
    private val DATE = Regex(
        "(?i)\\b(?:(?:0?[1-9]|[12]\\d|3[01])[/.-](?:0?[1-9]|1[0-2])[/.-](?:\\d{4}|\\d{2})" +
            "|(?:0?[1-9]|[12]\\d|3[01])/(?:0?[1-9]|1[0-2])" +
            "|(?:0?[1-9]|[12]\\d|3[01])(?:st|nd|rd|th)?\\s+(?:of\\s+)?$MONTH" +
            "|$MONTH\\s+(?:0?[1-9]|[12]\\d|3[01])(?:st|nd|rd|th)?" +
            "|(?:1[0-2]|0?[1-9])(?::[0-5]\\d)?\\s?[ap]\\.?m\\.?" +
            "|(?:[01]?\\d|2[0-3]):[0-5]\\d" +
            "|tomorrow|tonight|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b"
    )

    fun hasLink(text: String): Boolean = Text.tags(text).any { it.startsWith("URL_") }

    fun isQuestion(text: String): Boolean = '?' in text

    /** An amount of money, or an `AMOUNT_` tag when a custom policy masked amounts. */
    fun hasMoney(text: String): Boolean =
        MONEY.containsMatchIn(text) || Text.tags(text).any { it.startsWith("AMOUNT_") }

    fun hasDate(text: String): Boolean = DATE.containsMatchIn(Text.withoutTags(text) {})

    /** The text names [tag] (a member's tag, for example `PERSON_2`) as a whole tag, not inside `PERSON_21`. */
    fun mentions(text: String, tag: String): Boolean = tag in Text.tags(text)
}
