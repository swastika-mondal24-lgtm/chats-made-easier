package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * The Assist features, each as: pick messages, build a prompt, run the
 * model, read and check its output. Input is always masked messages from an
 * AnalysisInput (the app's only door to them) plus names for turning names
 * the person typed into tags.
 *
 * [model] is null when no model is loaded: only [mood] works then (from words
 * and emoji alone); the others need the model and fail if called without one.
 */
class Assistant(private val model: TextGenerator?) {
    private val required: TextGenerator get() = checkNotNull(model) { "This feature needs the model." }

    /** "Ask the chat": the answer cites the messages it used. */
    suspend fun ask(
        messages: List<AnalysisMessage>,
        question: String,
        names: Map<Alias, String>,
        onPiece: (String) -> Unit = {}
    ): Answer {
        val generator = required
        val tagged = Names.toTags(question, names)
        val context = ContextPicker.forQuestion(messages, tagged)
        if (context.isEmpty) return Answer("", emptyList(), 0)
        val text = generator.generate(Prompts.ask(context, tagged, Language.of(question)), Sampling.EXACT, onPiece)
        val clean = Read.withoutBadCitations(Read.clean(text), context)
        return Answer(clean, Read.citations(clean, context), context.messages.size)
    }

    /**
     * Decisions over [messages] (already cut to the chosen period). Reads the
     * newest [maxChunks] slices, one model call each; [onProgress] gets
     * (slices done, slices to read).
     */
    suspend fun decisions(
        messages: List<AnalysisMessage>,
        maxChunks: Int = MAX_CHUNKS,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): Timeline {
        val generator = required
        val all = ContextPicker.chunks(messages)
        val chunks = all.takeLast(maxChunks)
        val found = ArrayList<Decision>()
        chunks.forEachIndexed { i, chunk ->
            onProgress(i, chunks.size)
            currentCoroutineContext().ensureActive() // stop between slices when the person cancels
            val text = generator.generate(Prompts.decisions(chunk), Sampling.LIST) {}
            found += Read.decisions(text, chunk)
        }
        onProgress(chunks.size, chunks.size)
        val ordered = Read.dedupe(found.sortedBy { it.sequence })
        return Timeline(ordered, chunks.size, all.size, chunks.firstOrNull()?.messages?.firstOrNull()?.dateTime)
    }

    /** Three reply drafts in the chat's language, written as [me] when known. */
    suspend fun replies(
        messages: List<AnalysisMessage>,
        intent: String,
        me: Alias?,
        names: Map<Alias, String>,
        onPiece: (String) -> Unit = {}
    ): List<String> {
        val generator = required
        val context = ContextPicker.recent(messages, REPLY_BUDGET, max = REPLY_MESSAGES)
        if (context.isEmpty) return emptyList()
        // The chat's own language (what they write), unless the person typed their wish in another.
        val language = if (intent.isNotBlank()) Language.of(intent) else Language.of(context.text)
        val prompt = Prompts.replies(context, Names.toTags(intent, names), me, language)
        return Read.replies(Read.clean(generator.generate(prompt, Sampling.DRAFT, onPiece)))
    }

    /** A timetable from the chat's dates and plans for what the person asked. */
    suspend fun timetable(
        messages: List<AnalysisMessage>,
        request: String,
        names: Map<Alias, String>,
        onPiece: (String) -> Unit = {}
    ): Timetable {
        val generator = required
        val tagged = Names.toTags(request, names)
        val context = ContextPicker.forQuestion(messages, tagged, preferDates = true)
        if (context.isEmpty) return Timetable(emptyList(), "")
        val text = generator.generate(Prompts.timetable(context, tagged, Language.of(request)), Sampling.LIST, onPiece)
        return Read.timetable(Read.clean(text))
    }

    /** Words the announcement of a split the app already made. */
    suspend fun announce(split: WorkSplit, messages: List<AnalysisMessage>, onPiece: (String) -> Unit = {}): String {
        val generator = required
        val language = Language.of(ContextPicker.recent(messages, REPLY_BUDGET, max = REPLY_MESSAGES).text)
        return Read.clean(generator.generate(Prompts.announce(split, language), Sampling.DRAFT, onPiece))
    }

    /**
     * Mood of [messages]: every text message gets a feeling from its words and
     * emoji; with a model, the newest messages worth checking (at most
     * [maxBatches] batches of [Mood.BATCH]) are labelled again by the model,
     * which reads tone, sarcasm and Hinglish phrasing. [onProgress] gets
     * (batches done, batches to read). Without a model it is instant.
     */
    suspend fun mood(
        messages: List<AnalysisMessage>,
        maxBatches: Int = MAX_MOOD_BATCHES,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): MoodReport {
        val byWords = Mood.byWords(messages)
        val generator = model ?: return Mood.report(byWords)
        val picked = Mood.worthChecking(byWords).take(maxBatches * Mood.BATCH).map { it.message }
        val batches = Mood.batches(picked.sortedBy { it.sequence })
        val byModel = HashMap<Long, Labelled>()
        batches.forEachIndexed { i, batch ->
            onProgress(i, batches.size)
            currentCoroutineContext().ensureActive()
            val text = generator.generate(Prompts.mood(batch), Sampling.LIST) {}
            for (label in Read.mood(text, batch)) byModel[label.message.sequence] = label
        }
        onProgress(batches.size, batches.size)
        // The model's label wins where it gave one; a line it skipped keeps the word label.
        return Mood.report(byWords.map { byModel[it.message.sequence] ?: it })
    }

    companion object {
        /**
         * Slices read for one timeline: about 6,000 characters each, so 8 is
         * roughly the last 1,000-1,500 messages. Each slice is one model call
         * (seconds on a Galaxy S24+); more would keep the person waiting
         * minutes. The screen says from which date it covers.
         */
        const val MAX_CHUNKS = 8

        /** 5 batches of 30: the newest 150 messages worth a closer look, about a minute on a Galaxy S24+. */
        const val MAX_MOOD_BATCHES = 5
        private const val REPLY_BUDGET = 3_000
        private const val REPLY_MESSAGES = 30
    }
}
