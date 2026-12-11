package io.github.swastikamondal24.chatsmadeeasier.core.model

import java.time.Instant
import org.junit.Assert.assertThrows
import org.junit.Test

class ConversationTest {
    private fun conversation(title: String = "Chat with PERSON_1", messages: Int = 10, participants: Int = 2) =
        Conversation(TestData.chatId, title, Instant.EPOCH, StorageMode.SAVED, messages, participants)

    @Test
    fun validConversationIsCreated() {
        conversation()
    }

    @Test
    fun titleMustNotBeBlank() {
        assertThrows(IllegalArgumentException::class.java) { conversation(title = " ") }
    }

    @Test
    fun countsCannotBeNegative() {
        assertThrows(IllegalArgumentException::class.java) { conversation(messages = -1) }
        assertThrows(IllegalArgumentException::class.java) { conversation(participants = -1) }
    }
}
