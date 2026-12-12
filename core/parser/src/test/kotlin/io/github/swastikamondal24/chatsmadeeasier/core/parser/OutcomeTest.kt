package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrderSource
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The non-success outcomes, and the date-order question and answer. */
class OutcomeTest {
    private fun unsupported(name: String): UnsupportedReason {
        val (outcome, messages) = ParserTestSupport.parseFixture(name)
        assertTrue("nothing reaches the sink when parsing fails", messages.isEmpty())
        return (outcome as ParseOutcome.Unsupported).reason
    }

    @Test
    fun emptyFile() {
        assertEquals(UnsupportedReason.EMPTY_FILE, unsupported("synthetic_empty.txt"))
        assertEquals(
            UnsupportedReason.EMPTY_FILE,
            (ParserTestSupport.parseText("\n  \n").outcome as ParseOutcome.Unsupported).reason
        )
    }

    @Test
    fun notAnExport() =
        assertEquals(UnsupportedReason.NOT_A_WHATSAPP_EXPORT, unsupported("synthetic_not_an_export.txt"))

    @Test
    fun yearFirst() = assertEquals(UnsupportedReason.YEAR_FIRST_DATES, unsupported("synthetic_year_first.txt"))

    @Test
    fun conflictingDates() =
        assertEquals(UnsupportedReason.CONFLICTING_DATE_ORDER, unsupported("synthetic_conflicting_dates.txt"))

    @Test
    fun ambiguousDatesAskTheUserWithBothReadings() {
        val (outcome, messages) = ParserTestSupport.parseFixture("synthetic_ambiguous_dates.txt")
        assertTrue(messages.isEmpty())
        val preview = (outcome as ParseOutcome.NeedsDateOrder).preview
        assertEquals(
            DateSpan(LocalDateTime.of(2026, 4, 3, 10, 0), LocalDateTime.of(2026, 6, 5, 11, 0)),
            preview.dayFirst
        )
        assertEquals(
            DateSpan(LocalDateTime.of(2026, 3, 4, 10, 0), LocalDateTime.of(2026, 5, 6, 11, 0)),
            preview.monthFirst
        )
    }

    @Test
    fun userAnswerIsUsedAndRecorded() {
        val (outcome, messages) = ParserTestSupport.parseFixture("synthetic_ambiguous_dates.txt", DateOrder.MONTH_FIRST)
        val report = (outcome as ParseOutcome.Success).report
        assertEquals(DateOrderSource.CONFIRMED_BY_USER, report.dateOrderSource)
        assertEquals(LocalDateTime.of(2026, 3, 4, 10, 0), messages[0].dateTime)
    }

    @Test
    fun userAnswerDoesNotOverrideClearEvidence() {
        val (outcome, messages) = ParserTestSupport.parseFixture(
            "synthetic_android_24h_day_first.txt",
            DateOrder.MONTH_FIRST
        )
        assertEquals(DateOrderSource.INFERRED_FROM_FILE, (outcome as ParseOutcome.Success).report.dateOrderSource)
        assertEquals(23, messages[0].dateTime.dayOfMonth)
    }

    @Test
    fun cancellationStopsParsing() {
        val text = (1..5_000).joinToString("\n") { "14/04/2026, 09:00 - Asha: message $it" }
        var calls = 0
        val stop = IllegalStateException("cancelled")
        val thrown = runCatching {
            WhatsAppParser.parse({ java.io.StringReader(text) }, {}, checkCancelled = { if (++calls > 2) throw stop })
        }.exceptionOrNull()
        assertEquals(stop, thrown)
    }

    @Test
    fun progressIsReportedForBothPasses() {
        val text = (1..2_500).joinToString("\n") { "14/04/2026, 09:00 - Asha: message $it" }
        val seen = ArrayList<Pair<Int, Int>>()
        WhatsAppParser.parse({ java.io.StringReader(text) }, {}, progress = { lines, pass -> seen.add(pass to lines) })
        assertEquals(listOf(1 to 1000, 1 to 2000, 1 to 2500, 2 to 1000, 2 to 2000, 2 to 2500), seen)
    }

    @Test
    fun `sender pass reports exactly the senders before the first message`() {
        for (name in listOf(
            "synthetic_android_24h_day_first.txt",
            "synthetic_ios_seconds.txt",
            "synthetic_multilingual.txt"
        )) {
            val file = java.io.File(ParserTestSupport.chatsDir, name)
            val events = ArrayList<String>()
            var reported: Set<String> = emptySet()
            val messages = ArrayList<io.github.swastikamondal24.chatsmadeeasier.core.model.RawMessage>()
            val outcome = WhatsAppParser.parse(
                openText = { file.reader(Charsets.UTF_8) },
                sink = {
                    events += "message"
                    messages += it
                },
                onSendersKnown = {
                    events += "senders"
                    reported = it
                }
            )
            assertTrue(outcome is ParseOutcome.Success)
            assertEquals("senders", events.first())
            assertEquals(messages.mapNotNull { it.sender }.toSet(), reported)
            assertEquals(ParserTestSupport.parseFixture(name).messages, messages)
        }
    }
}
