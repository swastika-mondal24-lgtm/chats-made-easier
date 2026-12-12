package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Text in, text out: the only thing this module needs from a model. The app
 * wraps the loaded LiteRT-LM model in one; tests pass a fake that returns
 * canned text. (Python: a callable `generate(prompt, on_piece) -> str`.)
 *
 * `suspend` means the call may pause without blocking a thread (like an
 * `async def` in Python); [onPiece] receives the reply as it streams so the
 * screen can show it growing.
 */
fun interface TextGenerator {
    suspend fun generate(prompt: String, onPiece: (String) -> Unit): String
}

/**
 * The step 13 features, each as: pick messages, build a prompt, run the
 * model, read and check its output. Input is always masked messages from an
 * AnalysisInput (the app's only door to them) plus names for turning names
 * the person typed into tags.
 */
class Assistant(private val model: TextGenerator) {
    /** "Ask the chat": the answer cites the messages it used. */
    suspend fun ask(
        messages: List<AnalysisMessage>,
        question: String,
        names: Map<Alias, String>,
        onPiece: (String) -> Unit = {}
    ): Answer {
        val tagged = Names.toTags(question, names)
        val context = ContextPicker.forQuestion(messages, tagged)
        if (context.isEmpty) return Answer("", emptyList(), 0)
        val text = model.generate(Prompts.ask(context, tagged, Language.of(question)), onPiece)
        val clean = Read.withoutBadCitations(text.trim(), context)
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
        val all = ContextPicker.chunks(messages)
        val chunks = all.takeLast(maxChunks)
        val found = ArrayList<Decision>()
        chunks.forEachIndexed { i, chunk ->
            onProgress(i, chunks.size)
            currentCoroutineContext().ensureActive() // stop between slices when the person cancels
            val text = model.generate(Prompts.decisions(chunk)) {}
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
        val context = ContextPicker.recent(messages, REPLY_BUDGET, max = REPLY_MESSAGES)
        if (context.isEmpty) return emptyList()
        // The chat's own language (what they write), unless the person typed their wish in another.
        val language = if (intent.isNotBlank()) Language.of(intent) else Language.of(context.text)
        val text = model.generate(Prompts.replies(context, Names.toTags(intent, names), me, language), onPiece)
        return Read.replies(text)
    }

    /** A timetable from the chat's dates and plans for what the person asked. */
    suspend fun timetable(
        messages: List<AnalysisMessage>,
        request: String,
        names: Map<Alias, String>,
        onPiece: (String) -> Unit = {}
    ): Timetable {
        val tagged = Names.toTags(request, names)
        val context = ContextPicker.forQuestion(messages, tagged, preferDates = true)
        if (context.isEmpty) return Timetable(emptyList(), "")
        return Read.timetable(model.generate(Prompts.timetable(context, tagged, Language.of(request)), onPiece))
    }

    /** Words the announcement of a split the app already made. */
    suspend fun announce(split: WorkSplit, messages: List<AnalysisMessage>, onPiece: (String) -> Unit = {}): String {
        val language = Language.of(ContextPicker.recent(messages, REPLY_BUDGET, max = REPLY_MESSAGES).text)
        return model.generate(Prompts.announce(split, language), onPiece).trim()
    }

    companion object {
        /**
         * Slices read for one timeline: about 6,000 characters each, so 8 is
         * roughly the last 1,000-1,500 messages. Each slice is one model call
         * (seconds on a Galaxy S24+); more would keep the person waiting
         * minutes. The screen says from which date it covers.
         */
        const val MAX_CHUNKS = 8
        private const val REPLY_BUDGET = 3_000
        private const val REPLY_MESSAGES = 30
    }
}
