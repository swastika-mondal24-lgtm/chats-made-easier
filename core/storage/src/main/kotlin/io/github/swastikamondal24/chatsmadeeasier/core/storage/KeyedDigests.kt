package io.github.swastikamondal24.chatsmadeeasier.core.storage

import java.io.ByteArrayOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Keyed digests with a chat's own secret (HMAC-SHA256). Pure Kotlin.
 *
 * Why keyed: a plain SHA-256 of "10:30 PERSON_1: Yes" could be recomputed by
 * anyone who guesses the content. With a per-chat secret that lives only
 * inside the encrypted database, digests reveal nothing without the database
 * key, and the same message in two chats gives unrelated digests.
 *
 * Every input is domain-separated ("message/v1", "source/v1") and each field
 * is length-prefixed, so ("ab", "c") and ("a", "bc") can never collide.
 */
internal class KeyedDigests(secret: ByteArray) {
    private val key = SecretKeySpec(secret.copyOf(), "HmacSHA256")

    init {
        require(secret.size == SECRET_BYTES) { "secret must be $SECRET_BYTES bytes" }
    }

    /**
     * Digest of one stored message: time as written in the export, its
     * precision, kind, sender alias and masked text. The position in the chat is
     * deliberately left out, because it shifts between exports.
     */
    fun message(
        localTime: String,
        precision: String,
        kind: String,
        senderAlias: String?,
        maskedText: String
    ): ByteArray = mac(MESSAGE_DOMAIN, localTime, precision, kind, senderAlias ?: "", maskedText)

    /** Digest of a transcript's SHA-256, to recognise the exact same file imported again. */
    fun source(transcriptSha256: ByteArray): ByteArray = mac(SOURCE_DOMAIN, hex(transcriptSha256))

    private fun mac(vararg parts: String): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts) {
            val bytes = part.toByteArray(Charsets.UTF_8)
            out.write(bytes.size ushr 24)
            out.write(bytes.size ushr 16)
            out.write(bytes.size ushr 8)
            out.write(bytes.size)
            out.write(bytes)
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        return mac.doFinal(out.toByteArray())
    }

    companion object {
        const val SECRET_BYTES = 32
        private const val MESSAGE_DOMAIN = "chats-made-easier/message/v1"
        private const val SOURCE_DOMAIN = "chats-made-easier/source/v1"

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        fun unhex(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
