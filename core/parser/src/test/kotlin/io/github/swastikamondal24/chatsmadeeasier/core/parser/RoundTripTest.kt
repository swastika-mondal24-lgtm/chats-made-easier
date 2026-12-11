package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import io.github.swastikamondal24.chatsmadeeasier.core.model.ParseStatus
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Generates random synthetic chats in each export style, renders them to text,
 * parses the text back, and checks that every message survives unchanged.
 * Seeds are fixed, so a failure always reproduces.
 */
class RoundTripTest {
    data class Msg(val time: LocalDateTime, val sender: String, val text: String)

    private val senders = listOf("Asha", "Ravi", "Meera K", "Dr: Rao", "\u0986\u09B6\u09BE")
    private val words =
        listOf("hello", "plan", "train", "6 pm", "ok!", "\u09A0\u09BF\u0995", "haan", "a: b", "\uD83D\uDE42", "- dash")

    private fun generate(seed: Int, count: Int): List<Msg> {
        val random = Random(seed)
        var time = LocalDateTime.of(2026, 1, 13, 8, 0)
        return List(count) {
            time = time.plusMinutes(random.nextLong(0, 600))
            val lineCount = if (random.nextInt(5) == 0) random.nextInt(2, 5) else 1
            val text = List(lineCount) { List(random.nextInt(1, 6)) { words.random(random) }.joinToString(" ") }
                .joinToString("\n")
            Msg(time, senders.random(random), text)
        }
    }

    private enum class Style(val pattern: String, val ios: Boolean) {
        ANDROID_24H("dd/MM/yyyy, HH:mm", false),
        ANDROID_12H_US("M/d/yy, h:mm\u202Fa", false),
        IOS_SECONDS("dd.MM.yy, HH:mm:ss", true)
    }

    private fun render(messages: List<Msg>, style: Style): String {
        val f = DateTimeFormatter.ofPattern(style.pattern, java.util.Locale.ENGLISH)
        return messages.joinToString("\n") { m ->
            val stamp = f.format(m.time)
            if (style.ios) "[$stamp] ${m.sender}: ${m.text}" else "$stamp - ${m.sender}: ${m.text}"
        }
    }

    @Test
    fun randomChatsSurviveARoundTrip() {
        for (style in Style.entries) {
            for (seed in 1..20) {
                val original = generate(seed, 200)
                val (outcome, parsed) = ParserTestSupport.parseText(render(original, style))
                val report = (outcome as ParseOutcome.Success).report
                assertEquals("$style seed $seed count", original.size, parsed.size)
                assertEquals(0, report.recordsNeedingAttention)
                original.zip(parsed).forEachIndexed { i, (o, p) ->
                    val where = "$style seed $seed message $i"
                    assertEquals(where, o.time, p.dateTime)
                    assertEquals(where, o.sender, p.sender)
                    assertEquals(where, o.text, p.text)
                    assertEquals(where, MessageKind.TEXT, p.kind)
                    assertEquals(where, ParseStatus.VALID, p.parseStatus)
                    assertEquals(where, i.toLong(), p.sequence)
                }
            }
        }
    }
}
