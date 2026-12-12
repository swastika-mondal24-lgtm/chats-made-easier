package io.github.swastikamondal24.chatsmadeeasier.core.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextPickerTest {
    @Test
    fun picksMatchingMessagesWithNeighbours() {
        val context = ContextPicker.forQuestion(Chats.PROJECT, "who makes the graphs?")
        val seqs = context.messages.map { it.sequence }
        // Message 4 and 5 mention graphs; neighbours 2..7 come with them.
        assertEquals((2L..7L).toList(), seqs)
        assertTrue(context.text.startsWith("[1] Sat 14 Mar 09:20 PERSON_2: friday 5 pm tak"))
    }

    @Test
    fun tagsInTheQuestionFindTheirMessages() {
        val seqs = ContextPicker.forQuestion(Chats.PROJECT, "what will PERSON_2 do", budget = 120)
            .messages.map { it.sequence }
        // The budget fits about one line; the newest message naming PERSON_2 wins.
        assertEquals(listOf(5L), seqs)
    }

    @Test
    fun noMatchFallsBackToTheNewestMessages() {
        val context = ContextPicker.forQuestion(Chats.PROJECT, "what happened", budget = 200)
        assertEquals(12L, context.messages.last().sequence)
        assertTrue(context.text.length <= 200)
    }

    @Test
    fun chunksCoverEveryContributionInOrder() {
        val chunks = ContextPicker.chunks(Chats.PROJECT, budget = 150)
        assertTrue(chunks.size > 2)
        assertEquals(Chats.PROJECT.map { it.sequence }, chunks.flatMap { c -> c.messages.map { it.sequence } })
        chunks.forEach { assertTrue(it.text.length <= 150 || it.messages.size == 1) }
    }

    @Test
    fun longMessagesAreCut() {
        val long = Chats.msg(1, Chats.P1, "x".repeat(2_000))
        assertTrue(ChatContext.line(1, long).length < ChatContext.MAX_MESSAGE_CHARS + 40)
    }
}
