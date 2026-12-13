package io.github.swastikamondal24.chatsmadeeasier.core.assist

/**
 * Which language to answer in. Indian group chats mix three ways of writing:
 * Hindi in Devanagari, Hindi in English letters (Hinglish) and English. The
 * model answers best when told which one to use, so we detect it from the
 * person's own words (a question) or from recent messages (a reply draft).
 *
 * Detection is a cheap count, not a classifier: Devanagari letters mean Hindi;
 * otherwise enough common Roman-Hindi words mean Hinglish; otherwise English.
 * A wrong guess costs little (the person can rephrase), and it runs in microseconds.
 */
enum class Language(val instruction: String) {
    ENGLISH("Write in English."),
    HINDI(
        "Write in Hindi, in Devanagari script (for example: \"" +
            "\u0930\u093f\u092a\u094b\u0930\u094d\u091f \u0936\u0941\u0915\u094d\u0930\u0935\u093e\u0930 " +
            "\u0915\u094b \u091c\u092e\u093e \u0915\u0930\u0928\u0940 \u0939\u0948\u0964\")."
    ),
    HINGLISH(
        "Write in Hinglish: Hindi in English letters, the way the chat writes it " +
            "(for example: \"Report Friday 5 baje tak submit karni hai.\")."
    );

    companion object {
        /** Unicode block for Devanagari (Hindi, Marathi, Nepali). */
        private val DEVANAGARI = '\u0900'..'\u097F'
        private val WORD = Regex("[a-z]+")

        /**
         * Common Roman-Hindi words that are not also English words. "to", "me"
         * and "the" are left out on purpose: they would make English look Hinglish.
         */
        private val HINGLISH_WORDS = (
            "hai hain tha thi kya kyu kyun kaise kab kahan nahi nahin haan kal aaj abhi bhi toh " +
                "karna karo karega karegi kar raha rahi dena dedo lena chahiye wala wali kaun kitna " +
                "mera meri tera teri apna humne tumne aapka kisne bata batao bolo sab log ho gaya " +
                "accha acha achha theek thik matlab yaar bhai jaldi pehle baad mein mai main hum tum aap"
            ).split(' ').toSet()

        fun of(text: String): Language {
            var devanagari = 0
            var letters = 0
            for (c in text) {
                if (c in DEVANAGARI) devanagari++
                if (c.isLetter()) letters++
            }
            if (letters > 0 && devanagari * 4 >= letters) return HINDI
            val words = WORD.findAll(text.lowercase()).map { it.value }.toList()
            if (words.isEmpty()) return ENGLISH
            val hindi = words.count { it in HINGLISH_WORDS }
            // Two Hindi words, or one in a very short question ("kab hai?").
            return if (hindi >= 2 || (hindi == 1 && words.size <= 3)) HINGLISH else ENGLISH
        }
    }
}
