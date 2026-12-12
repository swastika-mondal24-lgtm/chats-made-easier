package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import java.lang.management.ManagementFactory
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Properties that must hold for any input: idempotency, no leaks, no crashes, speed. */
class RobustnessTest {
    private val alphabet = "0123456789 +-()/.@:_aAbBkKxX\u0966\u09E6\u200B\u200D\u202F\n\uD83D\uDE00PERSON_1 Asha"

    private fun randomText(r: Random, n: Int) = buildString {
        repeat(n) { append(alphabet[r.nextInt(alphabet.length)]) }
    }

    @Test
    fun maskingIsIdempotent() {
        val r = Random(11)
        val s = session("Asha Rao", "Kabir Sen")
        repeat(2000) {
            val once = s.mask(randomText(r, r.nextInt(0, 120)))
            assertEquals(once, s.mask(once))
        }
    }

    @Test
    fun randomInputNeverCrashesAndAliasesAreWellFormed() {
        val r = Random(12)
        val s = session("Asha Rao")
        repeat(3000) {
            val result = s.maskText(randomText(r, r.nextInt(0, 300)))
            result.spans.forEach { assertTrue(Alias.PATTERN.matches(it.alias.value)) }
        }
    }

    @Test
    fun plantedValuesNeverSurvive() {
        val r = Random(13)
        repeat(500) {
            val phone = Synthetic.mobile(r)
            val aadhaar = Synthetic.aadhaar(r)
            val card = Synthetic.card(r)
            val email = "x" + r.nextInt(999) + "@example.org"
            val text = "Asha: ${randomText(r, 20)} $phone ${randomText(r, 10)} $aadhaar, $card; $email"
            val out = session("Asha Rao").mask(text)
            for (v in listOf(phone, aadhaar, card, email)) assertFalse("$v leaked", out.contains(v))
            assertFalse(out.contains("Asha"))
        }
    }

    @Test
    fun hostileLongInputsStayLinear() {
        val s = session("Asha Rao")
        val inputs = listOf(
            "1 ".repeat(50_000),
            "a@".repeat(50_000),
            "password ".repeat(20_000),
            "x".repeat(200_000),
            "a.".repeat(50_000) + "com",
            "a@" + "b.".repeat(50_000) + "com",
            "https://".repeat(20_000),
            "sk-".repeat(30_000),
            "Asha ".repeat(40_000),
            "\u0966".repeat(100_000)
        )
        for (input in inputs) {
            val start = System.nanoTime()
            s.maskText(input)
            val ms = (System.nanoTime() - start) / 1_000_000
            println("hostile input of ${input.length} chars: $ms ms")
            assertTrue("took $ms ms on a hostile input", ms < 3_000)
        }
    }

    @Test
    fun fiftyThousandMessagesMaskQuickly() {
        val r = Random(14)
        val messages = List(50_000) { i ->
            when (i % 5) {
                0 -> "Kabir please call ${Synthetic.mobile(r)} before 6"
                1 -> "ok see you at 10:30 on 14/04"
                2 -> "Meera paid \u20B9450 to pay${i % 97}@okaxis"
                3 -> "lol \uD83D\uDE02 that was fun, Asha"
                else -> "the link is https://example.com/p/$i and the otp is ${Synthetic.digits(r, 6)}"
            }
        }
        val s = session("Asha Rao", "Kabir Sen", "Meera Iyer")
        repeat(3) { s.maskText(messages[it]) }
        // CPU time of this thread, not wall-clock time: on a shared CI runner
        // other test tasks (Gradle runs modules in parallel) and other jobs
        // take the CPU away, and wall time then measures them, not masking.
        val cpu = ManagementFactory.getThreadMXBean()
        val wallStart = System.nanoTime()
        val start = cpu.currentThreadCpuTime
        for (m in messages) s.maskText(m)
        val ms = (cpu.currentThreadCpuTime - start) / 1_000_000
        val wallMs = (System.nanoTime() - wallStart) / 1_000_000
        println("Masked 50,000 messages in $ms ms of CPU ($wallMs ms on the clock)")
        assertTrue("took $ms ms of CPU, budget is 5000 ms", ms < 5_000)
    }
}
