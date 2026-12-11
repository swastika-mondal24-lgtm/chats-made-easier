package io.github.swastikamondal24.chatsmadeeasier.core.privacy

/**
 * Which categories are masked. [STANDARD] is the default. [custom] lets the user
 * hide more (for example salaries) or show some optional categories (for example
 * vehicle numbers), but never switch off an ESSENTIAL category: the constructor
 * refuses such a policy, so the rule cannot be bypassed by a bug elsewhere.
 *
 * A "strict" mode that also hides places and organisations needs entity
 * recognition we do not have yet; it is not offered rather than offered weakly.
 */
class PrivacyPolicy private constructor(val masked: Set<PiiType>) {
    init {
        val missing = ESSENTIAL - masked
        require(missing.isEmpty()) { "essential categories cannot be disabled: $missing" }
    }

    fun masks(type: PiiType): Boolean = type in masked

    override fun equals(other: Any?): Boolean = other is PrivacyPolicy && other.masked == masked

    override fun hashCode(): Int = masked.hashCode()

    override fun toString(): String = "PrivacyPolicy(masked=$masked)"

    companion object {
        private val ESSENTIAL: Set<PiiType> = PiiType.entries.filter { it.protection == Protection.ESSENTIAL }.toSet()

        val STANDARD = PrivacyPolicy(PiiType.entries.filter { it.protection != Protection.DEFAULT_OFF }.toSet())

        /**
         * @param alsoMask DEFAULT_OFF categories to mask too.
         * @param show DEFAULT_ON categories to leave visible. ESSENTIAL ones here are an error.
         */
        fun custom(alsoMask: Set<PiiType> = emptySet(), show: Set<PiiType> = emptySet()): PrivacyPolicy {
            require(show.none { it.protection == Protection.ESSENTIAL }) { "essential categories cannot be shown" }
            return PrivacyPolicy(STANDARD.masked + alsoMask - show)
        }
    }
}
