package io.github.swastikamondal24.chatsmadeeasier.core.assist

/**
 * The word and emoji list behind Mood's first layer: English, Hinglish and
 * Hindi words, and the emoji people actually use in Indian group chats.
 *
 * Rules, kept simple on purpose (the model handles the subtle cases):
 * - The strongest signal in the message wins; emoji count as clear (2).
 * - "very", "bahut", "so", "!!" make a word one step stronger (max 3).
 * - "not", "nahi", "mat" just before a word, or "nahi" and "mat" just after
 *   it ("tension nahi"), cancel it: "not happy" is not counted as happy; the
 *   model decides what it is.
 */
internal object MoodWords {
    private val WORDS: Map<String, Feeling> = buildMap {
        fun add(feeling: Feeling, words: String) =
            words.split(' ').filter { it.isNotEmpty() }.forEach { put(it, feeling) }
        add(
            Feeling.HAPPY,
            "happy glad great awesome amazing nice good cool wow yay haha hahaha hahahaha lol lmao rofl hehe " +
                "mast badhiya badiya bdhiya zabardast jabardast maza mazaa mza khush sahi shandar shaandaar superb " +
                "fantastic best lovely love loved beautiful \u0916\u0941\u0936 \u092E\u091C\u093E " +
                "\u092E\u095B\u093E \u092C\u0922\u093C\u093F\u092F\u093E \u0936\u093E\u0928\u0926\u093E\u0930"
        )
        add(
            Feeling.GRATEFUL,
            "thanks thank thankyou thanku thx ty tysm shukriya dhanyavad dhanyawad grateful appreciate appreciated " +
                "\u0927\u0928\u094D\u092F\u0935\u093E\u0926 \u0936\u0941\u0915\u094D\u0930\u093F\u092F\u093E"
        )
        add(Feeling.EXCITED, "excited exciting yayy yayyy woohoo hype finally pumped")
        add(Feeling.CONFUSED, "confused confusing confuse huh unclear samjha samjhi samajh")
        add(
            Feeling.WORRIED,
            "worried worry worrying tension tensed nervous scared afraid darr dar pareshan pareshaan anxious stress " +
                "stressed panic chinta \u092A\u0930\u0947\u0936\u093E\u0928 \u091A\u093F\u0902\u0924\u093E " +
                "\u0921\u0930 \u091F\u0947\u0902\u0936\u0928"
        )
        add(
            Feeling.SAD,
            "sad upset cry crying cried dukh dukhi udaas udas sorry unfortunately disappointed heartbroken miss " +
                "missing \u0926\u0941\u0916 \u0926\u0941\u0916\u0940 \u0909\u0926\u093E\u0938"
        )
        add(
            Feeling.ANGRY,
            "angry annoyed irritated irritating gussa frustrated frustrating hate worst bakwas bakwaas bekar bekaar " +
                "pathetic stupid idiot wtf ugh ridiculous nonsense \u0917\u0941\u0938\u094D\u0938\u093E " +
                "\u092C\u0915\u0935\u093E\u0938 \u092C\u0947\u0915\u093E\u0930"
        )
    }

    /** Two-word phrases checked before single words. */
    private val PHRASES: Map<String, Feeling> = mapOf(
        "cant wait" to Feeling.EXCITED,
        "can't wait" to Feeling.EXCITED,
        "lets go" to Feeling.EXCITED,
        "let's go" to Feeling.EXCITED,
        "bura laga" to Feeling.SAD,
        "accha laga" to Feeling.HAPPY,
        "acha laga" to Feeling.HAPPY,
        "kya matlab" to Feeling.CONFUSED,
        "samajh nahi" to Feeling.CONFUSED,
        "samjh nahi" to Feeling.CONFUSED,
        "dar lag" to Feeling.WORRIED,
        "shut up" to Feeling.ANGRY
    )

    private val EMOJI: Map<Int, Feeling> = buildMap {
        fun add(feeling: Feeling, vararg codePoints: Int) = codePoints.forEach { put(it, feeling) }
        add(
            Feeling.HAPPY,
            0x1F600, 0x1F603, 0x1F604, 0x1F601, 0x1F606, 0x1F60A, 0x1F642, 0x1F60D, 0x1F970, 0x1F618,
            0x2764, 0x1F495, 0x1F496, 0x1F44D, 0x1F44C, 0x1F602, 0x1F923, 0x1F639, 0x1F60E, 0x263A
        )
        add(Feeling.GRATEFUL, 0x1F64F)
        add(Feeling.EXCITED, 0x1F389, 0x1F973, 0x1F929, 0x1F525, 0x1F4AA, 0x1F38A)
        add(Feeling.CONFUSED, 0x1F914, 0x1F615, 0x1F635, 0x1F928)
        add(Feeling.WORRIED, 0x1F61F, 0x1F630, 0x1F628, 0x1F62C, 0x1F625, 0x1F633)
        add(Feeling.SAD, 0x1F622, 0x1F62D, 0x1F61E, 0x1F614, 0x1F494, 0x2639, 0x1F641, 0x1F97A)
        add(Feeling.ANGRY, 0x1F621, 0x1F620, 0x1F92C, 0x1F624, 0x1F644, 0x1F612)
    }

    private val NEGATIONS = setOf("not", "no", "never", "nahi", "nahin", "nhi", "mat", "na", "\u0928\u0939\u0940\u0902")

    /**
     * Hindi puts "nahi" after the word ("tension nahi", "gussa mat karo"). "na"
     * is left out here: after a word it usually asks "right?" ("mast hai na").
     */
    private val NEGATIONS_AFTER = setOf("nahi", "nahin", "nhi", "mat", "\u0928\u0939\u0940\u0902")
    private val INTENSIFIERS =
        setOf("very", "so", "too", "really", "bahut", "bohot", "bht", "bahot", "\u092C\u0939\u0941\u0924")
    private val WORD = Regex("[\\p{L}\\p{M}'][\\p{L}\\p{M}\\p{N}']*")

    /** The strongest feeling in [text] and its strength (1-3), or null when nothing shows. */
    fun feel(text: String): Pair<Feeling, Int>? {
        var best: Pair<Feeling, Int>? = null
        fun offer(f: Feeling, s: Int) {
            val current = best
            if (current == null || s > current.second || (s == current.second && f.valence < current.first.valence)) {
                best = f to s.coerceIn(1, 3)
            }
        }
        val lower = text.lowercase()
        val loud = lower.contains("!!")
        // Emoji: clear signals. (Kotlin strings are UTF-16; codePoints() walks real characters.)
        lower.codePoints().forEach { cp -> EMOJI[cp]?.let { offer(it, 2) } }
        for ((phrase, feeling) in PHRASES) if (phrase in lower) offer(feeling, 2)
        val words = WORD.findAll(lower).map { it.value }.toList()
        words.forEachIndexed { i, w ->
            val feeling = WORDS[w] ?: WORDS[w.trimEnd('s')] ?: return@forEachIndexed
            val before = words.subList((i - 2).coerceAtLeast(0), i)
            if (before.any { it in NEGATIONS } || words.getOrNull(i + 1) in NEGATIONS_AFTER) return@forEachIndexed
            var strength = 1
            if (before.any { it in INTENSIFIERS } || loud) strength++
            if (feeling == Feeling.ANGRY && text.any { it.isUpperCase() } && w.length > 3 &&
                text.contains(w.uppercase())
            ) {
                strength++
            }
            offer(feeling, strength)
        }
        return best
    }
}
