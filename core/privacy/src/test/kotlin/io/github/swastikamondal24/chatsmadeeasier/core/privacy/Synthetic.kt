package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import kotlin.random.Random

/**
 * Builds synthetic identifiers at run time. Values are assembled from parts so
 * that this source file never contains a complete phone, card, Aadhaar or PAN
 * number (the privacy guard would rightly reject that).
 */
object Synthetic {
    /** A 10-digit Indian mobile number, digits only. */
    fun mobile(random: Random): String = "9" + digits(random, 9)

    /** A 12-digit number that passes Verhoeff and starts with 2-9, like an Aadhaar number. */
    fun aadhaar(random: Random): String {
        val body = (2 + random.nextInt(8)).toString() + digits(random, 10)
        return body + Checksums.verhoeffCheckDigit(body)
    }

    /** Same shape as [aadhaar] but with a wrong check digit. */
    fun aadhaarBadChecksum(random: Random): String {
        val good = aadhaar(random)
        val last = (good.last() - '0' + 1) % 10
        return good.dropLast(1) + last
    }

    /** A 16-digit number that passes Luhn. */
    fun card(random: Random): String {
        val body = "4" + digits(random, 14)
        for (d in 0..9) {
            if (Checksums.luhn(body + d)) return body + d
        }
        error("unreachable")
    }

    fun pan(random: Random): String =
        letters(random, 3) + "P" + letters(random, 1) + digits(random, 4) + letters(random, 1)

    fun digits(random: Random, n: Int): String = buildString { repeat(n) { append(random.nextInt(10)) } }

    fun letters(random: Random, n: Int): String = buildString { repeat(n) { append('A' + random.nextInt(26)) } }

    /** Groups digits like people type them, for example five, a space, then five. */
    fun grouped(value: String, vararg sizes: Int, separator: String = " "): String {
        val parts = ArrayList<String>()
        var i = 0
        for (s in sizes) {
            parts += value.substring(i, i + s)
            i += s
        }
        if (i < value.length) parts += value.substring(i)
        return parts.joinToString(separator)
    }

    /** Writes ASCII digits in another script, for example Bengali (zero = U+09E6). */
    fun inScript(value: String, zero: Char): String = value.map {
        if (it in
            '0'..'9'
        ) {
            zero + (it - '0')
        } else {
            it
        }
    }.joinToString("")
}
