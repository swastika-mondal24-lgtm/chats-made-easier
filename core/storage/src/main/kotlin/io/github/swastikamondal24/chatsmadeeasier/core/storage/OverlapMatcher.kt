package io.github.swastikamondal24.chatsmadeeasier.core.storage

/**
 * Decides how a new export of a saved chat relates to what is stored, using
 * only the ordered list of message digests on each side. Pure Kotlin.
 *
 * WhatsApp exports carry no message ids, and the same person can send "Yes"
 * twice in one minute, so a digest is NOT an identity. Matching is therefore
 * by aligned runs: the stored chat's last messages must line up, one for one
 * and in order, with a stretch of the new export.
 *
 * ```
 * stored    A B C D E                stored   A B C D E
 * incoming  A B C D E F G -> Append(F G)   incoming     C D E F G -> Append(F G)
 * incoming  A B           -> NothingNew    incoming   X B C D E F -> Uncertain (earlier part differs)
 * ```
 *
 * A short overlap (fewer than [MIN_CONFIDENT_OVERLAP] messages) or two equally
 * good alignments is [Plan.Uncertain]: the person decides (replace, or keep
 * the new export as a separate chat). Nothing is ever deleted or merged on a guess.
 */
internal object OverlapMatcher {
    const val MIN_CONFIDENT_OVERLAP = 3

    /** Above this many candidate positions (a chat of identical messages), give up rather than spend quadratic time. */
    private const val MAX_CANDIDATES = 2_000

    sealed interface Plan {
        /** Store the incoming messages from index [firstNew] on, after the stored ones. [matched] messages lined up. */
        data class Append(val firstNew: Int, val matched: Int) : Plan

        /** The new export is entirely inside the stored chat (same or older export). */
        data class NothingNew(val matched: Int) : Plan

        /** No reliable alignment; the person must choose. */
        data class Uncertain(val reason: Reason) : Plan
    }

    enum class Reason {
        /** The stored chat's end was not found in the new export. */
        NO_OVERLAP,

        /** Only a few messages line up; they could be coincidence. */
        SHORT_OVERLAP,

        /** The stored messages line up in more than one place. */
        AMBIGUOUS,

        /** The new export has messages before the stored chat's start, or a differing earlier part. */
        EARLIER_MESSAGES_DIFFER,

        /** Too many identical messages to align safely. */
        TOO_REPETITIVE
    }

    fun plan(stored: List<ByteArray>, incoming: List<ByteArray>): Plan {
        if (stored.isEmpty()) return Plan.Append(0, 0)
        if (incoming.isEmpty()) return Plan.NothingNew(0)
        val n = stored.size
        val last = stored[n - 1]

        // Candidate positions in the new export where the stored chat's last message could be.
        val candidates = incoming.indices.filter { incoming[it].contentEquals(last) }
        if (candidates.size > MAX_CANDIDATES) return Plan.Uncertain(Reason.TOO_REPETITIVE)

        // For each, how far back the two sequences agree.
        var best = -1
        var bestOverlap = 0
        var ties = 0
        for (j in candidates) {
            var k = 0
            while (k <= j && k < n && incoming[j - k].contentEquals(stored[n - 1 - k])) k++
            // A valid alignment reaches the start of one of the two sequences.
            val reachesStart = k == n || k == j + 1
            if (!reachesStart) continue
            when {
                k > bestOverlap -> {
                    best = j
                    bestOverlap = k
                    ties = 0
                }

                k == bestOverlap -> ties++
            }
        }

        if (best >= 0) {
            val incomingHasEarlier = bestOverlap == n && best - n + 1 > 0
            return when {
                ties > 0 -> Plan.Uncertain(Reason.AMBIGUOUS)
                incomingHasEarlier -> Plan.Uncertain(Reason.EARLIER_MESSAGES_DIFFER)
                bestOverlap < minOf(MIN_CONFIDENT_OVERLAP, n) -> Plan.Uncertain(Reason.SHORT_OVERLAP)
                best == incoming.size - 1 && bestOverlap == incoming.size -> Plan.NothingNew(bestOverlap)
                else -> Plan.Append(best + 1, bestOverlap)
            }
        }

        // The stored end is not in the new export: is the new export an older piece of the stored chat?
        if (containsRun(stored, incoming)) return Plan.NothingNew(incoming.size)
        return Plan.Uncertain(if (candidates.isEmpty()) Reason.NO_OVERLAP else Reason.EARLIER_MESSAGES_DIFFER)
    }

    /** True if [run] appears in [sequence] as one contiguous stretch. */
    private fun containsRun(sequence: List<ByteArray>, run: List<ByteArray>): Boolean {
        if (run.size > sequence.size) return false
        var starts = 0
        for (i in 0..sequence.size - run.size) {
            if (!sequence[i].contentEquals(run[0])) continue
            if (++starts > MAX_CANDIDATES) return false
            var k = 1
            while (k < run.size && sequence[i + k].contentEquals(run[k])) k++
            if (k == run.size) return true
        }
        return false
    }
}
