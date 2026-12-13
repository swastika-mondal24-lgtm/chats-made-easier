package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Signals
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.LocalDate
import kotlin.math.ln

/**
 * Chooses which messages go into a prompt.
 *
 * The problem: a group chat has thousands of messages; the on-device model
 * reads a few thousand tokens at most, and every token read costs time on the
 * phone. So we send a small, relevant slice. A small model answers only as
 * well as the slice it is given, so this is where most answer quality comes from.
 *
 * How (keyword retrieval, the "R" in RAG, without a second model):
 * 1. Concepts: each question word that carries meaning, plus its spelling,
 *    script and language variants ([Words.same]) and a few bilingual synonyms
 *    (kal = tomorrow, paise = money). A member's tag also matches every
 *    message that member sent.
 * 2. Rare words count more: a concept's weight is its inverse document
 *    frequency, ln((N + 1) / (df + 0.5)), so "exam" outweighs "ok". (Python:
 *    the idf part of scikit-learn's TfidfVectorizer.)
 * 3. Question type: "when" questions favour messages with a date or time,
 *    "how much" questions messages with an amount, "link" questions links,
 *    "file" questions shared files. Links and files are also listed when no
 *    topic word matches them: in the chat a link is only a tag (URL_3), so
 *    "send the drive link" cannot match it by its words.
 * 4. Best messages first, each with two neighbours either side, because "ok
 *    done" only makes sense next to what it answers, then sorted by time.
 * If nothing matches (a "what happened" question), take the newest messages.
 *
 * Alternative considered: sentence embeddings (a second model). Better at
 * synonyms, but another 100+ MB download, slower, and weak on Hinglish.
 */
object ContextPicker {
    /** About 2,000 tokens: leaves room for the instructions and the answer in a 4,096-token window. */
    const val BUDGET = 6_000
    private const val MAX_HITS = 30
    private const val NEIGHBOURS = 2
    private const val INTENT_BOOST = 1.0

    /** A link or file with no topic word, for a "links" or "files" question: after the topic matches. */
    private const val LIST_SCORE = 0.5
    private const val RECENCY_BOOST = 0.05

    /** Question words that carry no topic: English, Hinglish and Hindi. */
    private val FILLER: Set<String> = (
        "a an the and or but if so to of in on at for from by with as is am are was were be been it its this that " +
            "these those i me my we our you your he him his she her they them their " +
            "what which who whom when where why how all any some no not do does did have has had will would " +
            "can could should tell about give list show please summarise summarize summary overview update updates " +
            "chat group message messages said say says decide decided anyone someone everyone there here " +
            "happened happen latest recent new last get got going know " +
            "send sent share shared find need want " +
            "hai hain tha thi the kya kyu kyun kaise kab kahan kaun kisne kisko kitna kitne kitni nahi haan ki ka ke " +
            "ko se me mein main mai hum tum aap bhi toh to ye yeh wo woh par pe aur ya ek kar karo kuch sab bata " +
            "batao bolo hua hui hue tha raha rahi rahe wala wali " +
            "bhejo bhej bhejna bhejdo chahiye dikhao dikha dedo dena " +
            "\u0915\u094D\u092F\u093E \u0939\u0948 \u0915\u093F \u0915\u093E \u0915\u0947 \u0915\u094B " +
            "\u0938\u0947 \u092E\u0947\u0902 \u0928\u0947 \u0925\u093E \u0915\u092C \u0915\u094C\u0928 " +
            "\u0915\u093F\u0938\u0928\u0947 \u0915\u093F\u0924\u0928\u093E \u0939\u0941\u0906"
        ).split(' ').filter { it.isNotEmpty() }.toSet()

    /** Groups of words that mean the same thing across English, Hinglish and Hindi. */
    private val SYNONYMS: List<List<String>> = listOf(
        "tomorrow yesterday kal \u0915\u0932",
        "today tonight aaj \u0906\u091C",
        "money paise paisa rupees rupee rs inr cost price amount kharcha fees fee payment pay paid upi " +
            "\u092A\u0948\u0938\u0947 \u0930\u0941\u092A\u092F\u0947",
        "meet meeting milna milte milenge milo \u092E\u093F\u0932\u0928\u093E \u092E\u093F\u0932\u0924\u0947",
        "exam exams test paper pariksha viva quiz \u092A\u0930\u0940\u0915\u094D\u0937\u093E",
        "food khana lunch dinner breakfast nashta \u0916\u093E\u0928\u093E",
        "party celebration birthday bday",
        "trip travel tour outing picnic ghumna",
        "home house ghar \u0918\u0930",
        "work kaam task tasks \u0915\u093E\u092E",
        "late der \u0926\u0947\u0930",
        "come aana aao aaunga aaoge \u0906\u0928\u093E",
        "ticket tickets booking book booked reserve",
        "call phone",
        "doctor hospital medicine dawai \u0926\u0935\u093E\u0908",
        "class lecture college school",
        "project assignment report submission submit",
        "cancel cancelled canceled postpone postponed radd",
        "done complete completed finished khatam",
        "place location venue jagah",
        "merch merchandise tshirt tshirts hoodie hoodies jersey jerseys swag goodies",
        "sponsor sponsors sponsorship sponsorships",
        "poster posters banner banners flyer flyers",
        "budget expenses expense hisaab"
    ).map { group -> group.split(' ').filter { it.isNotEmpty() } }

    private val SYNONYM_OF: Map<String, List<String>> = buildMap {
        for (group in SYNONYMS) for (word in group) put(word, group)
    }

    private enum class Intent { WHEN, MONEY, LINK, FILE }

    private val INTENT_WORDS: Map<String, Intent> = buildMap {
        "when kab date dates time timing timings baje day din schedule \u0915\u092C \u092C\u091C\u0947"
            .split(' ').forEach { put(it, Intent.WHEN) }
        "much kitna kitne kitni cost price money paise paisa rs amount budget kharcha \u0915\u093F\u0924\u0928\u093E"
            .split(' ').forEach { put(it, Intent.MONEY) }
        "link links url urls website websites site sites".split(' ').forEach { put(it, Intent.LINK) }
        (
            "file files attachment attachments attached document documents doc docs pdf pdfs ppt pptx " +
                "photo photos image images pic pics picture pictures video videos media"
            ).split(' ').forEach { put(it, Intent.FILE) }
    }

    /** One thing the question asks about: a tag, or a word with all its accepted variants. */
    private class Concept(val tag: String?, val keys: List<WordKey>)

    /** The question words worth searching for (tags as written, others lower case). For tests and display. */
    fun terms(question: String): List<String> = concepts(question).map { it.tag ?: it.keys.first().plain }

    private fun concepts(question: String): List<Concept> {
        val out = ArrayList<Concept>()
        val seen = HashSet<String>()
        for (word in Words.of(question)) {
            if (Words.isTag(word)) {
                if (seen.add(word)) out += Concept(word, emptyList())
                continue
            }
            val plain = word.lowercase().replace("'", "")
            if (plain in FILLER || plain in INTENT_ONLY) continue
            if (plain.length < 3 && plain.all { it.code < 0x80 }) continue
            if (!seen.add(plain)) continue
            val variants = (listOf(plain) + SYNONYM_OF[plain].orEmpty()).distinct()
            out += Concept(null, variants.map(Words::key))
        }
        return out
    }

    /**
     * Question-type words that are not topics themselves. "pdf" or "photo"
     * stay topics too: a file's name can contain them ("Notes.pdf").
     */
    private val INTENT_ONLY = setOf(
        "when", "kab", "much", "time", "timing", "date", "baje", "\u0915\u092C",
        "link", "links", "url", "urls", "website", "websites", "site", "sites",
        "file", "files", "attachment", "attachments", "attached", "document", "documents", "media"
    )

    /**
     * A test for "is this message about [topic]?", with the same word matching
     * as questions (spellings, scripts, synonyms), or null when [topic] has no
     * words worth matching. Used by people questions ("who leads on
     * merchandise") and the timetable.
     */
    internal fun topicMatcher(topic: String): ((AnalysisMessage) -> Boolean)? {
        val concepts = concepts(topic)
        if (concepts.isEmpty()) return null
        val index = ConceptIndex(concepts)
        return { m -> index.find(m).any { it } }
    }

    private fun intents(question: String): Set<Intent> =
        Words.of(question).mapNotNull { INTENT_WORDS[it.lowercase()] }.toSet()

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
        val concepts = concepts(question)
        val intents = intents(question) + if (preferDates) setOf(Intent.WHEN) else emptySet()
        if (concepts.isEmpty() && intents.isEmpty()) return recent(messages, budget)

        // Shared files count too: their names ("Physics notes.pdf") are words a question can match.
        val textIndexes = messages.indices.filter {
            messages[it].kind == MessageKind.TEXT || messages[it].kind == MessageKind.MEDIA_OMITTED
        }
        if (textIndexes.isEmpty()) return recent(messages, budget)
        val index = ConceptIndex(concepts)
        val hits = HashMap<Int, BooleanArray>()
        val df = IntArray(concepts.size)
        for (i in textIndexes) {
            val found = index.find(messages[i])
            if (found.any { it }) {
                hits[i] = found
                found.forEachIndexed { c, yes -> if (yes) df[c]++ }
            }
        }
        val n = textIndexes.size
        val weight = DoubleArray(concepts.size) { c -> if (df[c] == 0) 0.0 else ln((n + 1.0) / (df[c] + 0.5)) }

        val listing = Intent.LINK in intents || Intent.FILE in intents
        val scored = ArrayList<Pair<Int, Double>>()
        for (i in textIndexes) {
            val found = hits[i]
            var score = found?.withIndex()?.sumOf { (c, yes) -> if (yes) weight[c] else 0.0 } ?: 0.0
            val boost = intentBoost(messages[i], intents)
            score += when {
                // A "when" question about the exam wants exam messages with a date first;
                // with no topic words at all, the question type alone decides.
                score > 0.0 || concepts.isEmpty() -> boost

                // "Send the drive link": the link is a tag, so list every link after the topic matches.
                listing && listed(messages[i], intents) -> LIST_SCORE

                else -> 0.0
            }
            if (score <= 0.0) continue
            scored += i to score + RECENCY_BOOST * i / messages.size
        }
        if (scored.isEmpty()) return recent(messages, budget)

        val best = scored.sortedByDescending { it.second }.take(MAX_HITS)
        val chosen = sortedSetOf<Int>()
        val days = HashSet<LocalDate>()
        var used = 0

        // The messages' lines plus one date line for each day not shown yet.
        fun costOf(group: List<Int>): Int = group.sumOf { ChatContext.cost(messages[it]) } +
            (group.mapTo(HashSet()) { messages[it].dateTime.toLocalDate() } - days).size * ChatContext.DAY_COST

        fun take(group: List<Int>, cost: Int) {
            chosen += group
            group.forEach { days += messages[it].dateTime.toLocalDate() }
            used += cost
        }
        for ((i, _) in best) {
            val group = ((i - NEIGHBOURS).coerceAtLeast(0)..(i + NEIGHBOURS).coerceAtMost(messages.lastIndex))
                .filter { it !in chosen }
            val cost = costOf(group)
            if (used + cost <= budget) {
                take(group, cost)
            } else if (i !in chosen) {
                // The hit alone may still fit without its neighbours.
                val alone = costOf(listOf(i))
                if (used + alone <= budget) take(listOf(i), alone)
            }
        }
        return ChatContext(chosen.map { messages[it] })
    }

    private fun intentBoost(m: AnalysisMessage, intents: Set<Intent>): Double {
        val text = m.maskedText
        var boost = 0.0
        if (Intent.WHEN in intents && Signals.hasDate(text)) boost += INTENT_BOOST
        if (Intent.MONEY in intents && Signals.hasMoney(text)) boost += INTENT_BOOST
        if (Intent.LINK in intents && Signals.hasLink(text)) boost += INTENT_BOOST
        if (Intent.FILE in intents && ChatContext.isFile(m)) boost += INTENT_BOOST
        return boost
    }

    /** Has the link or file that a "links" or "files" question asks for. */
    private fun listed(m: AnalysisMessage, intents: Set<Intent>): Boolean =
        (Intent.LINK in intents && Signals.hasLink(m.maskedText)) || (Intent.FILE in intents && ChatContext.isFile(m))

    /** The newest messages that fit in [budget], oldest first. For reply drafts and "what's new". */
    fun recent(messages: List<AnalysisMessage>, budget: Int = BUDGET, max: Int = Int.MAX_VALUE): ChatContext {
        val out = ArrayDeque<AnalysisMessage>()
        var used = 0
        var day: LocalDate? = null
        for (m in messages.asReversed()) {
            val date = m.dateTime.toLocalDate()
            val cost = ChatContext.cost(m) + if (date != day) ChatContext.DAY_COST else 0
            if (used + cost > budget || out.size >= max) break
            out.addFirst(m)
            used += cost
            day = date
        }
        return ChatContext(out.toList())
    }

    /**
     * The whole of [messages] cut into consecutive slices that each fit
     * [budget], for jobs that must read everything (the decisions timeline).
     * Joins, leaves and other system lines are skipped: they cannot hold a decision.
     */
    fun chunks(messages: List<AnalysisMessage>, budget: Int = BUDGET, withTimes: Boolean = true): List<ChatContext> {
        val out = ArrayList<ChatContext>()
        var current = ArrayList<AnalysisMessage>()
        var used = 0
        var day: LocalDate? = null
        val header = if (withTimes) ChatContext.DAY_COST else 0
        for (m in messages) {
            if (!m.kind.countsAsContribution) continue
            val date = m.dateTime.toLocalDate()
            val line = ChatContext.cost(m, withTimes)
            var cost = line + if (current.isEmpty() || date != day) header else 0
            if (current.isNotEmpty() && used + cost > budget) {
                out += ChatContext(current, withTimes)
                current = ArrayList()
                used = 0
                cost = line + header // a new slice starts with its date line
            }
            current += m
            used += cost
            day = date
        }
        if (current.isNotEmpty()) out += ChatContext(current, withTimes)
        return out
    }

    /**
     * Finds which concepts a message contains. Word keys are bucketed by the
     * first two letters of their skeleton, so each chat word is compared with
     * a handful of candidates instead of every variant (a hash index, like a
     * Python dict of lists).
     */
    private class ConceptIndex(private val concepts: List<Concept>) {
        private val byStart = HashMap<String, MutableList<Pair<Int, WordKey>>>()
        private val tags = HashMap<String, Int>()

        init {
            concepts.forEachIndexed { c, concept ->
                if (concept.tag != null) tags[concept.tag] = c
                for (key in concept.keys) byStart.getOrPut(key.skeleton.take(2)) { ArrayList() } += c to key
            }
        }

        fun find(m: AnalysisMessage): BooleanArray {
            val found = BooleanArray(concepts.size)
            m.senderAlias?.value?.let { sender -> tags[sender]?.let { found[it] = true } }
            for (word in Words.of(m.maskedText)) {
                tags[word]?.let { found[it] = true }
                if (byStart.isEmpty() || Words.isTag(word)) continue
                val key = Words.key(word)
                val candidates = byStart[key.skeleton.take(2)] ?: continue
                for ((c, q) in candidates) if (!found[c] && Words.same(q, key)) found[c] = true
            }
            return found
        }
    }
}
