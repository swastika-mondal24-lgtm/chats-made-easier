package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.privacy.PiiType
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.TagMap
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.KnownValues

/**
 * The one place the two privacy modules meet: turns the engine's tag map and
 * the sender list into the scanner's [KnownValues]. The scanner never sees the
 * tag map itself (ADR 0011).
 */
internal object KnownValuesAdapter {
    fun build(tagMap: TagMap, senders: Collection<String>): KnownValues {
        val b = KnownValues.Builder()
        senders.forEach { b.addName(it) }
        for (entry in tagMap.entries.values) {
            when (entry.type) {
                PiiType.PERSON -> b.addName(entry.display)

                PiiType.EMAIL, PiiType.UPI, PiiType.HANDLE, PiiType.URL, PiiType.API_KEY, PiiType.SECRET -> b.addText(
                    entry.display
                )

                else -> if (entry.display.count { it.isDigit() } >= 6) b.addNumber(entry.display)
            }
        }
        return b.build()
    }
}
