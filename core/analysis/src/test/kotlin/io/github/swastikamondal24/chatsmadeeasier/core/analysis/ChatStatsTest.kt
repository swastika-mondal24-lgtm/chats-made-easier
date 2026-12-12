package io.github.swastikamondal24.chatsmadeeasier.core.analysis

import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportPipeline
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportResult
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Step 11 statistics, on synthetic chats run through the real import (so input is verified). */
class ChatStatsTest {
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

    /** One line per message: "dd/MM/yyyy, HH:mm - Sender: text" (14 April 2026 is a Tuesday). */
    private fun line(day: Int, time: String, sender: String, text: String) =
        "%02d/04/2026, %s - %s: %s\n".format(day, time, sender, text)

    private val chat = buildString {
        append(line(14, "09:00", "Asha Rao", "good morning, exam schedule aaya?"))
        append(line(14, "09:04", "Ravi Kumar", "haan, exam on friday"))
        append(line(14, "09:05", "Ravi Kumar", "<Media omitted>"))
        append(line(14, "09:20", "Asha Rao", "thanks \uD83D\uDE00\uD83D\uDE00 see https://example.org/schedule"))
        append(line(14, "21:30", "Ravi Kumar", "exam notes ready"))
        append(line(15, "10:00", "Asha Rao", "This message was deleted"))
        append(line(15, "10:02", "Ravi Kumar", "notes sent \uD83D\uDC4D"))
        append(line(17, "23:10", "Asha Rao", "Ravi Kumar thanks yaar"))
    }

    private fun alias(stats: ChatStats, index: Int): Alias = stats.members[index].alias

    @Test fun countsMessagesByKindAndMember() {
        val s = ChatStats.of(import(chat))
        assertEquals(8, s.messages)
        assertEquals(1, s.media)
        assertEquals(1, s.deleted)
        assertEquals(6, s.textMessages)
        assertEquals(1, s.links)
        assertEquals(2, s.members.size)
        assertEquals(listOf(4, 4), s.members.map { it.messages })
        assertEquals(1.0, s.members.sumOf { it.share }, 1e-9)
        assertEquals(LocalDateTime.of(2026, 4, 14, 9, 0), s.first)
        assertEquals(LocalDateTime.of(2026, 4, 17, 23, 10), s.last)
        assertEquals(3, s.activeDays)
        assertEquals(4, s.spanDays)
    }

    @Test fun conversationsStartAfterSixHoursAndRepliesAreTimed() {
        val s = ChatStats.of(import(chat))
        val bySender = s.members.associateBy { it.alias }
        // Starts: 09:00 (first), 21:30 (gap 12 h), 10:00 next day (gap 12.5 h), 23:10 two days later.
        assertEquals(4, s.members.sumOf { it.conversationsStarted })
        // Replies within a conversation: Ravi at 09:04 (4 min), Asha at 09:20 (15 min), Ravi at 10:02 (2 min).
        val replies = s.members.associate { it.alias to it.medianReply }
        assertEquals(setOf(Duration.ofMinutes(3), Duration.ofMinutes(15)), replies.values.toSet())
        assertTrue(bySender.values.all { it.medianReply != null })
    }

    @Test fun activityByHourWeekdayStreakAndSilence() {
        val s = ChatStats.of(import(chat))
        assertEquals(24, s.byHour.size)
        assertEquals(4, s.byHour[9])
        assertEquals(1, s.byHour[23])
        assertEquals(8, s.byHour.sum())
        assertEquals(5, s.byWeekday[DayOfWeek.TUESDAY.value - 1])
        assertEquals(2, s.byWeekday[DayOfWeek.WEDNESDAY.value - 1])
        assertEquals(LocalDate.of(2026, 4, 14), s.busiestDay?.date)
        assertEquals(2, s.longestStreakDays)
        assertEquals(LocalDate.of(2026, 4, 14), s.longestStreakStart)
        // 15 Apr 10:02 to 17 Apr 23:10.
        assertEquals(Duration.ofDays(2).plusHours(13).plusMinutes(8), s.longestSilence)
    }

    @Test fun wordsSkipTagsAndFillerAndEmojiAreCounted() {
        val s = ChatStats.of(import(chat))
        val words = s.topWords.associate { it.item to it.count }
        assertEquals(3, words["exam"])
        assertEquals(2, words["notes"])
        assertFalse("tags are never words", words.keys.any { it.startsWith("person") || it.startsWith("url") })
        assertFalse("filler words skipped", "haan" in words || "the" in words)
        assertFalse("real names never appear", words.keys.any { it == "ravi" || it == "kumar" || it == "asha" })
        assertEquals(listOf(Counted("\uD83D\uDE00", 2), Counted("\uD83D\uDC4D", 1)), s.topEmoji)
    }

    @Test fun anEmptyOrSystemOnlyChatGivesZeros() {
        val s = ChatStats.of(AnalysisInput.ofSavedForTest(emptyList()))
        assertEquals(0, s.messages)
        assertNull(s.first)
        assertNull(s.busiestDay)
        assertNull(s.longestSilence)
        assertEquals(0, s.spanDays)
    }

    @Test fun aSavedChatThatNeedsCheckingIsRefused() {
        @OptIn(VerifiedWhenSaved::class)
        val refused = AnalysisInput.ofSaved(emptyList(), needsReverification = true)
        assertNull(refused)
        val one =
            listOf(
                AnalysisMessage(0, LocalDateTime.of(2026, 4, 14, 9, 0), Alias("PERSON_1"), MessageKind.TEXT, "hi there")
            )

        @OptIn(VerifiedWhenSaved::class)
        val ok = AnalysisInput.ofSaved(one, needsReverification = false)
        assertNotNull(ok)
        assertEquals(1, ChatStats.of(ok!!).messages)
    }

    @Test fun fiftyThousandMessagesInUnderAFewSeconds() {
        val big = buildString {
            var t = LocalDateTime.of(2025, 1, 13, 9, 0)
            for (i in 0 until 50_000) {
                t = t.plusMinutes(1L + i % 4)
                append(
                    "%02d/%02d/%04d, %02d:%02d - %s: kal class hai %d notes \uD83D\uDE00\n".format(
                        t.dayOfMonth,
                        t.monthValue,
                        t.year,
                        t.hour,
                        t.minute,
                        if (i %
                            3 ==
                            0
                        ) {
                            "Asha Rao"
                        } else {
                            "Ravi Kumar"
                        },
                        i % 7
                    )
                )
            }
        }
        val input = import(big)
        ChatStats.of(input) // warm-up
        val start = System.nanoTime()
        val s = ChatStats.of(input)
        val ms = (System.nanoTime() - start) / 1_000_000
        println("statistics for 50,000 messages: $ms ms")
        assertEquals(50_000, s.messages)
        assertTrue("took $ms ms", ms < 3_000)
    }
}
