package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The messages chosen for one prompt, numbered 1..n as the model sees them.
 *
 * Why numbers and not the chat's sequence numbers: "[3]" costs the model one
 * or two tokens, "[48213]" several, and small numbers are easier for a small
 * model to copy correctly. [messageOf] maps a number back to the real
 * message, and anything the model cites that is not in 1..n is dropped.
 *
 * Layout (step 13b): the date once per day as a "## Sat 14 Mar 2026" line,
 * then "[3] 18:05 PERSON_2: text". Repeating the date on every line cost
 * about a fifth of the prompt for nothing. [withTimes] false drops dates and
 * times entirely (mood labels do not need them).
 *
 * Shared files (step 13c): the export keeps a file's name but not the file
 * ("Notes.pdf, a bullet, 3 pages document omitted", "<attached: Notes.pdf>"). The
 * model sees "<file: Notes.pdf>", so "send the pdf" can be answered with the
 * message that shared it.
 */
class ChatContext(val messages: List<AnalysisMessage>, private val withTimes: Boolean = true) {
    /** The prompt block, oldest first. */
    val text: String = buildString {
        var day: LocalDate? = null
        messages.forEachIndexed { i, m ->
            if (withTimes) {
                val date = m.dateTime.toLocalDate()
                if (date != day) {
                    append("## ").append(DAY.format(date)).append('\n')
                    day = date
                }
            }
            append(line(i + 1, m, withTimes)).append('\n')
        }
    }.trimEnd()

    val isEmpty: Boolean get() = messages.isEmpty()

    /** The message the model calls [number], or null if it made the number up. */
    fun messageOf(number: Int): AnalysisMessage? = messages.getOrNull(number - 1)

    fun sequenceOf(number: Int): Long? = messageOf(number)?.sequence

    override fun toString(): String = "ChatContext(${messages.size} messages, ${text.length} chars)"

    companion object {
        /** English names, whatever the phone's language: the prompt is in English. */
        private val DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

        /** One message longer than this is cut: a pasted essay must not eat the whole budget. */
        const val MAX_MESSAGE_CHARS = 400

        /** What one day's "## Sat 14 Mar 2026" line costs; pickers add it once per day they include. */
        const val DAY_COST = 20

        /** A file name longer than this is cut: names are for recognising the file, not for reading. */
        const val MAX_FILE_NAME_CHARS = 120

        private val ATTACHED = Regex("^<attached: ([^>]+)>$")
        private val DOCUMENT = Regex("^(.+?)\\s+document omitted$")

        /** A file name with an extension, in a text message ("IMG-0001.jpg (file attached)"). */
        private val NAMED_FILE = Regex(
            "(?i)\\b[\\w.-]+\\.(?:pdf|docx?|pptx?|xlsx?|csv|txt|zip|rar|apk|jpe?g|png|gif|webp|heic|mp4|mov|mp3|m4a|opus|vcf)\\b"
        )

        /**
         * The shared file's name in a media message, or null when the export
         * says only "<Media omitted>" or "image omitted". iOS writes
         * "Notes.pdf, a bullet, 3 pages document omitted": the part before the bullet is the name.
         */
        fun fileName(m: AnalysisMessage): String? {
            if (m.kind != MessageKind.MEDIA_OMITTED) return null
            val text = m.maskedText.trim()
            val name = ATTACHED.find(text)?.groupValues?.get(1)
                ?: DOCUMENT.find(text)?.groupValues?.get(1)?.substringBefore(" \u2022 ")
                ?: return null
            return name.trim().take(MAX_FILE_NAME_CHARS).ifBlank { null }
        }

        /** A shared file: a media message, or a text that names a file ("IMG-0001.jpg (file attached)"). */
        fun isFile(m: AnalysisMessage): Boolean = m.kind == MessageKind.MEDIA_OMITTED ||
            (m.kind == MessageKind.TEXT && NAMED_FILE.containsMatchIn(m.maskedText))

        /** `[3] 18:05 PERSON_2: text`. Files show their name; other media and system messages a short marker. */
        fun line(number: Int, m: AnalysisMessage, withTime: Boolean = true): String {
            val who = m.senderAlias?.value ?: "SYSTEM"
            val body = when (m.kind) {
                MessageKind.TEXT -> m.maskedText.replace('\n', ' ').let {
                    if (it.length > MAX_MESSAGE_CHARS) it.take(MAX_MESSAGE_CHARS) + "..." else it
                }

                MessageKind.MEDIA_OMITTED -> fileName(m)?.let { "<file: $it>" } ?: "<media_omitted>"

                else -> "<" + m.kind.name.lowercase() + ">"
            }
            val time = if (withTime) TIME.format(m.dateTime) + " " else ""
            return "[$number] $time$who: $body"
        }

        /**
         * About how much of the model's window a message takes. Characters, with
         * Indian scripts counted twice: they take more tokens per character, and
         * a long Hindi chat must still fit the model's 4,096-token window.
         */
        fun cost(m: AnalysisMessage, withTime: Boolean = true): Int = weight(line(99, m, withTime)) + 1

        fun weight(text: String): Int = text.length + text.count { it in '\u0900'..'\u0DFF' }
    }
}
