package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

import java.lang.management.ManagementFactory
import java.util.concurrent.CancellationException
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Bounds, failure handling and speed. */
class RobustnessTest {
    /**
     * CPU time of this thread in ms, not wall-clock time: on a shared CI
     * runner, Gradle runs lint and other tests in parallel, and wall-clock time
     * then measured the machine's load instead of the scanner (a 50k-message
     * run went over budget that way). Falls back to wall-clock time on a JVM
     * without per-thread CPU timing.
     */
    private fun timed(block: () -> Unit): Long {
        val bean = ManagementFactory.getThreadMXBean()
        val cpu = bean.isCurrentThreadCpuTimeSupported
        val t = if (cpu) bean.currentThreadCpuTime else System.nanoTime()
        block()
        val end = if (cpu) bean.currentThreadCpuTime else System.nanoTime()
        return (end - t) / 1_000_000
    }

    @Test fun `hostile inputs finish quickly`() {
        val s = scanner(KnownValues.Builder().addName("Rahul Sharma").addNumber(Synth.mobile(Random(1))).build())
        val inputs = listOf(
            "x".repeat(60_000), "9".repeat(60_000), "9 ".repeat(30_000), "a@".repeat(30_000), "@a".repeat(30_000),
            "a.".repeat(
                30_000
            ),
            "http://".repeat(8_000), "%".repeat(60_000), "otp ".repeat(15_000), "Mr ".repeat(20_000),
            "one ".repeat(15_000), "rahul ".repeat(10_000), "\u200B".repeat(60_000), "PERSON_1 ".repeat(6_000),
            "aB3".repeat(20_000), "1o".repeat(30_000), "(9".repeat(30_000)
        )
        for (input in inputs) {
            val ms = timed { s.scan(input) }
            assertTrue("input starting [${input.take(8)}] took $ms ms", ms < 2_000)
        }
    }

    @Test fun `50k ordinary messages scan within budget`() {
        val r = Random(5)
        val words = listOf("kal", "milte", "hai", "ok", "done", "PERSON_1", "Rs", "500", "10:30", "bhai", "the")
            .plus("class").plus("\uD83D\uDE02")
        val texts = List(50_000) { List(3 + r.nextInt(12)) { words.random(r) }.joinToString(" ") }
        val s = scanner(KnownValues.Builder().addName("Rahul Sharma").addName("Priya Das").build())
        repeat(2_000) { s.scan(texts[it]) } // warm-up for the JIT
        val ms = timed { for (t in texts) s.scan(t) }
        println("50k messages: $ms ms")
        // Budget for CI machines; on a laptop this runs well under a second.
        assertTrue("took $ms ms", ms < 5_000)
    }

    @Test fun `too long text is blocked, not scanned`() {
        val s = ResidualPiiScanner(limits = ScanLimits(maxChars = 100))
        val result = s.scan("a".repeat(101))
        assertTrue(result is ScanResult.Blocked)
        assertEquals(FindingReason.INPUT_TOO_LONG, result.findings.single().reason)
    }

    @Test fun `too many findings never pass`() {
        val s =
            ResidualPiiScanner(
                policy = ResidualRiskPolicy(Severity.CRITICAL, Severity.MEDIUM),
                limits = ScanLimits(maxFindings = 3)
            )
        val text = List(10) { "Mr Banerjee" }.joinToString(" and ")
        val result = s.scan(text)
        assertEquals(3, result.findings.size)
        assertTrue(result is ScanResult.ReviewRequired)
    }

    @Test fun `low findings alone pass, with the outbound policy they need review`() {
        val text = "see wikipedia.org"
        assertTrue(scanner().scan(text) is ScanResult.Passed)
        assertTrue(scanner(policy = ResidualRiskPolicy.OUTBOUND).scan(text) is ScanResult.ReviewRequired)
    }

    private class Throwing(private val error: () -> Throwable) : ResidualDetector {
        override val id = "throwing"
        override fun detect(text: ScanText): List<Hit> = throw error()
    }

    private fun withDetector(d: ResidualDetector, isCancelled: () -> Boolean = { false }) =
        ResidualPiiScanner(KnownValues.EMPTY, ResidualRiskPolicy.IMPORT, ScanLimits(), isCancelled, listOf(d))

    @Test fun `a failing detector fails closed`() {
        val result = withDetector(
            Throwing {
                IllegalStateException("boom with private text")
            }
        ).scan("hello", sequence = 7)
        assertTrue(result is ScanResult.Failed)
        assertEquals("IllegalStateException", (result as ScanResult.Failed).errorType)
        assertFalse(result.toString().contains("private"))
        assertTrue(withDetector(Throwing { StackOverflowError() }).scan("hello") is ScanResult.Failed)
    }

    @Test fun `a failing message in a conversation fails only that message`() {
        var calls = 0
        val d = object : ResidualDetector {
            override val id = "flaky"
            override fun detect(text: ScanText): List<Hit> {
                calls++
                if (calls == 2) error("x")
                return emptyList()
            }
        }
        val conv = withDetector(d).scanConversation(List(3) { ScanMessage(it.toLong(), "A", "hi") })
        assertTrue(conv.results[1].second is ScanResult.Failed)
        assertEquals(2, conv.passed)
    }

    @Test fun `coroutine cancellation is rethrown`() {
        try {
            withDetector(Throwing { CancellationException("stop") }).scan("hello")
            fail("expected CancellationException")
        } catch (_: CancellationException) {
        }
    }

    @Test fun `cancel flag stops a scan and a conversation`() {
        assertEquals(ScanResult.Cancelled, ResidualPiiScanner(isCancelled = { true }).scan("hello"))
        var n = 0
        val s = ResidualPiiScanner(isCancelled = { n++ > 20 })
        val conv = s.scanConversation(List(100) { ScanMessage(it.toLong(), "A", "hello") })
        assertFalse(conv.completed)
        assertTrue(conv.results.size < 100)
        assertTrue(conv.results.none { it.second == ScanResult.Cancelled && it.second.privacyStatus != null })
    }

    @Test fun `results are deterministic`() {
        val r = Random(9)
        val text = "call " + Synth.mobile(r) + " or mail " + Synth.email(r) + " Mr Iyer"
        val a = scanner().scan(text).findings.map { it.toString() }
        val b = scanner().scan(text).findings.map { it.toString() }
        assertEquals(a, b)
    }

    @Test fun `known false alarms are documented`() {
        // These look private and are flagged; step 9's review screen lets the person dismiss them.
        val r = Random(3)
        val pnr = (6 + r.nextInt(4)).toString() + Synth.digits(r, 9) // a 10-digit PNR starting 6-9 is phone-shaped
        val hash = List(40) { "0123456789abcdef"[r.nextInt(16)] }.joinToString("")
        assertTrue(scanner().scan("PNR $pnr").findings.isNotEmpty())
        assertTrue(scanner().scan("commit $hash").findings.isNotEmpty())
        assertTrue(scanner().scan("watching Mr Bean").findings.isNotEmpty())
    }
}
