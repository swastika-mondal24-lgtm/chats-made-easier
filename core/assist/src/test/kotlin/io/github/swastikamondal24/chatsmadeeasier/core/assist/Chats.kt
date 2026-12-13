package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.LocalDateTime

/** Synthetic, already masked chats for tests. No real person, number or chat. */
internal object Chats {
    val P1 = Alias("PERSON_1")
    val P2 = Alias("PERSON_2")
    val P3 = Alias("PERSON_3")
    val P4 = Alias("PERSON_4")
    val NAMES = mapOf(P1 to "Asha Verma", P2 to "Ravi", P3 to "Meena Iyer", P4 to "Kabir")
    private val START = LocalDateTime.of(2026, 3, 14, 9, 0)

    fun msg(seq: Long, who: Alias?, text: String, minutes: Long = seq * 10, kind: MessageKind = MessageKind.TEXT) =
        AnalysisMessage(seq, START.plusMinutes(minutes), who, kind, text)

    /** A small project group in Hinglish and English. */
    val PROJECT: List<AnalysisMessage> = listOf(
        msg(1, P1, "guys lab report kab submit karna hai?"),
        msg(2, P2, "friday 5 pm tak, sir ne bola"),
        msg(3, P3, "ok"),
        msg(4, P1, "graphs kaun banayega?"),
        msg(5, P3, "graphs main kar dungi, PERSON_2 tables karega"),
        msg(6, P2, "theek hai, tables mere"),
        msg(7, P1, "aur viva ke liye kya padhna hai"),
        msg(8, P2, "chapter 3 and 4 only"),
        msg(9, P3, "", kind = MessageKind.MEDIA_OMITTED),
        msg(10, P1, "final: we meet in the library at 4 on thursday"),
        msg(11, P2, "done"),
        msg(12, P3, "canteen chalein?")
    )

    /** Messages with clear feelings, in English, Hinglish and Hindi (synthetic). */
    val MOODY: List<AnalysisMessage> = listOf(
        msg(1, P1, "thanks yaar, you saved me \uD83D\uDE4F"),
        msg(2, P2, "kal ka exam soch ke bahut tension ho rahi hai"),
        msg(3, P3, "ok 5 baje"),
        msg(4, P1, "ye bakwas plan kisne banaya"),
        msg(5, P2, "\u092c\u0939\u0941\u0924 \u0916\u0941\u0936 \u0939\u0942\u0901 \u0906\u091c"),
        msg(6, P3, "I am not happy with the marks")
    )
}
