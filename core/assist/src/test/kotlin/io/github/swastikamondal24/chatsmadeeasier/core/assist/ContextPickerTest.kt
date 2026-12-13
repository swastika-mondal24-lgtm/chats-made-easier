package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextPickerTest {
    @Test
    fun picksMatchingMessagesWithNeighbours() {
        val context = ContextPicker.forQuestion(Chats.PROJECT, "who makes the graphs?")
        val seqs = context.messages.map { it.sequence }
        // Message 4 and 5 mention graphs; neighbours 2..7 come with them.
        assertEquals((2L..7L).toList(), seqs)
        // The date once per day, then "[n] time sender: text".
        assertTrue(context.text.startsWith("## Sat 14 Mar 2026\n[1] 09:20 PERSON_2: friday 5 pm tak"))
    }

    @Test
    fun tagsFindWhatTheMemberSaidAndWhatOthersSaidAboutThem() {
        val all = ContextPicker.forQuestion(Chats.PROJECT, "what will PERSON_2 do").messages.map { it.sequence }
        // Sent by PERSON_2: 2, 6, 8, 11. Mentions PERSON_2: 5.
        assertTrue(all.containsAll(listOf(2L, 5L, 6L, 8L, 11L)))

        val tight = ContextPicker.forQuestion(Chats.PROJECT, "what will PERSON_2 do", budget = 120).messages
        assertTrue(tight.isNotEmpty())
        assertTrue(tight.all { it.senderAlias == Chats.P2 || it.maskedText.contains("PERSON_2") })
        assertEquals(11L, tight.last().sequence) // equal matches: the newest first
    }

    @Test
    fun hindiScriptQuestionFindsRomanHinglishAndEnglishMessages() {
        val chat = filler(40) + listOf(
            Chats.msg(41, Chats.P2, "pariksha ka syllabus bhejo"),
            Chats.msg(42, Chats.P3, "exam monday ko hai")
        ) + filler(40, from = 43)
        // "\u092a\u0930\u0940\u0915\u094d\u0937\u093e \u0915\u092c \u0939\u0948" is "pariksha kab hai" in Devanagari.
        val seqs = ContextPicker.forQuestion(
            chat,
            "\u092a\u0930\u0940\u0915\u094d\u0937\u093e \u0915\u092c \u0939\u0948",
            budget = 400
        )
            .messages.map { it.sequence }
        assertTrue(seqs.containsAll(listOf(41L, 42L)))
    }

    @Test
    fun hinglishSpellingsMatch() {
        val chat = filler(30) + listOf(Chats.msg(31, Chats.P2, "achha thik hai, kal milte hai")) + filler(30, from = 32)
        val seqs = ContextPicker.forQuestion(chat, "accha theek", budget = 120).messages.map { it.sequence }
        assertEquals(listOf(31L), seqs)
    }

    @Test
    fun rareWordsOutweighCommonOnes() {
        // "meeting" is in ten messages, "library" in one: with room for one line, library wins.
        val chat = (1L..10L).map { Chats.msg(it, Chats.P1, "meeting ka link bhejo $it") } +
            Chats.msg(11, Chats.P2, "library mein 4 baje") +
            (12L..20L).map { Chats.msg(it, Chats.P3, "kuch bhi random baat $it") }
        val seqs = ContextPicker.forQuestion(chat, "library meeting", budget = 80).messages.map { it.sequence }
        assertEquals(listOf(11L), seqs)
    }

    @Test
    fun synonymsBridgeLanguages() {
        val chat = filler(20) + Chats.msg(21, Chats.P2, "paise kal tak bhej dena") + filler(20, from = 22)
        val seqs = ContextPicker.forQuestion(chat, "how much money", budget = 80).messages.map { it.sequence }
        assertEquals(listOf(21L), seqs)
    }

    @Test
    fun theDateLineCountsAgainstTheBudget() {
        val context = ContextPicker.recent(Chats.PROJECT, budget = 100)
        assertTrue(context.text.length <= 100)
    }

    /** Neutral synthetic messages that match nothing the tests ask about. */
    private fun filler(count: Int, from: Int = 1) =
        (from until from + count).map { Chats.msg(it.toLong(), Chats.P1, "random baat number $it") }

    @Test
    fun noMatchFallsBackToTheNewestMessages() {
        val context = ContextPicker.forQuestion(Chats.PROJECT, "what happened", budget = 200)
        assertEquals(12L, context.messages.last().sequence)
        assertTrue(context.text.length <= 200)
    }

    @Test
    fun chunksCoverEveryContributionInOrder() {
        val chunks = ContextPicker.chunks(Chats.PROJECT, budget = 150)
        assertTrue(chunks.size > 2)
        assertEquals(Chats.PROJECT.map { it.sequence }, chunks.flatMap { c -> c.messages.map { it.sequence } })
        chunks.forEach { assertTrue(it.text.length <= 150 || it.messages.size == 1) }
    }

    @Test
    fun longMessagesAreCut() {
        val long = Chats.msg(1, Chats.P1, "x".repeat(2_000))
        assertTrue(ChatContext.line(1, long).length < ChatContext.MAX_MESSAGE_CHARS + 40)
    }

    // ---- step 13c: links and files -----------------------------------------

    private fun media(seq: Long, text: String) = Chats.msg(seq, Chats.P3, text, kind = MessageKind.MEDIA_OMITTED)

    @Test
    fun aLinksQuestionListsTheLinksAlthoughTheyAreOnlyTags() {
        val chat = filler(20) + Chats.msg(21, Chats.P2, "notes yaha hai URL_1") + filler(20, from = 22) +
            Chats.msg(42, Chats.P1, "URL_2") + filler(10, from = 43)
        for (q in listOf("give me all the links", "send the drive link", "links bhejo")) {
            val seqs = ContextPicker.forQuestion(chat, q, budget = 400).messages.map { it.sequence }
            assertTrue("$q -> $seqs", seqs.containsAll(listOf(21L, 42L)))
        }
    }

    @Test
    fun topicMatchesComeBeforeOtherLinks() {
        val chat = filler(20) + Chats.msg(21, Chats.P2, "physics notes URL_1") + filler(20, from = 22) +
            Chats.msg(42, Chats.P1, "URL_2") + filler(10, from = 43)
        // Room for one line: the link about physics wins over the bare one.
        val seqs = ContextPicker.forQuestion(chat, "physics link", budget = 70).messages.map { it.sequence }
        assertEquals(listOf(21L), seqs)
    }

    @Test
    fun aFilesQuestionFindsSharedFilesByName() {
        val chat = filler(20) + media(21, "Physics notes.pdf \u2022 3 pages document omitted") + filler(20, from = 22) +
            media(42, "<attached: 00000042-PHOTO-2026-03-14.jpg>") + filler(10, from = 53)
        val pdf = ContextPicker.forQuestion(chat, "send the physics pdf", budget = 400).messages.map { it.sequence }
        assertTrue("$pdf", 21L in pdf)
        val all = ContextPicker.forQuestion(chat, "which files were shared", budget = 400).messages.map { it.sequence }
        assertTrue("$all", all.containsAll(listOf(21L, 42L)))
    }

    @Test
    fun filesShowTheirNameToTheModel() {
        assertEquals(
            "[1] 09:10 PERSON_3: <file: Physics notes.pdf>",
            ChatContext.line(1, media(1, "Physics notes.pdf \u2022 3 pages document omitted"))
        )
        assertEquals(
            "[1] 09:10 PERSON_3: <file: 00000042-PHOTO-2026-03-14.jpg>",
            ChatContext.line(1, media(1, "<attached: 00000042-PHOTO-2026-03-14.jpg>"))
        )
        assertEquals("[1] 09:10 PERSON_3: <media_omitted>", ChatContext.line(1, media(1, "<Media omitted>")))
        assertEquals("[1] 09:10 PERSON_3: <media_omitted>", ChatContext.line(1, media(1, "image omitted")))
        assertTrue(ChatContext.isFile(Chats.msg(1, Chats.P1, "IMG-20260314-WA0001.jpg (file attached)")))
    }
}
