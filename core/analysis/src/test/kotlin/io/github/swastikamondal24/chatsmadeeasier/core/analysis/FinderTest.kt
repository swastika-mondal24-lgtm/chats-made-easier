package io.github.swastikamondal24.chatsmadeeasier.core.analysis

import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportPipeline
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportResult
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Step 11 review: search, filters, periods and the "found" signals, on synthetic chats. */
class FinderTest {
    private fun import(text: String): AnalysisInput {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val source = object : ImportSource {
            override val reopenable = true

            override fun open(): InputStream = ByteArrayInputStream(bytes)
        }
        val result = ImportPipeline().run(source)
        check(result is ImportResult.Ready) { "expected Ready, got $result" }
        return AnalysisInput.of(result.conversation)
    }

    private fun line(day: Int, time: String, sender: String, text: String) =
        "%02d/04/2026, %s - %s: %s\n".format(day, time, sender, text)

    private val chat = buildString {
        append(line(13, "09:00", "Asha Rao", "Registration form closes tomorrow"))
        append(line(13, "09:05", "Ravi Kumar", "Registration fee is Rs 500 per participant"))
        append(line(14, "10:00", "Asha Rao", "<Media omitted>"))
        append(line(22, "18:00", "Ravi Kumar", "Asha Rao can you book the lab report slot?"))
        append(line(24, "20:00", "Asha Rao", "Meeting on 14 Dec at 6 pm, link https://example.org/meet"))
        append(line(24, "20:30", "Ravi Kumar", "lab report done, \u20B91,200 spent"))
    }

    private val input = import(chat)
    private val messages = input.messages
    private val asha: Alias = messages.first().senderAlias!!
    private val ravi: Alias = messages[1].senderAlias!!

    private fun texts(q: FindQuery, names: Map<Alias, String> = emptyMap()) =
        ChatFinder.find(messages, q, names).matches.map { it.sequence }

    @Test fun wordsMustAllMatchAndPhrasesAreExact() {
        assertEquals(listOf(1L, 0L), texts(FindQuery("registr")))
        assertEquals(listOf(1L), texts(FindQuery("registration fee")))
        assertEquals(listOf(5L, 3L), texts(FindQuery("\"lab report\"")))
        assertEquals(emptyList<Long>(), texts(FindQuery("\"report lab\"")))
        assertEquals(listOf(0L, 1L, 2L, 3L, 4L, 5L).reversed(), texts(FindQuery("")))
    }

    @Test fun aMembersNameFindsTheirTagInTheText() {
        // "Asha Rao" in Ravi's question was masked to Asha's tag.
        assertFalse(messages[3].maskedText.contains("Asha"))
        assertEquals(listOf(3L), texts(FindQuery("asha"), mapOf(asha to "Asha Rao", ravi to "Ravi Kumar")))
    }

    @Test fun filtersBySenderKindAndPeriod() {
        assertEquals(listOf(5L, 3L, 1L), texts(FindQuery(sender = ravi)))
        assertEquals(listOf(2L), texts(FindQuery(filter = FindFilter.MEDIA)))
        assertEquals(listOf(4L), texts(FindQuery(filter = FindFilter.LINKS)))
        assertEquals(listOf(3L), texts(FindQuery(filter = FindFilter.QUESTIONS)))
        assertEquals(listOf(5L, 1L), texts(FindQuery(filter = FindFilter.MONEY)))
        assertEquals(listOf(4L, 0L), texts(FindQuery(filter = FindFilter.DATES)))
        // Last 7 days, counted back from the last message (24 April 20:30).
        assertEquals(listOf(5L, 4L, 3L), texts(FindQuery(period = Period.WEEK)))
        assertEquals(listOf(5L, 4L), texts(FindQuery(period = Period.DAY)))
    }

    @Test fun mentionsNeedToKnowWhoIAm() {
        assertEquals(emptyList<Long>(), texts(FindQuery(filter = FindFilter.MENTIONS)))
        assertEquals(listOf(3L), texts(FindQuery(filter = FindFilter.MENTIONS, me = asha)))
        assertEquals(emptyList<Long>(), texts(FindQuery(filter = FindFilter.MENTIONS, me = ravi)))
    }

    @Test fun foundCountsFollowThePeriod() {
        val all = ChatFinder.found(messages, Period.ALL, me = null)
        assertEquals(Found(links = 1, media = 1, questions = 1, money = 2, dates = 2, mentions = null), all)
        val week = ChatFinder.found(messages, Period.WEEK, me = asha)
        assertEquals(Found(links = 1, media = 0, questions = 1, money = 1, dates = 1, mentions = 1), week)
        assertEquals(3, input.within(Period.WEEK).messages.size)
        assertNull(Period.ALL.since(null))
    }

    @Test fun signalsAreConservative() {
        assertTrue(Signals.hasMoney("costs Rs. 1,500"))
        assertTrue(Signals.hasMoney("500/- each"))
        assertTrue(Signals.hasMoney("\$20 for the domain"))
        assertTrue(Signals.hasMoney("paid AMOUNT_1 already"))
        assertFalse(Signals.hasMoney("500 people came"))
        assertTrue(Signals.hasDate("submit by 14/12"))
        assertTrue(Signals.hasDate("on Dec 14th"))
        assertTrue(Signals.hasDate("at 18:30"))
        assertTrue(Signals.hasDate("by friday"))
        assertFalse(Signals.hasDate("score was 3-1"))
        // A day/month that cannot be a date is not one (1/2 alone would be 1 February, and is).
        assertFalse(Signals.hasDate("ratio 13/14 and 2/15"))
        assertTrue(Signals.mentions("ask PERSON_2", "PERSON_2"))
        assertFalse(Signals.mentions("ask PERSON_21", "PERSON_2"))
        assertEquals(listOf("lab report", "exam", "friday"), ChatFinder.terms("exam \"lab report\" friday"))
    }
}
