package io.github.swastikamondal24.chatsmadeeasier.core.privacy

/** A final masking decision: one span, one type, one identity key. Positions are in folded text. */
internal class ResolvedSpan(
    val type: PiiType,
    val start: Int,
    val end: Int,
    val key: String,
    val confidence: Double,
    val reasons: Set<DetectionReason>
)

/**
 * Decides what to mask when detectors disagree. All detectors have already run on
 * the same, unmodified text; nothing has been replaced yet. That avoids the
 * classic bug where a name inside a UPI ID is replaced first, leaving a broken,
 * half-masked ID with the rest of the identifier still visible.
 *
 * Algorithm: sort by start and group detections that overlap (directly or through
 * a chain) into clusters. Each cluster becomes **one** masked span that covers the
 * whole cluster, so no fragment of any candidate is left visible. Its type is the
 * cluster's best detection by rank (specificity and sensitivity), then confidence,
 * then length.
 *
 * Why not just keep the best detection and drop the rest? If the best one covers
 * only part of a longer candidate, the uncovered part would leak.
 */
internal object ConflictResolver {
    private val BEST_FIRST = compareByDescending<PiiDetection> { it.type.rank }
        .thenByDescending { it.confidence }
        .thenByDescending { it.length }

    fun resolve(detections: List<PiiDetection>, folded: String): List<ResolvedSpan> {
        if (detections.isEmpty()) return emptyList()
        // "@rahul": keep the mention sign visible when the handle is just a participant's name.
        val names = detections.filter { it.type == PiiType.PERSON }
        val sorted = detections.filterNot { d ->
            d.type == PiiType.HANDLE && names.any { it.start == d.start + 1 && it.end == d.end }
        }.sortedBy { it.start }
        val result = ArrayList<ResolvedSpan>()
        var cluster = ArrayList<PiiDetection>()
        var clusterEnd = -1
        for (d in sorted) {
            if (cluster.isNotEmpty() && d.start >= clusterEnd) {
                result += merge(cluster, folded)
                cluster = ArrayList()
            }
            cluster += d
            clusterEnd = maxOf(clusterEnd, d.end)
        }
        result += merge(cluster, folded)
        return result
    }

    private fun merge(cluster: List<PiiDetection>, folded: String): ResolvedSpan {
        val best = cluster.minWith(BEST_FIRST)
        val start = cluster.minOf { it.start }
        val end = cluster.maxOf { it.end }
        // A known identity (a participant) keeps its key even if the span grew; otherwise derive it from the text.
        val key = best.identityKey ?: Canonicalizer.key(best.type, folded.substring(start, end))
        return ResolvedSpan(best.type, start, end, key, best.confidence, cluster.flatMapTo(HashSet()) { it.reasons })
    }
}
