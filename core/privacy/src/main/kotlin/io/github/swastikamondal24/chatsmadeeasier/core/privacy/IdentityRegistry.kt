package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias

/**
 * One conversation's aliases. The same (type, key) always gets the same alias,
 * numbered per prefix in order of first appearance: PERSON_1, PERSON_2, PHONE_1...
 *
 * Lifecycle (the review's fault 9):
 * - One registry per conversation; never shared between chats, so the same
 *   person gets unrelated aliases in different chats. That removes one easy link
 *   between chats; it does **not** make chats unlinkable (context can still match).
 * - Lives in memory during an import. In "save" mode, step 8 stores its [TagMap]
 *   in the encrypted database (SQLCipher, key wrapped by Android Keystore) so a
 *   re-import of the same chat continues with the same aliases ([restore]).
 * - Never logged: [toString] and [TagMap.toString] show counts only.
 * - Kotlin strings cannot be wiped from memory on demand; we drop references and
 *   do not promise erasure.
 *
 * Not thread-safe: one registry per import, used from one coroutine.
 */
class IdentityRegistry(
    /**
     * Re-import of a saved chat (step 8b): looks up the alias this identity had
     * before, without the registry ever seeing stored real values. The store
     * keeps only keyed digests; the caller turns (type, key) into a digest and
     * looks it up. Null for a new chat.
     */
    private val previousAlias: ((PiiType, String) -> Alias?)? = null,
    /** Every alias the saved chat already uses, so new identities get new numbers. */
    reserved: Collection<Alias> = emptyList()
) {
    private val aliasByKey = HashMap<String, Alias>()
    private val lastNumber = HashMap<String, Int>()
    private val entries = LinkedHashMap<Alias, TagEntry>()

    init {
        for (alias in reserved) lastNumber[alias.category] = maxOf(lastNumber[alias.category] ?: 0, alias.number)
    }

    /** The alias for this identity, creating one if needed. [display] is how it first appeared, for showing on screen. */
    fun aliasFor(type: PiiType, key: String, display: String): Alias {
        val mapKey = "${type.name}\u0000$key"
        aliasByKey[mapKey]?.let { return it }
        previousAlias?.invoke(type, key)
            ?.takeIf { it.category == type.prefix && it !in entries }
            ?.let { alias ->
                aliasByKey[mapKey] = alias
                entries[alias] = TagEntry(type, key, display)
                lastNumber[type.prefix] = maxOf(lastNumber[type.prefix] ?: 0, alias.number)
                return alias
            }
        val number = (lastNumber[type.prefix] ?: 0) + 1
        check(number <= MAX_NUMBER) { "too many ${type.prefix} aliases in one chat" }
        lastNumber[type.prefix] = number
        val alias = Alias.of(type.prefix, number)
        aliasByKey[mapKey] = alias
        entries[alias] = TagEntry(type, key, display)
        return alias
    }

    /** True if [token] (for example "PERSON_3") is an alias this registry handed out. */
    fun isIssued(token: String): Boolean = entries.keys.any { it.value == token }

    val size: Int get() = entries.size

    /** A copy of the current mapping, for on-screen restoration or encrypted storage. */
    fun snapshot(): TagMap = TagMap(LinkedHashMap(entries))

    override fun toString(): String = "IdentityRegistry(<$size aliases>)"

    companion object {
        private const val MAX_NUMBER = 999_999

        /** Continues a conversation's numbering from a stored [TagMap] (re-import of the same chat). */
        fun restore(tagMap: TagMap): IdentityRegistry = IdentityRegistry().apply {
            for ((alias, entry) in tagMap.entries) {
                aliasByKey["${entry.type.name}\u0000${entry.key}"] = alias
                lastNumber[alias.category] = maxOf(lastNumber[alias.category] ?: 0, alias.number)
                entries[alias] = entry
            }
        }
    }
}

/** What an alias stands for. Sensitive: [toString] hides the values. */
class TagEntry(val type: PiiType, val key: String, val display: String) {
    override fun toString(): String = "TagEntry(type=$type, <redacted>)"
}

/**
 * Alias to real value: the single most sensitive object in the app, because it
 * reverses the pseudonymisation. Never logged, exported or sent to any model.
 */
class TagMap(val entries: Map<Alias, TagEntry>) {
    /** Replaces aliases in model output with real values, for display on this phone only. */
    fun restore(text: String): String = ALIAS_TOKEN.replace(text) { m ->
        entries[Alias(m.value)]?.display ?: m.value
    }

    override fun toString(): String = "TagMap(<${entries.size} entries>)"

    private companion object {
        val ALIAS_TOKEN = Regex("\\b[A-Z]+_[1-9][0-9]{0,5}\\b")
    }
}
