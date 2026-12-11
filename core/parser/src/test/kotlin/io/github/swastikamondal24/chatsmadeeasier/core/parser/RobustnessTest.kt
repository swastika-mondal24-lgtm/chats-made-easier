package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.ParseStatus
import io.github.swastikamondal24.chatsmadeeasier.core.model.RawMessage
import java.io.File
import java.io.StringReader
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hostile and very large inputs. The parser must never crash, never break the
 * model's invariants, and stay fast enough for a phone.
 */
class RobustnessTest {
    private fun checkInvariants(text: String) {
        val messages = ArrayList<RawMessage>()
        // Any exception here fails the test; ImportReport and RawMessage check their own invariants.
        val outcome = WhatsAppParser.parse({ StringReader(text) }, { messages.add(it) }, null)
        if (outcome is ParseOutcome.Success) {
            assertEquals(outcome.report.recognisedRecords, messages.size)
            messages.forEachIndexed { i, m -> assertEquals(i.toLong(), m.sequence) }
            messages.zipWithNext().forEach { (a, b) -> assertTrue(a.sourceLines.last < b.sourceLines.first) }
        } else {
            assertTrue(messages.isEmpty())
        }
    }

    @Test
    fun randomTextNeverCrashes() {
        val random = Random(42)
        val alphabet = "0123456789/.-:,[] APMapm\n\r\u200E\u202F\u00A0\uFEFFAsha"
        repeat(500) {
            val text =
                buildString { repeat(random.nextInt(0, 400)) { append(alphabet[random.nextInt(alphabet.length)]) } }
            checkInvariants(text)
        }
    }

    @Test
    fun mutatedFixturesNeverCrash() {
        val random = Random(7)
        val fixtures = ParserTestSupport.chatsDir.listFiles { f: File -> f.name.endsWith(".txt") }.orEmpty()
        for (file in fixtures) {
            val original = file.readText()
            repeat(50) {
                val chars = original.toCharArray()
                repeat(random.nextInt(1, 10)) {
                    if (chars.isNotEmpty()) chars[random.nextInt(chars.size)] = "09/:-\n[] x".random(random)
                }
                checkInvariants(String(chars))
            }
        }
    }

    @Test
    fun impossibleDateBeforeFirstMessageIsAnOrphanNotAFailure() {
        // Found by mutatedFixturesNeverCrash: this line was once counted as both orphan and failed.
        val text = "intro\n31/02/2026, 10:05 - Ravi: impossible\n14/02/2026, 10:10 - Ravi: ok"
        val report = (ParserTestSupport.parseText(text).outcome as ParseOutcome.Success).report
        assertEquals(2, report.orphanLines)
        assertEquals(0, report.failedRecords)
        assertEquals(1, report.recognisedRecords)
    }

    @Test
    fun hugeLineIsCutAndMarkedPartial() {
        val text = "14/04/2026, 09:00 - Asha: " + "x".repeat(200_000) + "\n14/04/2026, 09:01 - Ravi: ok"
        val (outcome, messages) = ParserTestSupport.parseText(text)
        assertTrue(outcome is ParseOutcome.Success)
        assertEquals(ParseStatus.PARTIAL, messages[0].parseStatus)
        assertTrue(messages[0].text.length < WhatsAppParser.MAX_LINE_CHARS)
        assertEquals("ok", messages[1].text)
    }

    @Test
    fun hugeMessageIsCutAndMarkedPartial() {
        val text = "14/04/2026, 09:00 - Asha: start\n" + "continuation line of text\n".repeat(60_000)
        val (_, messages) = ParserTestSupport.parseText(text)
        assertEquals(1, messages.size)
        assertEquals(ParseStatus.PARTIAL, messages[0].parseStatus)
        assertTrue(messages[0].text.length <= WhatsAppParser.MAX_MESSAGE_CHARS)
    }

    @Test
    fun fiftyThousandMessagesParseQuickly() {
        val text = buildString {
            for (i in 0 until 50_000) {
                val minute = i % 60
                val hour = (i / 60) % 24
                append("14/04/2026, ").append(hour.toString().padStart(2, '0')).append(':')
                    .append(
                        minute.toString().padStart(2, '0')
                    ).append(" - Asha: message number ").append(i).append('\n')
            }
        }
        // Warm up the JIT so we measure steady-state speed, as on a phone after the first import.
        repeat(2) { WhatsAppParser.parse({ StringReader(text) }, {}) }
        var count = 0
        val start = System.nanoTime()
        val outcome = WhatsAppParser.parse({ StringReader(text) }, { count++ })
        val millis = (System.nanoTime() - start) / 1_000_000
        println("Parsed 50,000 messages in $millis ms")
        assertTrue(outcome is ParseOutcome.Success)
        assertEquals(50_000, count)
        assertTrue("took $millis ms, budget is 2000 ms", millis < 2_000)
    }
}
