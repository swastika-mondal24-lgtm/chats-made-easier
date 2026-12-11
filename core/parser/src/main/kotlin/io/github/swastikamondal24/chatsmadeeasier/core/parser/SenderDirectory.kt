package io.github.swastikamondal24.chatsmadeeasier.core.parser

/**
 * Splits "Sender: text" when the sender's own name may contain ": ".
 *
 * WhatsApp does not escape the separator, so "Dr: Rao: hello" could be sender
 * "Dr" saying "Rao: hello" or sender "Dr: Rao" saying "hello". We learn from the
 * whole file in the first pass: every prefix that ends at a ": " is counted. At
 * split time we pick the prefix seen most often, preferring the longer one on a
 * tie, but a longer prefix needs at least two sightings. A one-off "Asha: note: x"
 * therefore stays sender "Asha".
 *
 * Python analogy: a `collections.Counter` of candidate names, filled in pass 1
 * and read in pass 2.
 */
internal class SenderDirectory {
    private val counts = HashMap<String, Int>()

    fun learn(rest: String) {
        for (prefix in prefixes(rest)) counts[prefix] = (counts[prefix] ?: 0) + 1
    }

    fun timesSeen(name: String): Int = counts[name] ?: 0

    /** Returns (sender, text), or null if [rest] has no ": " and so no sender. */
    fun split(rest: String): Pair<String, String>? {
        val candidates = prefixes(rest)
        if (candidates.isEmpty()) return null
        var best = candidates.first()
        var bestCount = timesSeen(best)
        for (prefix in candidates.drop(1)) {
            val count = timesSeen(prefix)
            if (count >= 2 && count >= bestCount) {
                best = prefix
                bestCount = count
            }
        }
        return best to rest.substring(best.length + SEPARATOR.length)
    }

    private fun prefixes(rest: String): List<String> {
        val result = ArrayList<String>(MAX_PREFIXES)
        var from = 0
        while (result.size < MAX_PREFIXES) {
            val at = rest.indexOf(SEPARATOR, from)
            if (at < 0 || at > MAX_NAME_CHARS) break
            val name = rest.substring(0, at)
            if (name.isNotBlank()) result.add(name)
            from = at + SEPARATOR.length
        }
        return result
    }

    private companion object {
        const val SEPARATOR = ": "
        const val MAX_PREFIXES = 3
        const val MAX_NAME_CHARS = 100
    }
}
