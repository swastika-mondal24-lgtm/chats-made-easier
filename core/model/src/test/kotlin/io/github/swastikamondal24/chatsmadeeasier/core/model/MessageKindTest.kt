package io.github.swastikamondal24.chatsmadeeasier.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageKindTest {
    @Test
    fun onlyPeoplesMessagesCountAsContributions() {
        val contributions = MessageKind.entries.filter { it.countsAsContribution }.toSet()
        assertEquals(setOf(MessageKind.TEXT, MessageKind.MEDIA_OMITTED, MessageKind.DELETED), contributions)
    }

    @Test
    fun onlyTextIsAnalysable() {
        assertEquals(listOf(MessageKind.TEXT), MessageKind.entries.filter { it.hasAnalysableText })
    }

    @Test
    fun everyContributionRequiresASender() {
        for (kind in MessageKind.entries.filter { it.countsAsContribution }) {
            assertEquals("$kind", true, kind.requiresSender)
        }
    }
}
