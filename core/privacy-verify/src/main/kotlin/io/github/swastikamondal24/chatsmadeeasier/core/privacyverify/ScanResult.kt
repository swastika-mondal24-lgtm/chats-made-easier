package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.PrivacyStatus

/**
 * Where the masking engine put one alias in the masked text: the scanner's
 * proof of provenance. Text that looks like an alias but has no AliasSpan is
 * not trusted (an attacker, or the person, could type "PHONE_1" and a real
 * number after it). Built in step 7 from MaskedSpan.outputStart/outputEnd.
 */
class AliasSpan(val alias: Alias, val start: Int, val end: Int) {
    init {
        require(start in 0..end) { "AliasSpan needs 0 <= start <= end" }
    }

    override fun toString(): String = "AliasSpan($alias, $start..$end)"
}

/**
 * The outcome of scanning one piece of masked text. A sealed interface is a
 * closed set of cases (like a Rust enum, or std::variant in C++): `when` over
 * it must handle every case, so a new case cannot be ignored silently.
 *
 * Only [Passed] lets a message reach an AI model.
 */
sealed interface ScanResult {
    val findings: List<PrivacyFinding>

    /** The status to store on the MaskedMessage, or null when the scan did not finish. */
    val privacyStatus: PrivacyStatus?

    /** Nothing at or above the policy's review level. [findings] may hold LOW ones for the report. */
    class Passed(override val findings: List<PrivacyFinding>) : ScanResult {
        override val privacyStatus: PrivacyStatus get() = PrivacyStatus.MASKED
        override fun toString(): String = "Passed(findings=${findings.size})"
    }

    /** A person must look before the message may reach a model. */
    class ReviewRequired(override val findings: List<PrivacyFinding>) : ScanResult {
        override val privacyStatus: PrivacyStatus get() = PrivacyStatus.REVIEW_REQUIRED
        override fun toString(): String = "ReviewRequired(findings=${findings.size})"
    }

    /**
     * Something at or above the policy's block level. The message is kept,
     * encrypted, for the person's own reading, but no model gets it until the
     * finding is masked (step 9) and the message is scanned again.
     */
    class Blocked(override val findings: List<PrivacyFinding>) : ScanResult {
        override val privacyStatus: PrivacyStatus get() = PrivacyStatus.REVIEW_REQUIRED
        override fun toString(): String = "Blocked(findings=${findings.size})"
    }

    /** The scanner itself failed. Fail-closed: treated like Blocked. [errorType] is a class name only. */
    class Failed(val sequence: Long?, val errorType: String) : ScanResult {
        override val findings: List<PrivacyFinding> get() = emptyList()
        override val privacyStatus: PrivacyStatus get() = PrivacyStatus.REVIEW_REQUIRED
        override fun toString(): String = "Failed(sequence=$sequence, errorType=$errorType)"
    }

    /** The caller cancelled. Nothing was decided; the message must not be marked MASKED. */
    data object Cancelled : ScanResult {
        override val findings: List<PrivacyFinding> get() = emptyList()
        override val privacyStatus: PrivacyStatus? get() = null
    }
}

/** Bounds that keep one scan cheap whatever the input. */
class ScanLimits(
    /** Longer texts are not scanned; they get an UNSCANNABLE finding and are blocked. */
    val maxChars: Int = 65_536,
    /** Findings kept per message; more makes the result at least ReviewRequired. */
    val maxFindings: Int = 50,
    /** How many consecutive messages the cross-message check looks across. */
    val crossMessageWindow: Int = 5
) {
    init {
        require(maxChars > 0 && maxFindings > 0 && crossMessageWindow >= 2) { "invalid ScanLimits" }
    }
}

/**
 * Turns findings into a decision. Two presets:
 * - [IMPORT]: block CRITICAL, review MEDIUM and HIGH, let LOW pass. Used when
 *   a chat is imported, where the only "model" is on the device.
 * - [OUTBOUND]: block HIGH and above, review everything else. Meant for the
 *   Phase 3 cloud gateway, where a mistake leaves the phone.
 */
class ResidualRiskPolicy(val blockAt: Severity, val reviewAt: Severity) {
    init {
        require(blockAt >= reviewAt) { "blockAt must be at least reviewAt" }
    }

    fun decide(findings: List<PrivacyFinding>, truncated: Boolean): ScanResult {
        val worst = findings.maxOfOrNull { it.severity }
        return when {
            worst != null && worst >= blockAt -> ScanResult.Blocked(findings)
            (worst != null && worst >= reviewAt) || truncated -> ScanResult.ReviewRequired(findings)
            else -> ScanResult.Passed(findings)
        }
    }

    override fun toString(): String = "ResidualRiskPolicy(blockAt=$blockAt, reviewAt=$reviewAt)"

    companion object {
        val IMPORT = ResidualRiskPolicy(blockAt = Severity.CRITICAL, reviewAt = Severity.MEDIUM)
        val OUTBOUND = ResidualRiskPolicy(blockAt = Severity.HIGH, reviewAt = Severity.LOW)
    }
}
