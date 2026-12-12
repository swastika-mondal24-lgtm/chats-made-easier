package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The messages chosen for one prompt, numbered 1..n as the model sees them.
 *
 * Why numbers and not the chat's sequence numbers: "[3]" costs the model one
 * or two tokens, "[48213]" several, and small numbers are easier for a small
 * model to copy correctly. [sequenceOf] maps a number back to the real
 * message, and anything the model cites that is not in 1..n is dropped.
 */
class ChatContext(val messages: List<AnalysisMessage>) {
    /** The prompt block: one line per message, oldest first. */
    val text: String = messages.mapIndexed { i, m -> line(i + 1, m) }.joinToString("\n")

    val isEmpty: Boolean get() = messages.isEmpty()

    /** The message the model calls [number], or null if it made the number up. */
    fun messageOf(number: Int): AnalysisMessage? = messages.getOrNull(number - 1)

    fun sequenceOf(number: Int): Long? = messageOf(number)?.sequence

    override fun toString(): String = "ChatContext(${messages.size} messages, ${text.length} chars)"

    companion object {
        /** English month names, whatever the phone's language: the prompt is in English. */
        private val WHEN = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)

        /** One message longer than this is cut: a pasted essay must not eat the whole budget. */
        const val MAX_MESSAGE_CHARS = 400

        /** `[3] Fri 14 Mar 18:05 PERSON_2: text`. Media and system messages get a short marker. */
        fun line(number: Int, m: AnalysisMessage): String {
            val who = m.senderAlias?.value ?: "SYSTEM"
            val body = when (m.kind) {
                MessageKind.TEXT -> m.maskedText.replace('\n', ' ').let {
                    if (it.length > MAX_MESSAGE_CHARS) it.take(MAX_MESSAGE_CHARS) + "..." else it
                }

                else -> "<${m.kind.name.lowercase()}>" +
                    m.maskedText.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            }
            return "[$number] ${WHEN.format(m.dateTime)} $who: $body"
        }

        fun cost(m: AnalysisMessage): Int = line(99, m).length + 1
    }
}
