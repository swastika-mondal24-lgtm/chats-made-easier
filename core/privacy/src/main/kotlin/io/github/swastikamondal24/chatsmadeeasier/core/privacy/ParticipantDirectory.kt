package io.github.swastikamondal24.chatsmadeeasier.core.privacy

/**
 * Who is in the chat, and every way the text may refer to them. This is the
 * participant dictionary of the hybrid design: the most reliable name detector,
 * because the export tells us the senders' names.
 *
 * Identity rules (the review's fault 7):
 * - Different spellings of one name ("Rahul Sharma", "rahul  sharma") are the same key.
 * - Different names are different people, even if similar ("Rahul" and "Rahul Sharma"),
 *   unless the user confirms a merge ([merges]). Nothing is merged automatically.
 * - A name part shared by two people ("Rahul" when there are two Rahuls) is
 *   *ambiguous*: it is still masked, with its own alias, and the message is flagged.
 *
 * Immutable: [withParticipant] returns a new directory. Python analogy: a frozen
 * dataclass with a `replace(...)`-style copy method.
 */
class ParticipantDirectory private constructor(
    private val personKeyByName: Map<String, String>,
    internal val variants: Map<String, NameVariant>,
    // The inputs, kept so that withParticipant can rebuild with one more sender.
    private val senderNames: List<String>,
    private val nicknameMap: Map<String, String?>,
    private val mergeGroups: List<Set<String>>
) {
    internal enum class VariantKind { FULL_NAME, NAME_PART, NICKNAME }

    /** One searchable spelling. [personKeys] has more than one entry when the spelling is ambiguous. */
    internal class NameVariant(
        val text: String,
        val kind: VariantKind,
        val personKeys: Set<String>,
        val isCommonWord: Boolean
    )

    /** Identity key of a sender, or null if this sender is unknown. */
    fun keyForSender(sender: String): String? = personKeyByName[Canonicalizer.name(DetectionText.of(sender).folded)]

    /** A copy that also knows [sender]. Used when a sender appears that was not known up front. */
    fun withParticipant(sender: String): ParticipantDirectory = build(senderNames + sender, nicknameMap, mergeGroups)

    /** Matcher built once per directory: all variants, longest first, so "Rahul Sharma" wins over "Rahul". */
    internal val matcher: Regex? by lazy {
        if (variants.isEmpty()) {
            null
        } else {
            val alternatives = variants.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
            Regex(alternatives, setOf(RegexOption.IGNORE_CASE))
        }
    }

    override fun toString(): String = "ParticipantDirectory(<${personKeyByName.size} names>)"

    companion object {
        val EMPTY: ParticipantDirectory = build(emptyList())

        // Titles and kinship words: never matched on their own.
        private val HONORIFICS = setOf(
            "dr", "dr.", "mr", "mr.", "mrs", "mrs.", "ms", "ms.", "prof", "prof.", "sir", "madam", "ji", "bhai",
            "di", "da", "didi", "dada", "bhaiya", "aunty", "uncle", "md", "sri", "shri", "smt", "kumari", "the"
        )

        // Names that are also everyday English words or months. Still masked, at lower confidence.
        private val COMMON_WORDS = setOf(
            "may", "june", "april", "august", "rose", "lily", "joy", "hope", "faith", "grace", "sunny", "will",
            "bill", "mark", "rich", "summer", "autumn", "dawn", "star", "honey", "angel", "baby", "king", "prince",
            "golden", "happy", "lucky", "pinky", "sweety", "guddu", "munna", "chand", "suraj", "asha", "kiran"
        )

        /**
         * @param senders sender names exactly as the parser reported them.
         * @param nicknames extra names to hide: nickname to the sender it belongs to, or to null for
         *   someone outside the chat.
         * @param merges groups of sender names the user confirmed are one person.
         */
        fun build(
            senders: Collection<String>,
            nicknames: Map<String, String?> = emptyMap(),
            merges: List<Set<String>> = emptyList()
        ): ParticipantDirectory {
            fun canon(raw: String) = Canonicalizer.name(DetectionText.of(raw).folded)

            val keyByName = LinkedHashMap<String, String>()
            for (sender in senders) {
                val c = canon(sender)
                if (c.isNotEmpty()) keyByName.putIfAbsent(c, c)
            }
            // A confirmed merge points every member at the first member's key.
            for (group in merges) {
                val keys = group.map(::canon).filter { it in keyByName }
                val target = keys.firstOrNull() ?: continue
                for (k in keys) keyByName[k] = keyByName.getValue(target)
            }

            // For each spelling: who owns it as a full name or nickname ("strong"), and who as a name part.
            // A strong owner wins: if "Rahul" is someone's whole name, it means that person, even though
            // it is also the first part of "Rahul Sharma".
            val strong = HashMap<String, MutableSet<String>>()
            val parts = HashMap<String, MutableSet<String>>()
            val kinds = HashMap<String, VariantKind>()
            fun add(text: String, kind: VariantKind, key: String) {
                val owners = if (kind == VariantKind.NAME_PART) parts else strong
                owners.getOrPut(text) { LinkedHashSet() }.add(key)
                val previous = kinds[text]
                if (previous == null || previous == VariantKind.NAME_PART) kinds[text] = kind
            }
            for ((name, key) in keyByName) {
                if (looksLikePhone(name)) continue
                add(name, VariantKind.FULL_NAME, key)
                for (part in name.split(' ')) {
                    if (part !in HONORIFICS && part.count { it.isLetter() } >= 2 && part != name) {
                        add(part, VariantKind.NAME_PART, key)
                    }
                }
            }
            for ((nick, owner) in nicknames) {
                val n = canon(nick)
                if (n.isEmpty()) continue
                val key = owner?.let { keyByName[canon(it)] } ?: "nickname:$n"
                add(n, VariantKind.NICKNAME, key)
            }
            val variants = kinds.mapValues { (text, kind) ->
                val keys = strong[text] ?: parts.getValue(text)
                NameVariant(text, kind, keys, text in COMMON_WORDS)
            }
            return ParticipantDirectory(keyByName, variants, senders.toList(), nicknames, merges)
        }

        private fun looksLikePhone(name: String): Boolean =
            name.none { it.isLetter() } && name.count { it.isDigit() } >= 7
    }
}
