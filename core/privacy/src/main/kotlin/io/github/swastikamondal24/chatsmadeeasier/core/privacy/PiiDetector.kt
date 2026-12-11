package io.github.swastikamondal24.chatsmadeeasier.core.privacy

/** What every detector receives: the message in both forms, and who is in the chat. */
class DetectionInput(val text: DetectionText, val participants: ParticipantDirectory)

/**
 * One way of finding sensitive information. Detectors run independently on the
 * same input and never change the text; [ConflictResolver] decides afterwards.
 *
 * This is the extension point the review asked for: an on-device NER model can
 * later be added as one more `PiiDetector` without changing anything else.
 *
 * Python analogy: an abstract base class with one abstract method, `detect`.
 */
interface PiiDetector {
    val name: String
    val supportedTypes: Set<PiiType>

    fun detect(input: DetectionInput): List<PiiDetection>
}

/** A detector's verdict on one regex match: how sure it is, and why. */
internal class Score(
    val confidence: Double,
    val reasons: Set<DetectionReason> = setOf(DetectionReason.PATTERN),
    val checksumValid: Boolean? = null
)

/** A regex match handed to a rule's evaluate function. */
internal class Candidate(val value: String, val start: Int, val end: Int, private val text: String) {
    val digits: String by lazy { value.filter { it in '0'..'9' } }

    /** True if [words] occurs within [before] characters before or [after] characters after the match. */
    fun near(words: Regex, before: Int = 48, after: Int = 24): Boolean {
        val from = (start - before).coerceAtLeast(0)
        val to = (end + after).coerceAtMost(text.length)
        return words.containsMatchIn(text.substring(from, to))
    }
}

/**
 * A pattern plus a function that scores each match. Returning null from
 * [evaluate] means "not this type" (for example 12 digits with a bad checksum
 * and no "Aadhaar" nearby, which is left to the long-number fallback).
 */
internal class Rule(val type: PiiType, val regex: Regex, val group: Int = 0, val evaluate: (Candidate) -> Score?)

/** Runs a list of [Rule]s. Used for both structured and contextual detection. */
internal class RuleDetector(override val name: String, private val rules: List<Rule>) : PiiDetector {
    override val supportedTypes: Set<PiiType> = rules.map { it.type }.toSet()

    override fun detect(input: DetectionInput): List<PiiDetection> {
        val text = input.text.folded
        val found = ArrayList<PiiDetection>()
        for (rule in rules) {
            for (match in rule.regex.findAll(text)) {
                val range = match.groups[rule.group]?.range ?: continue
                if (range.isEmpty()) continue
                val candidate = Candidate(text.substring(range), range.first, range.last + 1, text)
                val score = rule.evaluate(candidate) ?: continue
                found += PiiDetection(
                    type = rule.type,
                    start = candidate.start,
                    end = candidate.end,
                    confidence = score.confidence,
                    detector = name,
                    checksumValid = score.checksumValid,
                    reasons = score.reasons
                )
            }
        }
        return found
    }
}

internal fun words(vararg alternatives: String): Regex =
    Regex("(?i)(?<![\\p{L}\\p{N}])(?:" + alternatives.joinToString("|") + ")(?![\\p{L}\\p{N}])")
