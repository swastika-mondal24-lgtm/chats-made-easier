package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import java.time.LocalDate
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

    /**
     * "Ask the chat": the answer cites the messages it used. A question about
     * people ("who is most responsible") goes to [People] instead: counted
     * evidence first, then the model's judgement of it. That part also works
     * without a model (the ranking alone).
     */
    suspend fun ask(
        messages: List<AnalysisMessage>,
        question: String,
        names: Map<Alias, String>,
        onPiece: (String) -> Unit = {}
    ): Answer {
        val tagged = Names.toTags(question, names)
        People.question(tagged)?.let { return people(messages, it, tagged, onPiece) }
        val generator = required
        val context = ContextPicker.forQuestion(messages, tagged)
        if (context.isEmpty) return Answer("", emptyList(), 0)
        val text = generator.generate(Prompts.ask(context, tagged, Language.of(question)), Sampling.EXACT, onPiece)
        val clean = Read.withoutBadCitations(Read.clean(text), context)
        return Answer(clean, Read.citations(clean, context), context.messages.size)
    }

    private suspend fun people(
        messages: List<AnalysisMessage>,
        question: PeopleQuestion,
        tagged: String,
        onPiece: (String) -> Unit
    ): Answer {
        val ranking = People.rank(messages, question)
        val evidence = People.evidenceContext(ranking)
        val generator = model
        if (generator == null || evidence.isEmpty) return Answer("", emptyList(), evidence.messages.size, ranking)
        val prompt = Prompts.people(ranking, evidence, tagged, Language.of(tagged))
        val clean = Read.withoutBadCitations(Read.clean(generator.generate(prompt, Sampling.EXACT, onPiece)), evidence)
        return Answer(clean, Read.citations(clean, evidence), evidence.messages.size, ranking)
    }

    /** True when [question] is about people, which works without a model (the ranking alone). */
    fun isAboutPeople(question: String, names: Map<Alias, String>): Boolean =
        People.question(Names.toTags(question, names)) != null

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

    /**
     * A timetable for what the person asked (step 13d):
     * 1. Code finds every message with a date or time ([Dates]) and works out
     *    the real date; with a topic ("exam timetable"), only plans about it.
     * 2. The model, if loaded, reads those messages (plus the best matches for
     *    the request) and the worked-out dates, and writes rows citing them.
     * 3. Code checks the rows ([Schedule]): real dates, sorted, past and
     *    clashing rows marked. With no model, or no usable row, the rows are
     *    made from the chat's dates directly.
     * [today] decides which rows are past.
     */
    suspend fun timetable(
        messages: List<AnalysisMessage>,
        request: String,
        names: Map<Alias, String>,
        today: LocalDate = LocalDate.now(),
        onPiece: (String) -> Unit = {}
    ): Timetable {
        val tagged = Names.toTags(request, names)
        val all = Dates.plans(messages)
        // "make an exam timetable" is about exams: the request's own words are not a topic.
        val matcher = ContextPicker.topicMatcher(
            Words.of(tagged).filterNot { it.lowercase() in TIMETABLE_WORDS }.joinToString(" ")
        )
        val plans = (matcher?.let { m -> all.filter { m(it.message) }.ifEmpty { null } } ?: all).takeLast(MAX_PLANS)
        val generator = model
        if (generator == null) return codeTimetable(plans, messages, today)

        val picked = ContextPicker.forQuestion(messages, tagged, preferDates = true)
        val chosen = (plans.map { it.message } + picked.messages).distinctBy { it.sequence }.sortedBy { it.sequence }
        val context = ChatContext(fit(chosen, plans.mapTo(HashSet()) { it.message.sequence }))
        if (context.isEmpty) return Timetable(emptyList(), "")
        val numbers = context.messages.withIndex().associate { (i, m) -> m.sequence to i + 1 }
        val dates = plans.mapNotNull { p -> numbers[p.message.sequence]?.let { "[$it] = " + Schedule.label(p) } }
        val prompt = Prompts.timetable(context, tagged, Language.of(request), dates)
        val text = Read.clean(generator.generate(prompt, Sampling.LIST, onPiece))
        val read = Read.timetable(text, context)
        if (read.slots.isEmpty() && plans.isNotEmpty()) return codeTimetable(plans, messages, today)
        return Timetable(Schedule.finish(read.slots, messages, today), read.raw)
    }

    private fun codeTimetable(plans: List<Plan>, messages: List<AnalysisMessage>, today: LocalDate): Timetable =
        Timetable(Schedule.finish(Schedule.fromChat(plans), messages, today), "", fromChat = true)

    /** Keeps [messages] within the prompt budget, dropping non-plan messages first, then the oldest. */
    private fun fit(messages: List<AnalysisMessage>, plans: Set<Long>): List<AnalysisMessage> {
        val kept = messages.toMutableList()
        fun cost() = kept.sumOf { ChatContext.cost(it) } + kept.map { it.dateTime.toLocalDate() }.distinct().size *
            ChatContext.DAY_COST
        while (kept.isNotEmpty() && cost() > ContextPicker.BUDGET) {
            val drop = kept.indexOfFirst { it.sequence !in plans }.takeIf { it >= 0 } ?: 0
            kept.removeAt(drop)
        }
        return kept
    }

    /**
     * Step 13e: the person types one task ("organise the farewell"); the model
     * breaks it into subtasks, reading what the chat says about it. With the
     * person's [rule], the model also picks who does each (checked against
     * [members]); otherwise, or where it named nobody valid, code shares them
     * out by [criterion]. Returns the subtasks and the split.
     */
    suspend fun subtasks(
        messages: List<AnalysisMessage>,
        goal: String,
        rule: String,
        names: Map<Alias, String>,
        members: List<Activity>,
        excluded: Set<Alias>,
        criterion: Criterion,
        onPiece: (String) -> Unit = {}
    ): Pair<List<String>, WorkSplit> {
        val generator = required
        val taggedGoal = Names.toTags(goal, names)
        val taggedRule = Names.toTags(rule, names)
        val able = members.filter { it.weight > 0 && it.member !in excluded }
        val context = ContextPicker.forQuestion(messages, taggedGoal, budget = SUBTASK_BUDGET)
        val prompt = Prompts.subtasks(taggedGoal, taggedRule, able, context, Language.of(goal))
        val read = Read.subtasks(
            Read.clean(generator.generate(prompt, Sampling.LIST, onPiece)),
            able.mapTo(HashSet()) {
                it.member
            }
        )
        val tasks = read.map { it.first }
        val fixed = read.mapNotNull { (task, who) -> who?.let { task to it } }.toMap()
        return tasks to WorkShare.split(tasks, members, excluded, messages, criterion, fixed)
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

        /** Chat read for subtasks: enough to see the group's plans, short enough to leave room for the list. */
        private const val SUBTASK_BUDGET = 3_000

        private val TIMETABLE_WORDS = setOf(
            "make", "create", "timetable", "schedule", "plan", "plans", "calendar", "banao", "bana", "banado", "for",
            "next", "week", "month", "upcoming", "all", "dates"
        )

        /** Dated messages a timetable reads at most: the newest. */
        private const val MAX_PLANS = 40
        private const val REPLY_MESSAGES = 30
    }
}
