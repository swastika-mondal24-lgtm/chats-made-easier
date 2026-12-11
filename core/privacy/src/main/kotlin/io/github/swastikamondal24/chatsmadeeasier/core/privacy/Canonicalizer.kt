package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import java.text.Normalizer
import java.util.Locale

/**
 * Turns different spellings of the same identifier into one key, so they get one
 * alias: a number written with +91, with a leading 0, with dashes, or in Bengali
 * digits all become the same `PHONE_n`.
 *
 * Input is always folded text (digits already 0-9).
 */
internal object Canonicalizer {
    fun key(type: PiiType, folded: String): String = when (type) {
        PiiType.PHONE -> phone(folded)

        PiiType.EMAIL, PiiType.UPI, PiiType.URL, PiiType.HANDLE -> folded.trim().lowercase(Locale.ROOT)

        PiiType.CARD, PiiType.AADHAAR, PiiType.BANK_ACCOUNT, PiiType.OTP, PiiType.LONG_NUMBER, PiiType.GPS ->
            folded.filter { it.isLetterOrDigit() || it == '.' || it == '-' }.uppercase(Locale.ROOT)

        PiiType.PAN, PiiType.IFSC, PiiType.PASSPORT, PiiType.VOTER_ID, PiiType.DRIVING_LICENCE, PiiType.VEHICLE,
        PiiType.TRANSACTION_REF, PiiType.ID_NUMBER
        -> folded.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)

        PiiType.PERSON -> name(folded)

        PiiType.API_KEY, PiiType.SECRET, PiiType.DATE_OF_BIRTH, PiiType.CARD_EXPIRY, PiiType.ADDRESS,
        PiiType.PERSONAL_AMOUNT
        -> folded.filterNot { it.isWhitespace() }.lowercase(Locale.ROOT)
    }

    /**
     * Indian numbers become "91" + 10 digits whether written with +91, 0091, (+91), 0 or nothing.
     * Other numbers keep their digits, without a leading 00.
     */
    fun phone(folded: String): String {
        val d = folded.filter { it in '0'..'9' }.removePrefix("00")
        return when {
            d.length == 10 && d[0] in '6'..'9' -> "91$d"
            d.length == 11 && d[0] == '0' && d[1] in '6'..'9' -> "91" + d.substring(1)
            else -> d
        }
    }

    /**
     * A person's name as a key: compatibility-normalised (NFKC), lower case, single spaces,
     * without WhatsApp's "~" prefix for people not in the exporter's contacts.
     */
    fun name(folded: String): String = Normalizer.normalize(folded, Normalizer.Form.NFKC)
        .trim().trimStart('~').trim()
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")
}
