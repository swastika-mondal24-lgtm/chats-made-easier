package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import java.io.ByteArrayOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Keeps aliases stable when a saved chat is imported again (step 8b), without
 * the saved chat ever storing a real name or number.
 *
 * For each identity, the store keeps only
 * `HMAC-SHA256(chat secret, "alias/v1" | type | canonical-version | canonical value)`
 * and the alias it had. On re-import, masking computes the same digest for
 * each identity it meets and, if it is known, reuses the alias. Without the
 * chat's secret (which lives only inside the encrypted database), the digests
 * cannot be checked against guessed names.
 *
 * Built by the storage module from a saved chat (or with a fresh secret for a
 * new chat). The secret is copied in and never exposed.
 */
class AliasContinuation(secret: ByteArray, known: Map<String, Alias>) {
    private val key = SecretKeySpec(secret.copyOf(), "HmacSHA256")
    private val knownByDigest = HashMap(known)

    init {
        require(secret.size == SECRET_BYTES) { "secret must be $SECRET_BYTES bytes" }
        require(known.keys.all { HEX_64.matches(it) }) { "digests must be 64 lower-case hex characters" }
    }

    /** Aliases the saved chat already uses, so new identities get new numbers. */
    internal val reserved: Collection<Alias> get() = knownByDigest.values

    internal fun previousAlias(type: String, key: String): Alias? = knownByDigest[digest(type, key)]

    /** Lower-case hex HMAC of one identity, domain-separated and length-prefixed (no ambiguity between fields). */
    internal fun digest(type: String, canonicalKey: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        val out = ByteArrayOutputStream()
        for (part in listOf(DOMAIN, type, CANONICAL_VERSION.toString(), canonicalKey)) {
            val bytes = part.toByteArray(Charsets.UTF_8)
            out.write(bytes.size ushr 24)
            out.write(bytes.size ushr 16)
            out.write(bytes.size ushr 8)
            out.write(bytes.size)
            out.write(bytes)
        }
        return mac.doFinal(out.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    override fun toString(): String = "AliasContinuation(<${knownByDigest.size} known>)"

    companion object {
        const val SECRET_BYTES = 32

        /** Raise when the canonical form of names or numbers changes; old digests then stop matching on purpose. */
        const val CANONICAL_VERSION = 1
        private const val DOMAIN = "chats-made-easier/alias/v1"
        private val HEX_64 = Regex("^[0-9a-f]{64}$")
    }
}

/** One identity's keyed digest and alias, for the store. Contains no real value. */
class AliasDigest(val alias: Alias, val entityType: String, val digestHex: String, val canonicalVersion: Int) {
    override fun toString(): String = "AliasDigest($alias, $entityType)"
}

/** Versions of the tools that produced a conversation, stored so a later policy change can mark it for re-checking. */
data class ToolVersions(val parser: Int, val engine: Int, val scanner: Int)

/** Residual findings counted by category and severity. Never the text. */
data class FindingCount(val category: String, val severity: String, val count: Int)
