package io.github.swastikamondal24.chatsmadeeasier.core.privacy

/**
 * Check-digit algorithms. In this module a checksum only *raises confidence*; a
 * number that fails it can still be masked (for example a mistyped Aadhaar
 * number next to the word "Aadhaar"). See ADR 0010.
 */
internal object Checksums {
    /** Luhn (mod 10), used by payment cards. [digits] must contain only 0-9. */
    fun luhn(digits: String): Boolean {
        if (digits.length < 2) return false
        var sum = 0
        for ((i, c) in digits.reversed().withIndex()) {
            var d = c - '0'
            if (i % 2 == 1) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
        }
        return sum % 10 == 0
    }

    // Verhoeff tables: multiplication in the dihedral group D5, a permutation, and inverses.
    private val D = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
        intArrayOf(1, 2, 3, 4, 0, 6, 7, 8, 9, 5),
        intArrayOf(2, 3, 4, 0, 1, 7, 8, 9, 5, 6),
        intArrayOf(3, 4, 0, 1, 2, 8, 9, 5, 6, 7),
        intArrayOf(4, 0, 1, 2, 3, 9, 5, 6, 7, 8),
        intArrayOf(5, 9, 8, 7, 6, 0, 4, 3, 2, 1),
        intArrayOf(6, 5, 9, 8, 7, 1, 0, 4, 3, 2),
        intArrayOf(7, 6, 5, 9, 8, 2, 1, 0, 4, 3),
        intArrayOf(8, 7, 6, 5, 9, 3, 2, 1, 0, 4),
        intArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0)
    )
    private val P = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
        intArrayOf(1, 5, 7, 6, 2, 8, 3, 0, 9, 4),
        intArrayOf(5, 8, 0, 3, 7, 9, 6, 1, 4, 2),
        intArrayOf(8, 9, 1, 6, 0, 4, 3, 5, 2, 7),
        intArrayOf(9, 4, 5, 3, 1, 2, 6, 8, 7, 0),
        intArrayOf(4, 2, 8, 6, 5, 7, 3, 9, 0, 1),
        intArrayOf(2, 7, 9, 3, 8, 0, 6, 4, 1, 5),
        intArrayOf(7, 0, 4, 6, 9, 1, 3, 2, 5, 8)
    )
    private val INV = intArrayOf(0, 4, 3, 2, 1, 5, 6, 7, 8, 9)

    /** Verhoeff, used by Aadhaar. [digits] must contain only 0-9. */
    fun verhoeff(digits: String): Boolean {
        var c = 0
        for ((i, ch) in digits.reversed().withIndex()) c = D[c][P[i % 8][ch - '0']]
        return c == 0
    }

    /** The digit to append to [digits] so that it passes [verhoeff]. Used by tests to build synthetic values. */
    fun verhoeffCheckDigit(digits: String): Int {
        var c = 0
        for ((i, ch) in digits.reversed().withIndex()) c = D[c][P[(i + 1) % 8][ch - '0']]
        return INV[c]
    }
}
