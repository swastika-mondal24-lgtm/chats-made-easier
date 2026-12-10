package io.github.swastikamondal24.chatsmadeeasier.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RawMessageTest {
    @Test
    fun validMessageIsCreated() {
        val message = TestData.raw(sequence = 5, sourceLines = 10..12)
        assertEquals(5L, message.sequence)
        assertEquals(10..12, message.sourceLines)
    }

    @Test
    fun toStringNeverContainsSenderOrText() {
        val message = TestData.raw(sender = "Asha Verma", text = "Meet at Riya's flat")
        val printed = message.toString()
        assertFalse(printed.contains("Asha"))
        assertFalse(printed.contains("Riya"))
        assertTrue(printed.contains("<redacted 19 chars>"))
    }

    @Test
    fun peoplesMessagesRequireASender() {
        for (kind in listOf(MessageKind.TEXT, MessageKind.MEDIA_OMITTED, MessageKind.DELETED)) {
            assertThrows("$kind without sender", IllegalArgumentException::class.java) {
                TestData.raw(kind = kind, sender = null)
            }
        }
    }

    @Test
    fun systemEventsMayHaveNoSender() {
        val joined = TestData.raw(kind = MessageKind.MEMBER_JOINED, sender = null, text = "joined")
        assertEquals(null, joined.sender)
    }

    @Test
    fun blankSenderIsRejectedEvenForSystemEvents() {
        assertThrows(IllegalArgumentException::class.java) {
            TestData.raw(kind = MessageKind.GROUP_UPDATE, sender = "  ")
        }
    }

    @Test
    fun sequenceStartsAtZero() {
        TestData.raw(sequence = 0)
        assertThrows(IllegalArgumentException::class.java) { TestData.raw(sequence = -1) }
    }

    @Test
    fun sourceLinesStartAtOneAndAreNotEmpty() {
        TestData.raw(sourceLines = 1..1)
        assertThrows(IllegalArgumentException::class.java) { TestData.raw(sourceLines = 0..1) }
        assertThrows(IllegalArgumentException::class.java) { TestData.raw(sourceLines = 5..4) }
    }

    @Test
    fun emptyTextIsAllowed() {
        // A header with nothing after it, for example a message that was only an emoji the export dropped.
        assertEquals("", TestData.raw(text = "").text)
    }
}
