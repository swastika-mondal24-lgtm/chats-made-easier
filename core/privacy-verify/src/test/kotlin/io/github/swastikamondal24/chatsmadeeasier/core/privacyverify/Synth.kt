package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

import kotlin.random.Random

/**
 * Synthetic values, assembled at run time so this file never contains a
 * complete phone, card, PAN, email or key (the privacy guard would rightly
 * reject the commit). Separate from :core:privacy's test helper on purpose:
 * the two modules' tests should not share generators any more than their code.
 */
object Synth {
    const val AT = "@"

    fun digits(r: Random, n: Int): String = buildString { repeat(n) { append(r.nextInt(10)) } }

    fun letters(r: Random, n: Int): String = buildString { repeat(n) { append('A' + r.nextInt(26)) } }

    fun mobile(r: Random): String = (6 + r.nextInt(4)).toString() + digits(r, 9)

    fun card(r: Random): String {
        val body = "4" + digits(r, 14)
        return (0..9).map { body + it }.first { luhnValid(it) }
    }

    fun twelve(r: Random): String = (2 + r.nextInt(8)).toString() + digits(r, 11)

    fun pan(r: Random): String = letters(r, 3) + "P" + letters(r, 1) + digits(r, 4) + letters(r, 1)

    fun email(r: Random): String = "user" + digits(r, 3) + AT + "example" + ".org"

    fun upi(r: Random): String = "pay" + digits(r, 4) + AT + "okfake"

    /** A random 32-character key with upper, lower and digits. */
    fun key(r: Random): String {
        val alphabet = ('A'..'Z') + ('a'..'z') + ('0'..'9')
        return buildString { repeat(30) { append(alphabet[r.nextInt(alphabet.size)]) } } + r.nextInt(10) + r.nextInt(10)
    }

    private val WORDS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    private val HINDI = listOf("shunya", "ek", "do", "teen", "chaar", "paanch", "chhe", "saat", "aath", "nau")

    fun inWords(value: String, hindi: Boolean = false): String =
        value.map { (if (hindi) HINDI else WORDS)[it - '0'] }.joinToString(" ")

    fun grouped(value: String, separator: String, vararg sizes: Int): String {
        val parts = ArrayList<String>()
        var i = 0
        for (s in sizes) {
            parts += value.substring(i, i + s)
            i += s
        }
        if (i < value.length) parts += value.substring(i)
        return parts.joinToString(separator)
    }

    /** Writes digits in another script; zero is that script's digit zero. */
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

fun scanner(known: KnownValues = KnownValues.EMPTY, policy: ResidualRiskPolicy = ResidualRiskPolicy.IMPORT) =
    ResidualPiiScanner(known, policy)

/** The finding that covers [start, end) of the scanned text, if any. */
fun ScanResult.covering(start: Int, end: Int): PrivacyFinding? = findings.firstOrNull {
    it.start <= start &&
        it.end >= end
}
