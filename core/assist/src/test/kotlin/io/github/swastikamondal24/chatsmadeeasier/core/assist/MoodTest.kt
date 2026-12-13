package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoodTest {
    private fun feel(text: String) = MoodWords.feel(text)

    @Test
    fun wordsAndEmojiInThreeWaysOfWriting() {
        assertEquals(Feeling.GRATEFUL, feel("thanks bro")?.first)
        assertEquals(Feeling.GRATEFUL, feel("shukriya")?.first)
        assertEquals(Feeling.ANGRY, feel("kya bakwas hai")?.first)
        assertEquals(Feeling.WORRIED, feel("exam ki tension")?.first)
        // "\u0916\u0941\u0936" is khush (happy) in Devanagari.
        assertEquals(
            Feeling.HAPPY,
            feel("\u0906\u091C \u092E\u0948\u0902 \u0916\u0941\u0936 \u0939\u0942\u0901")?.first
        )
        // Crying face and folded hands emoji.
        assertEquals(Feeling.SAD, feel("result aa gaya \uD83D\uDE2D")?.first)
        assertEquals(Feeling.GRATEFUL, feel("\uD83D\uDE4F")?.first)
        assertEquals(Feeling.EXCITED, feel("can't wait for the trip")?.first)
        assertNull(feel("ok 5 baje library"))
    }

    @Test
    fun negationCancelsAndIntensifiersStrengthen() {
        assertNull(feel("I am not happy"))
        assertNull(feel("koi tension nahi"))
        assertNull(feel("gussa mat karo"))
        assertEquals(1, feel("sad")?.second)
        assertEquals(2, feel("bahut sad")?.second)
        assertEquals(2, feel("sad!!")?.second)
    }

    @Test
    fun theStrongestSignalWinsAndTiesGoToTheHarderFeeling() {
        // An emoji (clear, 2) beats a plain word (1).
        assertEquals(Feeling.SAD, feel("nice \uD83D\uDE22")?.first)
        // Equal strength: the negative one is kept, so problems are not hidden by a polite word.
        assertEquals(Feeling.ANGRY, feel("thanks for nothing, worst plan")?.first)
    }

    @Test
    fun reportCountsDaysMembersAndHighlights() {
        val messages = listOf(
            Chats.msg(1, Chats.P1, "thanks yaar \uD83D\uDE4F", minutes = 0),
            Chats.msg(2, Chats.P2, "bahut tension ho rahi hai", minutes = 10),
            Chats.msg(3, Chats.P1, "ok", minutes = 20),
            Chats.msg(4, Chats.P2, "worst day ever \uD83D\uDE21", minutes = 24 * 60),
            Chats.msg(5, Chats.P1, "", minutes = 24 * 60 + 5, kind = MessageKind.MEDIA_OMITTED)
        )
        val labels = Mood.byWords(messages)
        assertEquals(4, labels.size) // media has no words to read
        val report = Mood.report(labels)
        assertEquals(1, report.counts[Feeling.GRATEFUL])
        assertEquals(1, report.counts[Feeling.WORRIED])
        assertEquals(1, report.counts[Feeling.ANGRY])
        assertEquals(1, report.counts[Feeling.NEUTRAL])
        assertEquals(2, report.days.size)
        assertTrue(report.days[0].score > report.days[1].score) // the second day was harder
        assertEquals(Feeling.ANGRY, report.days[1].top)
        val p1 = report.members.first { it.member == Chats.P1 }
        assertEquals(Feeling.GRATEFUL, p1.top)
        assertEquals(1L, report.brightest.single().message.sequence)
        assertEquals(listOf(4L, 2L), report.darkest.map { it.message.sequence })
        assertEquals(0, report.checkedByModel)
    }

    @Test
    fun onlyMessagesWorthAModelsTimeAreSent() {
        val labels = Mood.byWords(
            listOf(
                Chats.msg(1, Chats.P1, "ok"),
                Chats.msg(2, Chats.P2, "haan"),
                Chats.msg(3, Chats.P1, "\uD83D\uDE02"),
                Chats.msg(4, Chats.P2, "kal library mein milte hai sab log")
            )
        )
        // Newest first: the long one, then the emoji; "ok" and "haan" stay with the word list.
        assertEquals(listOf(4L, 3L), Mood.worthChecking(labels).map { it.message.sequence })
    }

    @Test
    fun batchesRespectCountAndLength() {
        val short = (1L..70L).map { Chats.msg(it, Chats.P1, "message $it") }
        assertEquals(listOf(30, 30, 10), Mood.batches(short).map { it.messages.size })
        val long = (1L..10L).map { Chats.msg(it, Chats.P1, "y".repeat(390)) }
        // About 410 characters each: a 1,000-character budget fits two per batch.
        assertEquals(5, Mood.batches(long, budget = 1_000).size)
    }

    @Test
    fun modelFeelingNamesAreForgiving() {
        assertEquals(Feeling.HAPPY, Feeling.of(" Happy."))
        assertEquals(Feeling.WORRIED, Feeling.of("anxious"))
        assertEquals(Feeling.ANGRY, Feeling.of("frustrated"))
        assertNull(Feeling.of("furious-ish"))
    }
}
