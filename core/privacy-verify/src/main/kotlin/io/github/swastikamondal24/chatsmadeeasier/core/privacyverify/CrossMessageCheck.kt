package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

/**
 * Finds a value split across consecutive messages, which no single-message
 * check can see:
 *
 *     A: 98765
 *     A: 43210            <- together, a phone number
 *
 *     B: otp kya hai?
 *     A: 4821             <- a 4-digit message right after a credential question
 *
 * Narrowed on purpose (see ADR 0011): only messages that are nothing but a
 * short digit fragment are joined; at most [ScanLimits.crossMessageWindow]
 * messages, all from the same sender, with no other message between them.
 * Joining arbitrary text across messages would raise false alarms on every
 * chat that mentions two prices in a row.
 */
internal object CrossMessageCheck {
    const val ID = "cross-message"

    private val FRAGMENT = Regex("^[ ]{0,3}[0-9][0-9 \\-.]{0,14}[ ]{0,3}$")

    class Item(val index: Int, val senderKey: String?, val text: ScanText)

    /** Returns hits keyed by the index of the message they belong to (folded positions of that message). */
    fun check(items: List<Item>, window: Int): Map<Int, List<Hit>> {
        val out = HashMap<Int, MutableList<Hit>>()
        var i = 0
        while (i < items.size) {
            val first = items[i]
            if (fragmentDigits(first.text) == null) {
                i++
                continue
            }
            // Grow a run of fragments from the same sender.
            var j = i
            val run = ArrayList<Item>()
            while (j < items.size && run.size < window && items[j].senderKey == first.senderKey &&
                fragmentDigits(items[j].text) != null
            ) {
                run += items[j]
                j++
            }
            val joined = run.joinToString("") { fragmentDigits(it.text)!! }
            if (run.size >= 2 && joined.length >= 9) {
                val phoneLike = (joined.length == 10 && joined[0] in '6'..'9') || joined.length == 12
                val severity = if (phoneLike || joined.length in 13..19) Severity.CRITICAL else Severity.HIGH
                val category = if (phoneLike) FindingCategory.PHONE else FindingCategory.NUMBER
                for (item in run) {
                    out.getOrPut(item.index) { ArrayList() } +=
                        Hit(category, severity, 0, item.text.folded.length, 0.8, FindingReason.SPLIT_ACROSS_MESSAGES)
                }
            } else {
                // A lone short fragment right after a credential or account question, from anyone.
                for (item in run) {
                    val digits = fragmentDigits(item.text)!!
                    if (digits.length !in 4..8) continue
                    val previous = items.subList(maxOf(0, item.index - 2), item.index).map { it.text.lower }
                    val hit = when {
                        previous.any { Context.CREDENTIAL.containsMatchIn(it) } ->
                            Hit(
                                FindingCategory.CREDENTIAL,
                                Severity.CRITICAL,
                                0,
                                item.text.folded.length,
                                0.75,
                                FindingReason.SPLIT_ACROSS_MESSAGES
                            )

                        digits.length >= 6 && previous.any { Context.ACCOUNT.containsMatchIn(it) } ->
                            Hit(
                                FindingCategory.BANK,
                                Severity.HIGH,
                                0,
                                item.text.folded.length,
                                0.7,
                                FindingReason.SPLIT_ACROSS_MESSAGES
                            )

                        else -> null
                    }
                    if (hit != null) out.getOrPut(item.index) { ArrayList() } += hit
                }
            }
            i = maxOf(j, i + 1)
        }
        return out
    }

    /** The digits of a message that is only a short digit fragment (2 to 8 digits), else null. */
    private fun fragmentDigits(text: ScanText): String? {
        if (text.folded.length > 24 || !FRAGMENT.matches(text.folded)) return null
        val d = text.folded.filter { it in '0'..'9' }
        return d.takeIf { it.length in 2..8 }
    }
}
