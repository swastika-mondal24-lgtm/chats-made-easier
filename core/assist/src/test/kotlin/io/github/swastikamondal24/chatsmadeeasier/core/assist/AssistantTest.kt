package io.github.swastikamondal24.chatsmadeeasier.core.assist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The features end to end with a fake model that records prompts and returns canned text. */
class AssistantTest {
    private class FakeModel(private val reply: (String) -> String) : TextGenerator {
        val prompts = ArrayList<String>()
        val samplings = ArrayList<Sampling>()

        override suspend fun generate(prompt: String, sampling: Sampling, onPiece: (String) -> Unit): String {
            prompts += prompt
            samplings += sampling
            return reply(prompt).also(onPiece)
        }
    }

    @Test
    fun askSendsTagsNeverNamesAndReturnsSources() = runBlocking {
        val model = FakeModel { "Meena makes graphs [5], Ravi tables [6][99]." }
        val answer = Assistant(model).ask(Chats.PROJECT, "Who makes graphs, Meena or Ravi?", Chats.NAMES)
        val prompt = model.prompts.single()
        assertFalse(prompt.contains("Meena") || prompt.contains("Ravi"))
        assertTrue(prompt.contains("Question: Who makes graphs, PERSON_3 or PERSON_2?"))
        assertTrue(prompt.contains("Write in English."))
        assertEquals(listOf(5, 6), answer.sources.map { it.first })
        assertFalse(answer.text.contains("[99]"))
    }

    @Test
    fun hinglishQuestionGetsAHinglishAnswer() = runBlocking {
        val model = FakeModel { "Friday 5 pm [1]" }
        Assistant(model).ask(Chats.PROJECT, "report kab submit karna hai", Chats.NAMES)
        assertTrue(model.prompts.single().contains("Write in Hinglish"))
    }

    @Test
    fun decisionsReadEverySliceAndMapToRealMessages() = runBlocking {
        // Every slice "finds" a decision at its first line, and the same one twice.
        val model = FakeModel { "[1] | Same decision\n[1] | same decision." }
        // 300 synthetic messages of about 60 characters: more than two slices.
        val messages = (1L..300L).map {
            Chats.msg(it, Chats.P1, "plan item number $it for the trip, nothing decided yet")
        }
        val progress = ArrayList<Pair<Int, Int>>()
        val timeline = Assistant(model).decisions(messages, maxChunks = 2) { d, t -> progress += d to t }
        assertEquals(2, timeline.read)
        assertEquals(1, timeline.decisions.size) // deduplicated across slices
        assertEquals(2 to 2, progress.last())
        assertTrue(timeline.total > 2)
        // Only the newest slices were read: coverage starts after the first message.
        assertTrue(timeline.coveredFrom!! > messages.first().dateTime)
    }

    @Test
    fun repliesAreWrittenAsMeInTheChatsLanguage() = runBlocking {
        val model = FakeModel { "1. haan chalo\n2. abhi nahi\n3. 10 min me aata hu" }
        val replies = Assistant(model).replies(Chats.PROJECT, "", Chats.P1, Chats.NAMES)
        assertEquals(3, replies.size)
        val prompt = model.prompts.single()
        assertTrue(prompt.contains("PERSON_1 (the person using this app)"))
        assertTrue(prompt.contains("Write in Hinglish"))
    }

    @Test
    fun timetablePrefersDatedMessages() = runBlocking {
        val model = FakeModel { "Thu | 4 pm | library | all\nFri | 5 pm | submit | -" }
        val table = Assistant(model).timetable(Chats.PROJECT, "plan for the report", Chats.NAMES)
        assertEquals(2, table.slots.size)
        assertTrue(model.prompts.single().contains("friday 5 pm tak"))
    }

    @Test
    fun announcementListsTheComputedSplit() = runBlocking {
        val model = FakeModel { "ok" }
        val activity = WorkShare.activity(listOf(Chats.P1, Chats.P2), Chats.PROJECT)
        val split = WorkShare.split(listOf("slides", "demo"), activity)
        Assistant(model).announce(split, Chats.PROJECT)
        val prompt = model.prompts.single()
        assertTrue(prompt.contains("PERSON_1: ") && prompt.contains("slides"))
    }

    @Test
    fun eachTaskSamplesAsItNeeds() = runBlocking {
        val model = FakeModel { "[2] | Report due Friday" }
        val assistant = Assistant(model)
        assistant.ask(Chats.PROJECT, "report kab hai", Chats.NAMES)
        assistant.decisions(Chats.PROJECT)
        assistant.replies(Chats.PROJECT, "", null, Chats.NAMES)
        // Facts: low temperature; line lists: lowest; drafts: some variety.
        assertEquals(listOf(Sampling.EXACT, Sampling.LIST, Sampling.DRAFT), model.samplings)
    }

    @Test
    fun answersAreTidied() = runBlocking {
        val model = FakeModel { "**Answer:** Friday 5 pm [2].\nFriday 5 pm [2].\n\n\n## Note\nAsk sir [2]." }
        val answer = Assistant(model).ask(Chats.PROJECT, "report kab submit karna hai", Chats.NAMES)
        assertEquals("Friday 5 pm [2].\n\nNote\nAsk sir [2].", answer.text)
    }

    @Test
    fun theQuestionComesFirstAndLast() = runBlocking {
        val model = FakeModel { "ok" }
        Assistant(model).ask(Chats.PROJECT, "who makes the graphs?", Chats.NAMES)
        val prompt = model.prompts.single()
        // Small models weigh the end of the prompt most: the question is repeated right before "Answer:".
        assertTrue(prompt.trimEnd().endsWith("Question: who makes the graphs?\nAnswer:"))
        assertTrue(prompt.indexOf("Question:") < prompt.indexOf("Chat:"))
    }

    @Test
    fun moodWithoutAModelUsesWordsAndEmojiOnly() = runBlocking {
        val report = Assistant(null).mood(Chats.MOODY)
        assertEquals(0, report.checkedByModel)
        assertEquals(Chats.MOODY.size, report.labelled)
        assertTrue((report.counts[Feeling.GRATEFUL] ?: 0) >= 1)
        assertTrue((report.counts[Feeling.WORRIED] ?: 0) >= 1)
    }

    @Test
    fun moodModelLabelsWinAndOnlyTagsReachTheModel() = runBlocking {
        // The model calls message 1 of each batch angry; everything else is left to the word list.
        val model = FakeModel { "[1] | angry | 3\n[2] | not-a-feeling | 2\n[99] | happy | 1" }
        val progress = ArrayList<Pair<Int, Int>>()
        val report = Assistant(model).mood(Chats.MOODY) { d, t -> progress += d to t }
        assertEquals(1, model.prompts.size)
        assertEquals(Sampling.LIST, model.samplings.single())
        assertFalse(model.prompts.single().contains("Asha") || model.prompts.single().contains("Ravi"))
        assertEquals(1, report.checkedByModel)
        assertEquals(1 to 1, progress.last())
        val first = Mood.worthChecking(Mood.byWords(Chats.MOODY)).minBy { it.message.sequence }.message
        val labelled = report.darkest.first { it.message.sequence == first.sequence }
        assertEquals(Feeling.ANGRY, labelled.feeling)
        assertTrue(labelled.byModel)
    }

    @Test
    fun moodReadsAtMostTheNewestBatches() = runBlocking {
        val model = FakeModel { "" }
        val messages = (1L..200L).map { Chats.msg(it, Chats.P1, "thanks yaar, this message number $it helped a lot") }
        Assistant(model).mood(messages, maxBatches = 2)
        assertEquals(2, model.prompts.size)
        // The newest 60 messages, oldest first within them: message 141 opens the first batch.
        assertTrue(model.prompts.first().contains("[1] PERSON_1: thanks yaar, this message number 141 helped"))
    }

    @Test(expected = IllegalStateException::class)
    fun featuresOtherThanMoodNeedTheModel() {
        runBlocking { Assistant(null).ask(Chats.PROJECT, "kab", Chats.NAMES) }
    }
}
