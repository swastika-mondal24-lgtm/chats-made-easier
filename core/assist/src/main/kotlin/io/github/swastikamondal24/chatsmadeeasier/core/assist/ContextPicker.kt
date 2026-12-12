package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Signals
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind

/**
 * Chooses which messages go into a prompt.
 *
 * The problem: a group chat has thousands of messages; the on-device model
 * reads a few thousand tokens at most, and every token read costs time on the
 * phone. So we send a small, relevant slice.
 *
 * How (keyword retrieval, the classic "R" in RAG, without embeddings):
 * 1. Terms: the question's words minus filler words, plus member tags.
 * 2. Score each text message: how many terms it contains; ties go to newer.
 * 3. Take the best hits and their neighbours (two before, two after), because
 *    "ok done" only makes sense next to what it answers.
 * 4. Fill a character budget in score order, then sort by time.
 * If nothing matches (a "summarise this week" question), take the newest messages.
 *
 * Alternative considered: sentence embeddings (a second model). Better at
 * synonyms, but another 100+ MB download, slower import, and Hindi support is
 * weak in small embedders. Keywords plus the person's period filter are enough
 * for a first version; recorded as a possible upgrade in ADR 0019.
 */
object ContextPicker {
    /** About 2,000 tokens of Hinglish: leaves room for the instructions and the answer. */
    const val BUDGET = 6_000
    private const val MAX_HITS = 24
    private const val NEIGHBOURS = 2
    private val WORD = Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}_']*")

    /** Question words that carry no topic: English, Hinglish and Hindi. */
    private val FILLER = (
        "a an the and or but if so to of in on at for from by with as is am are was were be been it its this that " +
            "these those i me my we our you your he him his she her they them their " +
            "what which who whom when where why how all any some no not do does did have has had will would " +
            "can could should tell about give list show " +
            "please summarise summarize chat group message messages said say says decide decided anyone someone " +
            "hai hain tha thi kya kyu kyun kaise kab kahan kaun kisne nahi haan ki ka ke ko se me mein main mai " +
            "hum tum aap bhi toh to ye yeh wo woh par pe aur ya ek kar karo kuch sab bata batao bolo " +
            "\u0915\u094D\u092F\u093E \u0939\u0948 \u0915\u093F \u0915\u093E \u0915\u0947 \u0915\u094B " +
            "\u0938\u0947 \u092E\u0947\u0902 \u0928\u0947 \u0925\u093E \u0915\u092C \u0915\u094C\u0928"
        ).split(' ').filter { it.isNotEmpty() }.toSet()

    /** The words of [question] worth searching for (lower case), tags kept as written. */
    fun terms(question: String): List<String> = WORD.findAll(question)
        .map { it.value }
        .map { if (Names.tags(it).isNotEmpty()) it else it.lowercase() }
        .filter { it !in FILLER && (it.length >= 3 || it.any { c -> c.code > 0x7F }) }
        .distinct()
        .toList()

    /**
     * Messages relevant to [question] (already passed through [Names.toTags]).
     * [preferDates]: a timetable request also favours messages with dates and times.
     */
    fun forQuestion(
        messages: List<AnalysisMessage>,
        question: String,
        budget: Int = BUDGET,
        preferDates: Boolean = false
    ): ChatContext {
        val terms = terms(question)
        if (terms.isEmpty() && !preferDates) return recent(messages, budget)
        val scored = ArrayList<Pair<Int, Int>>() // index, score
        messages.forEachIndexed { i, m ->
            if (m.kind != MessageKind.TEXT) return@forEachIndexed
            val text = m.maskedText.lowercase()
            var score = terms.count { t -> if (t.first().isUpperCase()) t in m.maskedText else t in text } * 2
            if (preferDates && Signals.hasDate(m.maskedText)) score += 1
            if (score > 0) scored += i to score
        }
        if (scored.isEmpty()) return recent(messages, budget)
        // Best first; for equal scores the newer message (higher index) first.
        val hits = scored.sortedWith(compareByDescending<Pair<Int, Int>> { it.second }.thenByDescending { it.first })
            .take(MAX_HITS)
        val chosen = sortedSetOf<Int>()
        var used = 0
        for ((index, _) in hits) {
            val from = (index - NEIGHBOURS).coerceAtLeast(0)
            val to = (index + NEIGHBOURS).coerceAtMost(messages.lastIndex)
            val group = (from..to).filter { it !in chosen }
            val cost = group.sumOf { ChatContext.cost(messages[it]) }
            if (used + cost > budget) {
                // The hit alone may still fit without its neighbours.
                val alone = if (index in chosen) 0 else ChatContext.cost(messages[index])
                if (alone > 0 && used + alone <= budget) {
                    chosen += index
                    used += alone
                }
                continue
            }
            chosen += group
            used += cost
        }
        return ChatContext(chosen.map { messages[it] })
    }

    /** The newest messages that fit in [budget], oldest first. For reply drafts and "what's new". */
    fun recent(messages: List<AnalysisMessage>, budget: Int = BUDGET, max: Int = Int.MAX_VALUE): ChatContext {
        val out = ArrayDeque<AnalysisMessage>()
        var used = 0
        for (m in messages.asReversed()) {
            val cost = ChatContext.cost(m)
            if (used + cost > budget || out.size >= max) break
            out.addFirst(m)
            used += cost
        }
        return ChatContext(out.toList())
    }

    /**
     * The whole of [messages] cut into consecutive slices that each fit
     * [budget], for jobs that must read everything (the decisions timeline).
     * Joins, leaves and other system lines are skipped: they cannot hold a decision.
     */
    fun chunks(messages: List<AnalysisMessage>, budget: Int = BUDGET): List<ChatContext> {
        val out = ArrayList<ChatContext>()
        var current = ArrayList<AnalysisMessage>()
        var used = 0
        for (m in messages) {
            if (!m.kind.countsAsContribution) continue
            val cost = ChatContext.cost(m)
            if (current.isNotEmpty() && used + cost > budget) {
                out += ChatContext(current)
                current = ArrayList()
                used = 0
            }
            current += m
            used += cost
        }
        if (current.isNotEmpty()) out += ChatContext(current)
        return out
    }
}
