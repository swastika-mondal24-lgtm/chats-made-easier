package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.PiiType
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.TagMap
import java.util.Collections

/*
 * Step 9: what the PERSON sees, kept apart from what analysis gets.
 *
 * The person imported a chat they can already read in WhatsApp, so the app
 * shows it to them (original text, real names) on this phone. Masking protects
 * the chat from the model, not from its owner. Two separate pathways:
 *
 *   LocalDisplay  \u2500\u2500 original text, alias -> value, for the screen only
 *   VerifiedConversation \u2500\u2500 masked, verified messages, the only input analysis accepts
 *
 * Nothing in this file can produce or change a VerifiedConversation, and
 * revealing or hiding a value never changes the masked text or its verification.
 * Everything here lives in memory for one session; nothing is saved.
 */

/** What a masked value is, in words the screen can use. */
enum class ValueKind {
    NAME,
    PHONE,
    EMAIL,
    LINK,
    PAYMENT_ID,
    ADDRESS,
    LOCATION,
    DATE,
    CARD,
    BANK,
    GOVERNMENT_ID,
    CREDENTIAL,
    HANDLE,
    VEHICLE,
    AMOUNT,
    NUMBER
}

/**
 * How carefully the screen shows a value.
 * - [ORDINARY], [CONTACT]: shown in the original view; aliases reveal on tap; "Reveal all" covers them.
 * - [SECRET]: passwords, OTPs, card, bank and ID numbers. Hidden everywhere until the person
 *   taps that one value; never part of "Reveal all".
 */
enum class DisplayRisk { ORDINARY, CONTACT, SECRET }

/** One alias and the value behind it. For the screen only. */
class RevealedValue internal constructor(
    val alias: Alias,
    val value: String,
    val kind: ValueKind,
    val risk: DisplayRisk
) {
    override fun toString(): String = "RevealedValue($alias, $kind, <redacted>)"
}

/** One row of the masking dictionary. */
class DictionaryEntry internal constructor(
    val alias: Alias,
    val value: String,
    val kind: ValueKind,
    val risk: DisplayRisk,
    /** How often the alias appears in the current masked messages. */
    val occurrences: Int,
    /** Sequences of the first messages it appears in (at most [MAX_REFERENCES]), for "show messages". */
    val messages: List<Long>
) {
    override fun toString(): String = "DictionaryEntry($alias, $kind, occurrences=$occurrences)"

    companion object {
        const val MAX_REFERENCES = 50
    }
}

/**
 * A message's original text for the screen.
 *
 * @property secretRanges where the engine found passwords, card numbers and similar in [text]:
 *   draw them hidden until tapped.
 * @property containsUnmaskedSecret the residual scanner found something secret-looking that
 *   the engine had not masked, so its position in the original is unknown: cover the whole
 *   message until the person asks to see it.
 */
class OriginalText internal constructor(
    val text: String,
    val secretRanges: List<IntRange>,
    val containsUnmaskedSecret: Boolean
) {
    override fun toString(): String = "OriginalText(<${text.length} chars>)"
}

/**
 * The display-only view of one import session.
 *
 * Originals are kept only if [ImportOptions.keepOriginals] was set and the chat
 * fitted [ImportLimits.maxOriginalChars]; otherwise [originalsAvailable] is false
 * and the screen must say so instead of showing a reconstruction.
 */
class LocalDisplay internal constructor(
    private val originals: Map<Long, String>?,
    private val secretRanges: Map<Long, List<IntRange>>,
    tagMap: TagMap
) {
    @Volatile
    private var tagMap: TagMap = tagMap
    private val covered: MutableSet<Long> = Collections.synchronizedSet(HashSet())

    val originalsAvailable: Boolean get() = originals != null

    fun original(sequence: Long): OriginalText? {
        val text = originals?.get(sequence) ?: return null
        return OriginalText(text, secretRanges[sequence].orEmpty(), sequence in covered)
    }

    /** The value behind [alias] in this session, or null if it is not one of this chat's aliases. */
    fun reveal(alias: Alias): RevealedValue? {
        val entry = tagMap.entries[alias] ?: return null
        return RevealedValue(alias, entry.display, kindOf(entry.type), riskOf(entry.type))
    }

    /**
     * Names (PERSON) and links (URL) behind the [senders] and the aliases in
     * [maskedTexts], in order of first appearance (step 13c, ADR 0021). This
     * is what answers, search results and saved chats may show in place of
     * tags. Phone numbers, emails, ID numbers and secrets are never included:
     * those stay tags unless the person taps one in the chat view.
     */
    fun namesAndLinks(maskedTexts: Iterable<String>, senders: Iterable<Alias> = emptyList()): Map<Alias, String> {
        val map = tagMap
        val out = LinkedHashMap<Alias, String>()

        fun add(alias: Alias) {
            if (alias in out) return
            val entry = map.entries[alias] ?: return
            if (entry.type == PiiType.PERSON || entry.type == PiiType.URL) out[alias] = entry.display
        }
        senders.forEach(::add)
        for (text in maskedTexts) for (m in ALIAS_TOKEN.findAll(text)) add(Alias(m.value))
        return out
    }

    /**
     * Every alias with its value and how often it appears in [maskedTexts]
     * (sequence to text, in chat order). Sorted by kind, then by frequency.
     */
    fun dictionary(maskedTexts: List<Pair<Long, String>>): List<DictionaryEntry> {
        val counts = HashMap<String, Int>()
        val refs = HashMap<String, MutableList<Long>>()
        for ((sequence, text) in maskedTexts) {
            for (m in ALIAS_TOKEN.findAll(text)) {
                counts[m.value] = (counts[m.value] ?: 0) + 1
                val list = refs.getOrPut(m.value) { ArrayList() }
                if (list.size < DictionaryEntry.MAX_REFERENCES && list.lastOrNull() != sequence) list += sequence
            }
        }
        return tagMap.entries.map { (alias, e) ->
            DictionaryEntry(
                alias,
                e.display,
                kindOf(e.type),
                riskOf(e.type),
                counts[alias.value] ?: 0,
                refs[alias.value].orEmpty().toList()
            )
        }.sortedWith(compareBy<DictionaryEntry>({ it.kind }, { -it.occurrences }, { it.alias.number }))
    }

    internal fun update(map: TagMap) {
        tagMap = map
    }

    internal fun cover(sequence: Long) {
        covered += sequence
    }

    override fun toString(): String = "LocalDisplay(originals=$originalsAvailable)"

    companion object {
        /** Shown when the import kept no originals (or none could be kept). */
        internal val EMPTY = LocalDisplay(null, emptyMap(), TagMap(emptyMap()))

        private val ALIAS_TOKEN = Regex("\\b[A-Z]+_[1-9][0-9]{0,5}\\b")

        internal fun kindOf(type: PiiType): ValueKind = when (type) {
            PiiType.PERSON -> ValueKind.NAME

            PiiType.PHONE -> ValueKind.PHONE

            PiiType.EMAIL -> ValueKind.EMAIL

            PiiType.URL -> ValueKind.LINK

            PiiType.UPI -> ValueKind.PAYMENT_ID

            PiiType.ADDRESS -> ValueKind.ADDRESS

            PiiType.GPS -> ValueKind.LOCATION

            PiiType.DATE_OF_BIRTH -> ValueKind.DATE

            PiiType.CARD, PiiType.CARD_EXPIRY -> ValueKind.CARD

            PiiType.BANK_ACCOUNT, PiiType.IFSC, PiiType.TRANSACTION_REF -> ValueKind.BANK

            PiiType.AADHAAR, PiiType.PAN, PiiType.PASSPORT, PiiType.VOTER_ID, PiiType.DRIVING_LICENCE,
            PiiType.ID_NUMBER -> ValueKind.GOVERNMENT_ID

            PiiType.API_KEY, PiiType.SECRET, PiiType.OTP -> ValueKind.CREDENTIAL

            PiiType.HANDLE -> ValueKind.HANDLE

            PiiType.VEHICLE -> ValueKind.VEHICLE

            PiiType.PERSONAL_AMOUNT -> ValueKind.AMOUNT

            PiiType.LONG_NUMBER -> ValueKind.NUMBER
        }

        internal fun riskOf(type: PiiType): DisplayRisk = when (type) {
            PiiType.API_KEY, PiiType.SECRET, PiiType.OTP, PiiType.CARD, PiiType.CARD_EXPIRY, PiiType.BANK_ACCOUNT,
            PiiType.TRANSACTION_REF, PiiType.AADHAAR, PiiType.PAN, PiiType.PASSPORT, PiiType.VOTER_ID,
            PiiType.DRIVING_LICENCE, PiiType.ID_NUMBER -> DisplayRisk.SECRET

            PiiType.PHONE, PiiType.EMAIL, PiiType.URL, PiiType.UPI, PiiType.ADDRESS, PiiType.GPS,
            PiiType.DATE_OF_BIRTH -> DisplayRisk.CONTACT

            PiiType.PERSON, PiiType.HANDLE, PiiType.VEHICLE, PiiType.PERSONAL_AMOUNT, PiiType.LONG_NUMBER,
            PiiType.IFSC -> DisplayRisk.ORDINARY
        }
    }
}
