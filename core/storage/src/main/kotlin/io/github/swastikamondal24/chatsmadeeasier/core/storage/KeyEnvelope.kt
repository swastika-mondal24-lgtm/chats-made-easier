package io.github.swastikamondal24.chatsmadeeasier.core.storage

import java.io.ByteArrayOutputStream

/**
 * The only file that holds the database key, and it holds it encrypted.
 *
 * Envelope encryption (ADR 0013): a random 32-byte data-encryption key (DEK)
 * encrypts the database through SQLCipher. The DEK itself is encrypted
 * ("wrapped") with AES-256-GCM by a key-encryption key (KEK) that lives inside
 * Android Keystore and never leaves it. This class is the on-disk format of the
 * wrapped DEK, plus what it is bound to.
 *
 * Layout, version 1 (all lengths explicit, so a truncated or padded file is
 * rejected rather than half-read):
 * ```
 * magic        4 bytes   "CMEK"
 * version      1 byte    1
 * databaseId  16 bytes   random; also stored inside the database (storage_meta)
 * aliasLength  1 byte    1..64
 * kekAlias     n bytes   ASCII [A-Za-z0-9._-], the Keystore alias of the KEK
 * ivLength     1 byte    12..16 (Keystore picks a fresh 12-byte IV for each wrap)
 * iv           n bytes
 * ctLength     2 bytes   big-endian, exactly 48 (32-byte DEK + 16-byte GCM tag)
 * ciphertext   n bytes
 * ```
 *
 * The header (magic to kekAlias) plus a purpose string is the GCM "additional
 * authenticated data" (AAD): not secret, but any change to it makes unwrapping
 * fail. So an attacker cannot point this envelope at another database id or
 * another Keystore key without detection.
 *
 * Nothing secret is in [toString]; the ciphertext is safe to hold, not to log.
 */
class KeyEnvelope(databaseId: ByteArray, val kekAlias: String, iv: ByteArray, ciphertext: ByteArray) {
    // Defensive copies: the caller cannot change the envelope after checks pass.
    private val databaseIdBytes = databaseId.copyOf()
    private val ivBytes = iv.copyOf()
    private val ciphertextBytes = ciphertext.copyOf()

    init {
        require(databaseIdBytes.size == DATABASE_ID_BYTES) { "databaseId must be $DATABASE_ID_BYTES bytes" }
        require(isValidAlias(kekAlias)) { "kekAlias has an invalid format" }
        require(ivBytes.size in IV_RANGE) { "iv must be 12..16 bytes" }
        require(ciphertextBytes.size == CIPHERTEXT_BYTES) { "ciphertext must be $CIPHERTEXT_BYTES bytes" }
    }

    val databaseId: ByteArray get() = databaseIdBytes.copyOf()
    val iv: ByteArray get() = ivBytes.copyOf()
    val ciphertext: ByteArray get() = ciphertextBytes.copyOf()

    /** The bytes GCM authenticates alongside the ciphertext. */
    fun aad(): ByteArray = aadFor(databaseIdBytes, kekAlias)

    fun encode(): ByteArray {
        val out = ByteArrayOutputStream(128)
        out.write(header(databaseIdBytes, kekAlias))
        out.write(ivBytes.size)
        out.write(ivBytes)
        out.write(ciphertextBytes.size ushr 8)
        out.write(ciphertextBytes.size and 0xFF)
        out.write(ciphertextBytes)
        return out.toByteArray()
    }

    override fun toString(): String = "KeyEnvelope(v$VERSION, alias=$kekAlias)"

    /** Thrown for any envelope that is not exactly a valid version-1 encoding. */
    class MalformedException(reason: String) : Exception(reason)

    companion object {
        const val VERSION = 1
        const val DATABASE_ID_BYTES = 16
        const val DEK_BYTES = 32
        private const val GCM_TAG_BYTES = 16
        const val CIPHERTEXT_BYTES = DEK_BYTES + GCM_TAG_BYTES
        private val IV_RANGE = 12..16
        private const val MAX_ALIAS = 64

        /** Larger files are rejected before parsing; a valid envelope is about 110 bytes. */
        const val MAX_ENCODED_BYTES = 512

        private val MAGIC = byteArrayOf('C'.code.toByte(), 'M'.code.toByte(), 'E'.code.toByte(), 'K'.code.toByte())

        // Domain separation: these AAD bytes can only ever authenticate a SQLCipher DEK.
        private val PURPOSE = "chats-made-easier/sqlcipher-dek/v1".toByteArray(Charsets.US_ASCII)

        fun isValidAlias(alias: String): Boolean = alias.length in 1..MAX_ALIAS &&
            alias.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._-" }

        fun aadFor(databaseId: ByteArray, kekAlias: String): ByteArray = header(databaseId, kekAlias) + PURPOSE

        private fun header(databaseId: ByteArray, kekAlias: String): ByteArray {
            val alias = kekAlias.toByteArray(Charsets.US_ASCII)
            val out = ByteArrayOutputStream(32 + alias.size)
            out.write(MAGIC)
            out.write(VERSION)
            out.write(databaseId)
            out.write(alias.size)
            out.write(alias)
            return out.toByteArray()
        }

        /** Parses [bytes]; anything other than one exact version-1 envelope throws [MalformedException]. */
        fun decode(bytes: ByteArray): KeyEnvelope {
            if (bytes.size > MAX_ENCODED_BYTES) throw MalformedException("too large")
            var pos = 0
            fun take(n: Int): ByteArray {
                if (n < 0 || pos + n > bytes.size) throw MalformedException("truncated")
                return bytes.copyOfRange(pos, pos + n).also { pos += n }
            }
            fun byte(): Int = take(1)[0].toInt() and 0xFF

            if (!take(MAGIC.size).contentEquals(MAGIC)) throw MalformedException("bad magic")
            val version = byte()
            if (version != VERSION) throw MalformedException("unsupported version $version")
            val databaseId = take(DATABASE_ID_BYTES)
            val aliasLength = byte()
            if (aliasLength !in 1..MAX_ALIAS) throw MalformedException("bad alias length")
            val alias = String(take(aliasLength), Charsets.US_ASCII)
            if (!isValidAlias(alias)) throw MalformedException("bad alias")
            val ivLength = byte()
            if (ivLength !in IV_RANGE) throw MalformedException("bad iv length")
            val iv = take(ivLength)
            val ctLength = (byte() shl 8) or byte()
            if (ctLength != CIPHERTEXT_BYTES) throw MalformedException("bad ciphertext length")
            val ciphertext = take(ctLength)
            if (pos != bytes.size) throw MalformedException("trailing bytes")
            return KeyEnvelope(databaseId, alias, iv, ciphertext)
        }
    }
}
