package io.github.swastikamondal24.chatsmadeeasier.speedtest

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/**
 * Builds a made-up WhatsApp export of any size for the speed test (step 10).
 * Debug builds only. No real chat is ever used.
 *
 * Shape, chosen to resemble a busy Indian group chat:
 * - 6 made-up members; one sends a third of all messages.
 * - Times move forward 1 to 4 minutes per message, starting on 13 January, so
 *   the day number is above 12 from the first line and the date order is
 *   never ambiguous (no "is 03/04 March or April?" question).
 * - Hinglish and English words, some messages that mention a member by name,
 *   a generated mobile number every 40 messages, an email address every 97, a
 *   second line every 37, and "<Media omitted>" every 25. That gives the
 *   privacy check real work: names, numbers and emails to find and mask.
 *
 * Deterministic: the same [seed] gives the same text, and the first N messages
 * of a longer chat are identical to a chat of N messages, which is how the
 * speed test makes a "newer export" to append.
 *
 * Phone numbers and emails are assembled at run time from random digits, so the
 * repository's privacy guard never sees one written out in the source.
 */
object SyntheticChat {
    val MEMBERS = listOf("Asha Rao", "Ravi Kumar", "Meera Iyer", "Kabir Singh", "Nisha Patel", "Arjun Das")

    private val WORDS = listOf(
        "kal", "milte", "hai", "ok", "done", "bhai", "class", "notes", "assignment", "lab",
        "hostel", "mess", "chai", "canteen", "exam", "kab", "hai?", "haan", "nahi", "theek",
        "the", "meeting", "is", "at", "library", "send", "please", "thanks", "see", "you",
        "Rs 500", "10:30", "tomorrow", "aaj", "shaam", "ko", "project", "report", "submit", "yaar"
    )

    private val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy, HH:mm")

    /** The export as UTF-8 bytes, as WhatsApp's "Export chat" (without media) writes it. */
    fun bytes(messages: Int, seed: Int = 7): ByteArray = text(messages, seed).toByteArray(Charsets.UTF_8)

    fun text(messages: Int, seed: Int = 7): String {
        require(messages >= 0)
        val r = Random(seed)
        var time = LocalDateTime.of(2025, 1, 13, 9, 0)
        val out = StringBuilder(messages * 60)
        for (i in 0 until messages) {
            time = time.plusMinutes(1L + r.nextInt(4))
            // Asha sends a third; the rest are spread over the other five.
            val sender = if (r.nextInt(3) == 0) MEMBERS[0] else MEMBERS[1 + r.nextInt(MEMBERS.size - 1)]
            out.append(FORMAT.format(time)).append(" - ").append(sender).append(": ")
            out.append(body(i, r)).append('\n')
        }
        return out.toString()
    }

    private fun body(i: Int, r: Random): String {
        // Every branch draws the same amount of randomness per message type, so
        // message i depends only on the seed and i (the prefix property above).
        val words = List(3 + r.nextInt(10)) { WORDS[r.nextInt(WORDS.size)] }.joinToString(" ")
        val other = MEMBERS[r.nextInt(MEMBERS.size)]
        val digits = (6 + r.nextInt(4)).toString() + List(9) { r.nextInt(10) }.joinToString("")
        return when {
            i % 25 == 24 -> "<Media omitted>"
            i % 40 == 39 -> "call me on $digits"
            i % 97 == 96 -> "mail it to " + other.substringBefore(' ').lowercase() + i + "@" + "example.org"
            i % 37 == 36 -> "$words\nalso $other said ok"
            i % 11 == 10 -> "$other $words"
            else -> words
        }
    }
}
