package io.github.swastikamondal24.chatsmadeeasier.core.assist

/**
 * Phrases that show what a message does, in English and Hinglish: a promise
 * ("main kar dungi", "I'll send it"), something finished ("bhej diya",
 * "done"), a reminder, a plan, a job given to someone, a to-do, rudeness.
 *
 * Used by [People] (who is responsible, who leads) and [WorkShare] (tasks in
 * the chat, who already said they would do one). Patterns run on lower-case
 * text; tags like PERSON_2 are matched separately, on the original text.
 *
 * These are cues, not understanding: "done" can mean "agreed", and sarcasm is
 * missed. That is why every result built on them shows the messages behind it.
 * (Python: a set of compiled `re` patterns.)
 */
internal object Cues {
    private fun words(vararg alternatives: String) = Regex(
        "(?<![\\p{L}\\p{N}])(?:" + alternatives.joinToString("|") + ")(?![\\p{L}\\p{N}])"
    )

    /** "I will do it": English, and Hinglish future first person (kar dunga, bhej dungi, la dunga). */
    val PROMISE = words(
        "i'?ll", "i will", "i can do", "i can take", "i'?m on it", "on it", "let me", "leave it to me",
        "count me in", "i got (?:this|it)", "i'?ll handle", "i'?ll take care",
        "(?:main|mai|mein|me) (?:kar|dekh|bana|bhej|la|le|sambhal|book|likh|ready kar)\\w*",
        "\\w*(?:dunga|dungi|lunga|lungi|karunga|karungi|banaunga|banaungi|bhejunga|bhejungi|launga|laungi)",
        "mera (?:kaam|zimma)", "mere (?:pe|par|upar) chhod"
    )

    /** First-person futures that are about coming or being, not about doing a job. */
    private val NOT_A_JOB = Regex("\\b(?:aa|a|ja|rah|so|ho|mil|baith|chal)(?:unga|ungi|oonga|oongi)\\b")

    /** "It is done": English past and Hinglish "kar diya", "bhej diya", "ho gaya". */
    val DONE = words(
        "done", "completed?", "finished", "submitted", "sent", "uploaded", "booked", "paid", "ordered",
        "delivered", "fixed", "here is", "here'?s", "heres",
        "ho ?gaya", "ho ?gya", "hogya", "kar ?diya", "kr ?diya", "kar ?di", "kr ?di", "bhej ?diya", "bhej ?diye",
        "bhej ?di", "de ?diya", "de ?di", "bana ?diya", "bana ?di", "kar ?liya", "kar ?li", "le ?liya", "le ?aaya",
        "le ?aayi", "book ?kar ?diya", "pay ?kar ?diya"
    )

    /** Could not, forgot, sorry. */
    val MISSED = words(
        "sorry", "forgot", "forget", "bhool ?gaya", "bhool ?gayi", "bhul ?gaya", "bhul ?gayi", "nahi ho paya",
        "nahi ho payega", "nahi kar paya", "nahi kar payi", "nahi kar paunga", "nahi kar paungi", "couldn'?t",
        "could not", "can'?t make it", "won'?t be able", "not able to", "late ho"
    )

    /** Chasing work: reminders, deadlines, "any update?". */
    val FOLLOW_UP = words(
        "remind", "reminder", "deadline", "any update", "update\\?", "status", "did you", "have you", "has anyone",
        "did anyone", "kab tak", "jaldi", "asap", "don'?t forget", "bhool(?:na)? mat", "yaad se", "kya hua",
        "kitna hua", "kahan tak", "still waiting", "waiting for", "kisne kiya", "ho gaya\\?", "done\\?"
    )

    /** Putting a plan to the group. */
    val PROPOSE = words(
        "let'?s", "lets", "we should", "we need to", "we have to", "should we", "how about", "what if we",
        "i suggest", "i propose", "plan is", "the plan", "agenda", "poll", "vote", "chalo", "karte h(?:ai|ain|e)",
        "milte h(?:ai|ain|e)", "final(?:ise|ize|ised|ized)?", "fix kar(?:te|o|ein)"
    )

    /** "you do it", said to someone. Tags are checked by [assigns]. */
    private val ASSIGN_YOU = words(
        "(?:you|tum|tu|aap) (?:do|handle|take care of|karo|kar lo|kar do|dekh lo|bana do|bana lo|bhej do|le aao|" +
            "sambhalo|book karo|book kar lo)"
    )
    private val ASSIGN_TAG = Regex(
        "PERSON_[1-9][0-9]*\\s*[,:]?\\s*(?:will|can|should|please|pls|plz|tum|tu|aap|karega|karegi|karo|kar do|" +
            "kar lo|dekh|sambhal|handle|take|bana|bhej|la|book)\\b",
        RegexOption.IGNORE_CASE
    )

    /** Offering help. */
    val OFFER = words(
        "i can help", "need help\\??", "can help", "happy to help", "ask me", "main help", "help kar (?:dunga|dungi)",
        "madad kar(?:unga|ungi| dunga| dungi)?", "mujhse pooch"
    )

    /** Insults and swearing, English and Hinglish. Deliberately short: a long list flags banter. */
    val RUDE = words(
        "stupid", "idiot", "idiots", "dumb", "moron", "loser", "losers", "useless", "pathetic", "nonsense",
        "rubbish", "shut ?up", "stfu", "wtf", "crap", "jerk", "get lost", "go to hell",
        "pagal", "bewa?ko+f", "bevko+f", "bevako+f", "ullu", "gadha", "gadhe", "gadhi", "chup kar",
        "chup reh", "chup ho ja", "bakwa+s", "nalayak", "nikamm[ai]", "kamin[ae]", "kamini", "saal[ae]", "harami",
        "chutiy[ae]", "bsdk"
    )

    /** Brushing someone off. */
    val DISMISS = words(
        "whatever", "so what", "who cares", "nobody asked", "mind your own", "your problem", "not my problem",
        "tujhe kya", "tera kya", "tumhe kya", "jo karna hai karo", "mujhe kya", "i don'?t care", "dont care"
    )

    val THANKS = words(
        "thanks", "thank you", "thank u", "thanku", "thx", "tysm", "shukriya", "dhanyavaa?d", "dhanyawaa?d"
    )

    /** Laughing at what someone said. Emoji: face with tears of joy, rolling on the floor, grinning squint. */
    val LAUGH = Regex(
        "(?<![\\p{L}])(?:(?:ha){2,}h?|(?:he){2,}|lo+l|lmao|rofl)(?![\\p{L}])|\\uD83D\\uDE02|\\uD83E\\uDD23|\\uD83D\\uDE06"
    )

    /** Something that still has to be done. */
    val TODO = words(
        "need to", "needs to", "have to", "has to", "must", "someone", "somebody", "anyone", "who will", "who'?ll",
        "kaun karega", "kaun karegi", "kon karega", "kon karegi", "karna hai", "karna h", "karni hai", "banana hai",
        "banani hai", "bhejna hai", "lana hai", "lena hai", "book karna", "todo", "to-do", "pending", "baa?ki hai",
        "remaining", "left to"
    )

    private val QUESTION_START = words(
        "kya", "kab", "kaun", "kon", "kahan", "kaise", "kitna", "kitne", "what", "when", "who", "how", "where", "which"
    )

    fun promises(lower: String): Boolean = PROMISE.containsMatchIn(lower) &&
        PROMISE.findAll(lower).any { !NOT_A_JOB.matches(it.value) }

    /** Finished, said as news, not asked ("done?"). */
    fun finished(lower: String): Boolean = DONE.containsMatchIn(lower) && !lower.trimEnd().endsWith("?")

    fun assigns(original: String, lower: String): Boolean =
        ASSIGN_TAG.containsMatchIn(original) || ASSIGN_YOU.containsMatchIn(lower)

    fun isQuestion(lower: String): Boolean = lower.contains('?') ||
        QUESTION_START.find(lower)?.range?.first == 0

    /** Mostly capital letters, at length: shouting. Tags (PERSON_2) do not count. */
    fun shouts(original: String): Boolean {
        val letters = TAG_LIKE.replace(original, "").filter { it.isLetter() && it.code < 0x80 }
        return letters.length >= MIN_SHOUT_LETTERS && letters.count { it.isUpperCase() } >= letters.length * SHOUT_SHARE
    }

    private val TAG_LIKE = Regex("\\b[A-Z]+_[1-9][0-9]{0,5}\\b")
    private const val MIN_SHOUT_LETTERS = 8
    private const val SHOUT_SHARE = 0.8
}
