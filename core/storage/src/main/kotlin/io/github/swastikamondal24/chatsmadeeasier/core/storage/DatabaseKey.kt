package io.github.swastikamondal24.chatsmadeeasier.core.storage

/**
 * The unwrapped database key, in the exact form SQLCipher is given it.
 *
 * SQLCipher treats its key input in one of two ways:
 * - a passphrase, which it stretches with PBKDF2 (256,000 rounds in SQLCipher 4),
 *   costing hundreds of milliseconds on every open; or
 * - a raw key, written as the blob literal `x'<64 hex digits>'`, used directly.
 *
 * Our key is 32 random bytes, so stretching adds nothing. We therefore pass the
 * raw-key literal. The driver hands these bytes to `sqlite3_key`, which
 * recognises the `x'...'` form. (The Android instrumented test checks that the
 * database opens with this literal and that any other key fails.)
 *
 * Lifetime: the SQLCipher driver keeps a reference to [sqlcipherKey] and reuses
 * it for every new pooled connection, so it must stay intact while the
 * database is open. [destroy] overwrites it with zeros and must only be called
 * after the database is closed. Zeroing this array cannot erase copies the JVM,
 * JNI or SQLCipher's native code made; we promise only that we drop ours.
 *
 * The bytes are never turned into a String (Strings cannot be wiped).
 */
class DatabaseKey private constructor(private val literal: ByteArray) {
    @Volatile
    var isDestroyed: Boolean = false
        private set

    /** The bytes to give SQLCipher. The same array every time; see the class comment on lifetime. */
    val sqlcipherKey: ByteArray
        get() {
            check(!isDestroyed) { "database key already destroyed" }
            return literal
        }

    /** Overwrites the key bytes. Call only after every connection using them is closed. */
    fun destroy() {
        literal.fill(0)
        isDestroyed = true
    }

    override fun toString(): String = "DatabaseKey(<redacted>)"

    companion object {
        private val HEX = "0123456789abcdef".toByteArray(Charsets.US_ASCII)

        /**
         * Builds the raw-key literal from [raw] (32 bytes), then zeroes [raw] so only
         * one copy of the key stays in our hands.
         */
        fun fromRaw(raw: ByteArray): DatabaseKey {
            try {
                require(raw.size == KeyEnvelope.DEK_BYTES) { "database key must be ${KeyEnvelope.DEK_BYTES} bytes" }
                // x ' 64-hex '
                val literal = ByteArray(3 + raw.size * 2)
                literal[0] = 'x'.code.toByte()
                literal[1] = '\''.code.toByte()
                for (i in raw.indices) {
                    val b = raw[i].toInt() and 0xFF
                    literal[2 + i * 2] = HEX[b ushr 4]
                    literal[3 + i * 2] = HEX[b and 0x0F]
                }
                literal[literal.size - 1] = '\''.code.toByte()
                return DatabaseKey(literal)
            } finally {
                raw.fill(0)
            }
        }
    }
}
