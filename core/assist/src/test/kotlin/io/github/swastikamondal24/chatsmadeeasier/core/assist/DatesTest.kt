package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.assist.Chats.P1
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Chats.P2
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Chats.msg
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dates read in code, and the timetable built on them. Synthetic messages only. */
class DatesTest {
    /** Thursday 19 March 2026, 10:00. */
    private val sent = LocalDateTime.of(2026, 3, 19, 10, 0)

    private fun at(text: String) = Dates.find(text, sent)

    @Test
    fun relativeWordsCountFromWhenTheMessageWasSent() {
        assertEquals(DateMention(LocalDate.of(2026, 3, 20), LocalTime.of(17, 0), false), at("kal 5 baje library"))
        assertEquals(LocalDate.of(2026, 3, 21), at("parso milte hai")!!.date)
        assertEquals(LocalDate.of(2026, 3, 19), at("aaj raat 9 baje call")!!.date)
        assertEquals(LocalTime.of(21, 0), at("aaj raat 9 baje call")!!.time)
        assertEquals(LocalDate.of(2026, 3, 23), at("submission on monday")!!.date)
        assertEquals(LocalDate.of(2026, 3, 20), at("shukravar ko viva")!!.date)
        assertTrue(at("next week sometime")!!.approximate)
    }

    @Test
    fun absoluteDatesAndTimes() {
        assertEquals(LocalDate.of(2026, 4, 15), at("fest is on 15th April")!!.date)
        assertEquals(LocalDate.of(2026, 4, 2), at("deadline april 2")!!.date)
        assertEquals(LocalDate.of(2026, 3, 25), at("exam 25/3")!!.date)
        assertEquals(LocalDate.of(2027, 1, 5), Dates.find("trip on 5 jan", LocalDateTime.of(2026, 12, 20, 9, 0))!!.date)
        assertEquals(LocalTime.of(9, 30), at("tomorrow 9:30 am")!!.time)
        assertEquals(LocalTime.of(17, 30), at("kal saade 5 baje")!!.time)
        assertEquals(LocalTime.of(8, 0), at("kal subah 8 baje")!!.time)
    }

    @Test
    fun thingsThatAreNotDates() {
        assertNull(at("I got 10 marks"))
        assertNull(at("it takes 1-2 hours"))
        assertNull(at("I am coming"))
        // A time alone is a guess: later today if still ahead.
        val guess = at("5 baje aa jana")!!
        assertTrue(guess.approximate)
        assertEquals(sent.toLocalDate(), guess.date)
    }

    private val plans = listOf(
        msg(1, P1, "exam schedule: maths on 23/3 at 10 am", minutes = 0),
        msg(2, P2, "physics exam 25/3 10 am", minutes = 10),
        msg(3, P1, "project review 23/3 10:30", minutes = 20),
        msg(4, P2, "canteen chalein?", minutes = 30),
        msg(5, P1, "old reunion was on 1/3", minutes = 40)
    )

    @Test
    fun withoutAModelRowsComeStraightFromTheChatSortedWithClashesAndPastMarked() = runBlocking {
        val table = Assistant(null).timetable(plans, "timetable", Chats.NAMES, today = LocalDate.of(2026, 3, 20))
        assertTrue(table.fromChat)
        assertEquals(listOf(5L, 1L, 3L, 2L), table.slots.map { it.source })
        assertTrue(table.slots.first().past)
        assertTrue(table.slots[1].clash && table.slots[2].clash)
        assertFalse(table.slots[3].clash)
        assertEquals(LocalTime.of(10, 0), table.slots[1].start)
    }

    @Test
    fun aTopicKeepsOnlyItsPlansAndTheModelGetsWorkedOutDates() = runBlocking {
        val prompts = ArrayList<String>()
        val model = TextGenerator { prompt, _, _ ->
            prompts += prompt
            "Mon 23 Mar | 10:00 | Maths exam | - | [1]\nWed 25 Mar | 10:00 | Physics exam | - | [2]\nbad line"
        }
        val table = Assistant(model).timetable(plans, "exam timetable", Chats.NAMES, today = LocalDate.of(2026, 3, 20))
        val prompt = prompts.single()
        assertTrue(prompt.contains("= Mon 23 Mar 2026 10:00"))
        assertFalse(prompt.contains("= Mon 23 Mar 2026 10:30")) // the project review is not an exam
        assertEquals(2, table.slots.size)
        assertEquals(LocalDate.of(2026, 3, 25), table.slots[1].date)
        assertEquals(2L, table.slots[1].source)
    }
}
