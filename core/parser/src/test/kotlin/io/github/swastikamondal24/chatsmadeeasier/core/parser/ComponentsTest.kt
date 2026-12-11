package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.model.ExportFormat
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.io.StringReader
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Small, direct tests for each internal building block. */
class ComponentsTest {
    private fun lines(text: String, max: Int = 100): List<BoundedLineReader.Line> {
        val reader = BoundedLineReader(StringReader(text), max)
        return generateSequence { reader.next() }.toList()
    }

    @Test
    fun lineReaderHandlesAllLineEndingsAndBom() {
        assertEquals(listOf("a", "b", "c", "d"), lines("\uFEFFa\r\nb\rc\nd").map { it.text })
        assertEquals(listOf("a", ""), lines("a\n\n").map { it.text })
        assertTrue(lines("").isEmpty())
    }

    @Test
    fun lineReaderTruncatesLongLines() {
        val result = lines("x".repeat(250) + "\nshort", max = 100)
        assertEquals(100, result[0].text.length)
        assertTrue(result[0].truncated)
        assertEquals(BoundedLineReader.Line("short", false), result[1])
    }

    @Test
    fun headerGrammarReadsAndroidAndIos() {
        val a = HeaderGrammar.match("23/04/26, 9:05 pm - Asha: hi")!!
        assertEquals(ExportFormat.ANDROID, a.format)
        assertEquals(listOf(23, 4, 26, 2, 9, 5), listOf(a.first, a.second, a.year, a.yearDigits, a.hour, a.minute))
        assertEquals(Meridiem.PM, a.meridiem)
        assertEquals("Asha: hi", "23/04/26, 9:05 pm - Asha: hi".substring(a.restStart))

        val i = HeaderGrammar.match("\u200E[1.2.2026, 10:00:59] Asha: hi")!!
        assertEquals(ExportFormat.IOS, i.format)
        assertEquals('.', i.separator)
        assertEquals(59, i.second2)
    }

    @Test
    fun headerGrammarAcceptsUnusualSpacesAndHindiDayPeriods() {
        assertEquals(Meridiem.AM, HeaderGrammar.match("4/23/26, 9:05\u202FAM - A: x")?.meridiem)
        assertEquals(Meridiem.AM, HeaderGrammar.match("4/23/26, 9:05\u00A0a.m. - A: x")?.meridiem)
        assertEquals(
            Meridiem.AM,
            HeaderGrammar.match(
                "23/04/26, 9:05 \u092A\u0942\u0930\u094D\u0935\u093E\u0939\u094D\u0928 - A: x"
            )?.meridiem
        )
        assertEquals(
            Meridiem.PM,
            HeaderGrammar.match("23/04/26, 9:05 \u0905\u092A\u0930\u093E\u0939\u094D\u0928 - A: x")?.meridiem
        )
    }

    @Test
    fun headerGrammarRejectsNonHeaders() {
        assertNull(HeaderGrammar.match("hello 23/04/26, 9:05 - A: x"))
        assertNull(HeaderGrammar.match("23/04-26, 9:05 - A: x"))
        assertNull(HeaderGrammar.match("23/04/26 - A: x"))
        assertTrue(HeaderGrammar.looksYearFirst("2026-04-23, 10:00 - A: x"))
        assertFalse(HeaderGrammar.looksYearFirst("23/04/2026, 10:00 - A: x"))
    }

    private fun time(line: String, order: DateOrder = DateOrder.DAY_FIRST) =
        TimestampParser.toDateTime(HeaderGrammar.match(line)!!, order)

    @Test
    fun timestampParserValidatesDatesAndClocks() {
        assertEquals(LocalDateTime.of(2026, 4, 23, 0, 5), time("23/04/26, 12:05 AM - A: x"))
        assertEquals(LocalDateTime.of(2026, 4, 23, 12, 5), time("23/04/26, 12:05 PM - A: x"))
        assertEquals(LocalDateTime.of(2028, 2, 29, 10, 0), time("29/02/2028, 10:00 - A: x"))
        assertNull(time("29/02/2026, 10:00 - A: x"))
        assertNull(time("31/02/2026, 10:00 - A: x"))
        assertNull(time("23/04/26, 13:05 PM - A: x"))
        assertNull(time("23/04/26, 0:05 AM - A: x"))
        assertNull(time("23/04/26, 24:00 - A: x"))
        assertNull(time("23/04/26, 10:60 - A: x"))
        assertNull(time("23/04/26, 10:00 - A: x", DateOrder.MONTH_FIRST))
    }

    @Test
    fun classifierRecognisesKindsWithSender() {
        fun kind(text: String) = MessageClassifier.classifyWithSender(text).kind
        assertEquals(MessageKind.MEDIA_OMITTED, kind("<Media omitted>"))
        assertEquals(MessageKind.MEDIA_OMITTED, kind("\u200Esticker omitted"))
        assertEquals(MessageKind.MEDIA_OMITTED, kind("\u200Eplan.pdf \u2022 2 pages \u200Edocument omitted"))
        assertEquals(MessageKind.DELETED, kind("You deleted this message"))
        assertEquals(MessageKind.CALL_EVENT, kind("Missed video call"))
        assertEquals(MessageKind.TEXT, kind("video call tonight?"))
        assertEquals(MessageKind.TEXT, kind("I left early"))
        assertEquals(MessageKind.TEXT, kind("\u200Esomething new"))
        val notice = MessageClassifier.classifyWithSender("\u200EAsha left")
        assertEquals(MessageKind.MEMBER_LEFT, notice.kind)
        assertFalse(notice.keepsSender)
    }

    @Test
    fun classifierRecognisesNoticesWithoutSender() {
        assertEquals(
            MessageKind.MEMBER_JOINED,
            MessageClassifier.systemKind("Ravi joined using this group\u2019s invite link")
        )
        assertEquals(MessageKind.MEMBER_LEFT, MessageClassifier.systemKind("Asha removed Ravi"))
        assertEquals(MessageKind.GROUP_UPDATE, MessageClassifier.systemKind("Asha changed this group's icon"))
        assertEquals(
            MessageKind.SECURITY_EVENT,
            MessageClassifier.systemKind("Your security code with Ravi changed. Tap to learn more.")
        )
        assertNull(MessageClassifier.systemKind("unexpected line"))
    }

    @Test
    fun editedMarkIsRemovedButNeverLeavesEmptyText() {
        assertEquals("fixed", MessageClassifier.stripEditedMark("fixed <This message was edited>"))
        assertEquals("<This message was edited>", MessageClassifier.stripEditedMark("<This message was edited>"))
    }

    @Test
    fun senderDirectoryLearnsNamesContainingColons() {
        val senders = SenderDirectory()
        listOf("Dr: Rao: hello", "Dr: Rao: ok", "Asha: note: buy milk", "Asha: hi").forEach(senders::learn)
        assertEquals("Dr: Rao" to "hello", senders.split("Dr: Rao: hello"))
        assertEquals("Asha" to "note: buy milk", senders.split("Asha: note: buy milk"))
        assertNull(senders.split("no separator here"))
    }
}
