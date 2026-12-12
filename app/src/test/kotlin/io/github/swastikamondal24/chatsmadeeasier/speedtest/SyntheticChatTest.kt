package io.github.swastikamondal24.chatsmadeeasier.speedtest

import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportPipeline
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportResult
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The speed test's synthetic chat (step 10). Runs on the JVM as part of
 * `:app:testDebugUnitTest`, which compiles the debug source set too.
 */
class SyntheticChatTest {
    private fun source(bytes: ByteArray) = object : ImportSource {
        override val reopenable = true

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    @Test fun sameSeedGivesTheSameChat() {
        assertArrayEquals(SyntheticChat.bytes(500), SyntheticChat.bytes(500))
        assertTrue(SyntheticChat.text(500, seed = 1) != SyntheticChat.text(500, seed = 2))
    }

    @Test fun aLongerChatStartsWithTheShorterOne() {
        // The speed test's "newer export" depends on this.
        val short = SyntheticChat.text(1_000)
        val long = SyntheticChat.text(1_020)
        assertTrue(long.startsWith(short))
        assertEquals(1_020, long.lines().count { it.matches(Regex("""^\d\d/\d\d/\d{4}, \d\d:\d\d - .*""")) })
    }

    @Test fun timesOnlyMoveForwardAndDayFirstIsUnambiguous() {
        val stamps = SyntheticChat.text(3_000).lines()
            .filter { it.length > 17 && it[2] == '/' }
            .map {
                java.time.LocalDateTime.parse(
                    it.substring(0, 17),
                    java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy, HH:mm")
                )
            }
        assertEquals(3_000, stamps.size)
        assertTrue(stamps.zipWithNext().all { (a, b) -> b.isAfter(a) })
        assertTrue("first day above 12, so the date order is never asked", stamps.first().dayOfMonth > 12)
    }

    @Test fun itImportsAndThePrivacyCheckMasksTheGeneratedValues() {
        val result = ImportPipeline().run(source(SyntheticChat.bytes(2_000)))
        val conversation = when (result) {
            is ImportResult.Ready -> result.conversation
            else -> throw AssertionError("expected Ready, got $result")
        }
        assertEquals(2_000, conversation.messages.size)
        val all = conversation.messages.joinToString("\n") { it.maskedText }
        // Generated numbers and emails are masked; names in text are tags.
        assertTrue(all.contains("PHONE_"))
        assertTrue(all.contains("EMAIL_"))
        assertTrue(!all.contains("example.org"))
        assertTrue(!all.contains("Asha Rao"))
    }

    @Test fun extraIsTwoPercentWithAFloor() {
        assertEquals(1_000, SpeedTest.extraFor(SpeedTest.FULL))
        assertEquals(100, SpeedTest.extraFor(SpeedTest.QUICK))
        assertEquals(10, SpeedTest.extraFor(10))
    }
}
