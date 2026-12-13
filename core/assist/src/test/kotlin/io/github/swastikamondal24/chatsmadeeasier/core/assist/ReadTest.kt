package io.github.swastikamondal24.chatsmadeeasier.core.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun dedupeKeepsChangedTimesAndPeopleApart() {
        val day = Chats.PROJECT[0].dateTime
        val a = Decision(1, day, "Meet in the library at 5 pm")
        val b = Decision(2, day, "Meet at the library at 5pm.")
        val c = Decision(3, day, "Meet in the library at 6 pm")
        val d = Decision(4, day, "PERSON_2 will make the slides")
        val e = Decision(5, day, "PERSON_3 will make the slides")
        assertEquals(listOf(a, c, d, e), Read.dedupe(listOf(a, b, c, d, e)))
    }

    @Test
    fun cleanDropsThinkingMarkdownAndRepeats() {
        val raw = "<think>the user wants the date</think>\n# Answer: **Friday** [2]\nFriday [2]\nFriday [2]\n\n\nDone."
        assertEquals("Friday [2]\n\nDone.", Read.clean(raw))
        assertEquals("Haan, PERSON_2 karega", Read.clean("Jawab: Haan, PERSON_2 karega"))
        assertEquals("", Read.clean("<think>never closed"))
    }

    @Test
    fun loopingIsCaughtButListsAreNot() {
        val loop = "Okay. " + "The report is due on Friday at 5 pm, PERSON_2 said. ".repeat(6)
        assertTrue(Read.looping(loop))
        val list = (1..60).joinToString("\n") { "[$it] | neutral | 1" }
        assertFalse(Read.looping(list))
        assertFalse(Read.looping("short ".repeat(10)))
    }

    @Test
    fun moodLinesAreReadAndChecked() {
        val out = """
            [1] | sad | 2
            2. Grateful (3)
            - [3]: neutral
            [4] | furious | 3
            [5] | anxious | 2
            [40] | happy | 1
            [1] | happy | 1
        """.trimIndent()
        val labels = Read.mood(out, context).associate { it.message.sequence to (it.feeling to it.strength) }
        assertEquals(Feeling.SAD to 2, labels[1L])
        assertEquals(Feeling.GRATEFUL to 3, labels[2L])
        assertEquals(Feeling.NEUTRAL to 2, labels[3L]) // no strength written: 2
        assertFalse(4L in labels) // not one of the feelings
        assertEquals(Feeling.WORRIED to 2, labels[5L]) // a common synonym is accepted
        assertEquals(4, labels.size) // [40] is not in the batch; the second [1] is ignored
    }
}
