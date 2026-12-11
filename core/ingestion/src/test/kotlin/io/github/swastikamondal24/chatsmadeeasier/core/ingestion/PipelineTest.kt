package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.model.PrivacyStatus
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.MaskOutcome
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanLimits
import java.util.concurrent.CancellationException
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whole imports of plain text: outcomes, questions, failures and privacy. */
class PipelineTest {
    private val pipeline = ImportPipeline()

    private fun conversationOf(r: ImportResult) = when (r) {
        is ImportResult.Ready -> r.conversation.messages
        is ImportResult.ReviewRequired -> r.pending.messages
        else -> error("unexpected $r")
    }

    @Test fun `a clean chat is Ready and has no real names in it`() {
        val r = pipeline.run(TestSupport.text(TestSupport.simpleChat()))
        assertTrue("$r", r is ImportResult.Ready)
        r as ImportResult.Ready
        assertEquals(6, r.conversation.messages.size)
        assertTrue(r.conversation.messages.all { it.privacyStatus == PrivacyStatus.MASKED })
        assertTrue(r.conversation.messages.none { "Asha" in it.maskedText || "Ravi" in it.maskedText })
        assertEquals(SourceKind.TEXT, r.summary.sourceKind)
        assertEquals(TextEncoding.UTF_8, r.summary.encoding)
    }

    @Test fun `every synthetic fixture imports or gives the expected question`() {
        val expected = mapOf(
            "synthetic_android_24h_day_first.txt" to "ok",
            "synthetic_android_12h_month_first.txt" to "ok",
            "synthetic_crlf_bom.txt" to "ok",
            "synthetic_ios_seconds.txt" to "ok",
            "synthetic_multilingual.txt" to "ok",
            "synthetic_header_like_continuation.txt" to "ok",
            "synthetic_invalid_date.txt" to "ok",
            "synthetic_ambiguous_dates.txt" to "NeedsDateOrder",
            "synthetic_conflicting_dates.txt" to "Unsupported(CONFLICTING_DATE_ORDER)",
            "synthetic_year_first.txt" to "Unsupported(YEAR_FIRST_DATES)",
            "synthetic_not_an_export.txt" to "Unsupported(NOT_A_WHATSAPP_EXPORT)",
            "synthetic_empty.txt" to "Unsupported(EMPTY_FILE)"
        )
        for ((name, want) in expected) {
            val r = pipeline.run(TestSupport.Bytes(TestSupport.fixture(name)))
            val got = if (r is ImportResult.Ready || r is ImportResult.ReviewRequired) "ok" else r.toString()
            assertEquals(name, want, got)
        }
    }

    @Test fun `date order question round trip`() {
        val source = TestSupport.Bytes(TestSupport.fixture("synthetic_ambiguous_dates.txt"))
        assertTrue(pipeline.run(source) is ImportResult.NeedsDateOrder)
        val again = pipeline.run(source, ImportOptions(dateOrder = DateOrder.DAY_FIRST))
        assertTrue("$again", again is ImportResult.Ready || again is ImportResult.ReviewRequired)
    }

    @Test fun `a random text with one date-like line is refused`() {
        val text =
            "shopping list\n" + "milk\n".repeat(40) + TestSupport.chat(listOf("Asha" to "hi")) + "bread\n".repeat(10)
        assertEquals("Unsupported(INSUFFICIENT_STRUCTURE)", pipeline.run(TestSupport.text(text)).toString())
        // A real one-message chat is fine.
        assertTrue(pipeline.run(TestSupport.text(TestSupport.chat(listOf("Asha" to "hi")))) is ImportResult.Ready)
    }

    @Test fun `planted private values never reach a MASKED message`() {
        val r = Random(7)
        val planted = ArrayList<String>()
        val lines = ArrayList<Pair<String, String>>()
        repeat(200) { i ->
            val m = TestSupport.mobile(r)
            val (text, value) = when (i % 6) {
                0 -> "call me on $m" to m

                1 ->
                    "number is " +
                        m.map {
                            listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")[
                                it -
                                    '0'
                            ]
                        }
                            .joinToString(" ") to "nine"

                // "asha" would not do: it is also a Hindi word (hope), so the scanner rates it LOW.
                2 -> "ravi said he is late" to "ravi"

                3 -> "otp is " + m.take(6) to m.take(6)

                4 -> "mail user$i" + "@" + "example.org" to "@example.org"

                else -> "Mr Banerjee called" to "Banerjee"
            }
            planted += value
            lines += (if (i % 2 == 0) "Asha Rao" else "Ravi Kumar") to text
        }
        val result = pipeline.run(TestSupport.text(TestSupport.chat(lines)))
        assertTrue("$result", result is ImportResult.ReviewRequired)
        val messages = conversationOf(result)
        for (m in messages.filter { it.privacyStatus == PrivacyStatus.MASKED }) {
            for (v in planted) {
                assertFalse(
                    "MASKED message [${m.maskedText}] contains [$v]",
                    m.maskedText.contains(v, ignoreCase = true)
                )
            }
        }
        val pending = (result as ImportResult.ReviewRequired).pending
        assertTrue(pending.flaggedMessages > 0)
        assertTrue(pending.findings.isNotEmpty())
        val verified = pending.excludeFlagged()
        assertEquals(messages.size - pending.flaggedMessages, verified.messages.size)
        assertEquals(pending.flaggedMessages, verified.excludedMessages)
    }

    @Test fun `identity vault restores people only and never prints`() {
        val r = pipeline.run(
            TestSupport.text(TestSupport.chat(listOf("Asha Rao" to "call " + TestSupport.mobile(Random(1)))))
        )
        val vault = when (r) {
            is ImportResult.Ready -> r.identities
            is ImportResult.ReviewRequired -> r.identities
            else -> error("$r")
        }
        assertEquals("Asha Rao", vault.displayName(Alias("PERSON_1")))
        assertNull(vault.displayName(Alias("PHONE_1")))
        assertFalse(vault.toString().contains("Asha"))
        @OptIn(RawIdentityAccess::class)
        val entries = vault.entries()
        assertTrue(entries.any { it.category == "PHONE" })
        assertFalse(entries.toString().contains("Asha"))
    }

    @Test fun `results and summaries never print chat content`() {
        val r = pipeline.run(TestSupport.text(TestSupport.simpleChat()))
        assertFalse(r.toString().contains("Asha"))
        assertFalse(r.toString().contains("station"))
    }

    @Test fun `one message that fails to mask stops the whole import`() {
        val failing = ImportPipeline(ImportLimits(), ScanLimits()) { session, raw ->
            if (raw.sequence == 3L) MaskOutcome.Failed(raw.sequence, "Test") else session.mask(raw, 1)
        }
        assertEquals(
            "Failed(MASKING, MASKING_FAILED)",
            failing.run(TestSupport.text(TestSupport.simpleChat())).toString()
        )
    }

    @Test fun `a source that changes between passes is refused`() {
        val a = TestSupport.simpleChat().toByteArray()
        val b = TestSupport.simpleChat(a = "Asha Rao", b = "Kabir Shah").toByteArray()
        // Opens: 1 container check, 2 encoding check, 3-5 the three parser passes.
        for (switchAfter in 3..4) {
            assertEquals(
                "Failed(PARSING, SOURCE_CHANGED)",
                pipeline.run(TestSupport.Changing(a, b, switchAfter)).toString()
            )
        }
    }

    @Test fun `a source that stops working fails with an io error`() {
        val r = pipeline.run(TestSupport.Failing(afterOpens = 2))
        assertTrue("$r", r is ImportResult.Failed && r.error == ImportError.IO_ERROR)
    }

    @Test fun `a one-shot source is buffered within limits`() {
        val bytes = TestSupport.simpleChat().toByteArray()
        val once = TestSupport.Bytes(bytes, reopenable = false)
        assertTrue(pipeline.run(once) is ImportResult.Ready)
        assertEquals(1, once.opens)
        val small = ImportPipeline(ImportLimits(maxTranscriptBytes = 100, maxCandidateBytes = 100))
        assertEquals("Unsupported(TOO_LARGE)", small.run(TestSupport.Bytes(bytes, reopenable = false)).toString())
    }

    @Test fun `cancellation is reported, coroutine cancellation is rethrown`() {
        var calls = 0
        val big = TestSupport.text(TestSupport.simpleChat(5_000))
        assertEquals(ImportResult.Cancelled, pipeline.run(big, isCancelled = { ++calls > 3 }))
        assertEquals(ImportResult.Cancelled, pipeline.run(big, isCancelled = { true }))
        try {
            pipeline.run(big, isCancelled = { throw CancellationException("job cancelled") })
            error("expected rethrow")
        } catch (_: CancellationException) {
        }
    }

    @Test fun `50k messages import within budget`() {
        val r = Random(3)
        val words = listOf("kal", "milte", "hai", "ok", "done", "Rs 500", "10:30", "bhai", "the", "class", "Ravi")
        val lines = List(50_000) { i ->
            (if (i % 3 == 0) "Asha Rao" else "Ravi Kumar") to
                List(3 + r.nextInt(10)) { words.random(r) }.joinToString(" ")
        }
        val source = TestSupport.text(TestSupport.chat(lines))
        pipeline.run(TestSupport.text(TestSupport.simpleChat(2_000))) // JIT warm-up
        val t = System.nanoTime()
        val result = pipeline.run(source)
        val ms = (System.nanoTime() - t) / 1_000_000
        println("50k-message import: $ms ms -> $result")
        assertTrue("$result", result is ImportResult.Ready || result is ImportResult.ReviewRequired)
        assertTrue("took $ms ms", ms < 20_000)
    }
}
