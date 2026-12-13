package io.github.swastikamondal24.chatsmadeeasier.core.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadTest {
    private val context = ChatContext(Chats.PROJECT.take(6))

    @Test
    fun decisionsKeepOnlyNumbersFromThePrompt() {
        val out = """
            [5] | PERSON_3 makes the graphs, PERSON_2 the tables
            - [2]: Report due Friday 5 pm
            [57] | Invented decision
            NONE
            [3] | ok
        """.trimIndent()
        val decisions = Read.decisions(out, context)
        assertEquals(listOf(5L, 2L), decisions.map { it.sequence })
        assertEquals("Report due Friday 5 pm", decisions[1].text)
    }

    @Test
    fun citationsPointingNowhereAreRemoved() {
        val text = "Due Friday [2], graphs by PERSON_3 [5][40]."
        assertEquals("Due Friday [2], graphs by PERSON_3 [5].", Read.withoutBadCitations(text, context))
        assertEquals(listOf(2, 5), Read.citations(text, context).map { it.first })
    }

    @Test
    fun repliesAcceptCommonNumberings() {
        assertEquals(listOf("Haan, kar dunga", "Ok!", "Done"), Read.replies("1. Haan, kar dunga\n2) \"Ok!\"\n- Done\n"))
        assertEquals(listOf("Just text"), Read.replies("Just text"))
    }

    @Test
    fun timetableRowsHeadersAndSuggestions() {
        val out = """
            day or date | time | what | who
            |---|---|---|---|
            Thu 19 Mar | 4 pm | Meet in library | all
            Fri 20 Mar | 5 pm | Submit report |
            Sat 21 Mar | 10 am | Revise chapter 3 | PERSON_2 (suggested)
            not a row
        """.trimIndent()
        val t = Read.timetable(out)
        assertEquals(3, t.slots.size)
        assertEquals("-", t.slots[1].who)
        assertTrue(t.slots[2].suggested)
        assertEquals("PERSON_2", t.slots[2].who)
    }

    @Test
    fun dedupeIgnoresCaseAndPunctuation() {
        val a = Decision(1, Chats.PROJECT[0].dateTime, "Meet at 4 on Thursday.")
        val b = Decision(9, Chats.PROJECT[0].dateTime, "meet at 4 on thursday")
        assertEquals(listOf(a), Read.dedupe(listOf(a, b)))
    }
}
