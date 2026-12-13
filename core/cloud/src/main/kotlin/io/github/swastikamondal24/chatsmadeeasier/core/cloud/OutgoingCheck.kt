package io.github.swastikamondal24.chatsmadeeasier.core.cloud

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.AliasSpan
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ResidualPiiScanner
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ResidualRiskPolicy
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanLimits
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanResult

/**
 * The last check before a masked prompt leaves the phone (ADR 0024).
 *
 * The chat was masked and checked on import, but a prompt is new text: the
 * app's instructions, the chosen messages, and what the person typed (their
 * question or task, which was never masked). The independent scanner from
 * step 6 reads the whole prompt with the OUTBOUND policy, the strictest it has.
 *
 * Tags such as PERSON_2 are the masking engine's own output, so they are
 * passed to the scanner as trusted [AliasSpan]s. Anything the scanner rates
 * HIGH or worse (a phone number, an email, a card, a key) blocks the send.
 * Lower findings (for example a word that only might be a name) are allowed:
 * blocking on them would stop almost every prompt, and the person already
 * reviewed those messages on import. A scanner failure blocks (fail-closed).
 *
 * Python analogy: a pure function `check(prompt) -> int` (the number of
 * blocking findings); it never changes the text.
 */
class OutgoingCheck {
    private val scanner = ResidualPiiScanner(
        policy = ResidualRiskPolicy.OUTBOUND,
        limits = ScanLimits(maxChars = MAX_PROMPT_CHARS)
    )

    /** How many findings stop this prompt; 0 means it may be sent. */
    fun blockingFindings(prompt: String): Int {
        val spans = TAG.findAll(prompt).map { AliasSpan(Alias(it.value), it.range.first, it.range.last + 1) }.toList()
        return when (val result = scanner.scan(prompt, spans)) {
            is ScanResult.Passed, is ScanResult.ReviewRequired -> 0
            is ScanResult.Blocked -> result.findings.size.coerceAtLeast(1)
            else -> 1 // Failed or Cancelled: fail-closed
        }
    }

    companion object {
        /** Longer prompts are not sent: the scanner reports them as unscannable. */
        const val MAX_PROMPT_CHARS = 200_000

        /** A tag the masking engine issues, like PERSON_2 or URL_13. */
        internal val TAG = Regex("(?<![A-Za-z0-9_])[A-Z]+_[1-9][0-9]{0,5}(?![A-Za-z0-9_])")
    }
}

/**
 * For [SendMode.UNMASKED]: puts real names and links into the prompt, and
 * turns them back into tags in the reply, so every reader of the reply in
 * :core:assist still sees PERSON_2 and URL_3 exactly as with the on-device
 * model.
 *
 * Only values the app kept for display (names and links, ADR 0021) can be
 * restored; other tags stay tags. Longer values are replaced first, so
 * "Ravi Kumar" wins over "Ravi".
 */
class Unmasker(values: Map<Alias, String>) {
    private val byTag: Map<String, String> = values.entries
        .filter { it.value.isNotBlank() }
        .associate { it.key.value to it.value }
    private val byValue: List<Pair<String, String>> = byTag.entries
        .map { it.value to it.key }
        .sortedByDescending { it.first.length }

    /** The prompt with known tags replaced by their values. */
    fun reveal(prompt: String): String = OutgoingCheck.TAG.replace(prompt) { m -> byTag[m.value] ?: m.value }

    /** The reply with known values turned back into their tags. Names match whole words, ignoring case. */
    fun hide(reply: String): String {
        var out = reply
        for ((value, tag) in byValue) {
            val pattern =
                Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(value) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            out = pattern.replace(out, Regex.escapeReplacement(tag))
        }
        return out
    }
}
