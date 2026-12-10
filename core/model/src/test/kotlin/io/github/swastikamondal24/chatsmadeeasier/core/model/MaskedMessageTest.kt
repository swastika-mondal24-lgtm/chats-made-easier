package io.github.swastikamondal24.chatsmadeeasier.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskedMessageTest {
    @Test
    fun onlyMaskedStatusIsEligibleForAi() {
        assertTrue(TestData.masked(privacyStatus = PrivacyStatus.MASKED).isEligibleForAi)
        assertFalse(TestData.masked(privacyStatus = PrivacyStatus.REVIEW_REQUIRED).isEligibleForAi)
    }

    @Test
    fun peoplesMessagesRequireASenderAlias() {
        assertThrows(IllegalArgumentException::class.java) { TestData.masked(senderAlias = null) }
    }

    @Test
    fun systemEventsMayHaveNoAlias() {
        TestData.masked(kind = MessageKind.MEMBER_LEFT, senderAlias = null)
    }

    @Test
    fun parserVersionStartsAtOne() {
        assertThrows(IllegalArgumentException::class.java) { TestData.masked(parserVersion = 0) }
    }

    @Test
    fun sharedInvariantsApply() {
        assertThrows(IllegalArgumentException::class.java) { TestData.masked(sequence = -1) }
        assertThrows(IllegalArgumentException::class.java) { TestData.masked(sourceLines = 0..0) }
    }

    @Test
    fun toStringLeavesOutTheText() {
        val printed = TestData.masked().toString()
        assertFalse(printed.contains("hall"))
        assertTrue(printed.contains("PERSON_1"))
    }
}
