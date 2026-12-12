package io.github.swastikamondal24.chatsmadeeasier.core.storage

import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * In-memory [KeyProtector] for JVM tests. Uses the JDK's real AES-GCM, so a
 * changed envelope fails authentication exactly as it would in Keystore. Knobs
 * simulate what a phone can do: software-only keys, invalidated keys, a key
 * store that is temporarily unavailable.
 */
class FakeKeyProtector(var backingForNewKeys: KeyBacking = KeyBacking.TRUSTED_ENVIRONMENT) : KeyProtector {
    private val keys = LinkedHashMap<String, Pair<SecretKey, KeyBacking>>()
    val invalidated = HashSet<String>()
    var unavailable = false
    var creations = 0
        private set

    private fun check() {
        if (unavailable) throw KeyProtectorException(KeyProtectorException.Kind.UNAVAILABLE)
    }

    @Synchronized
    override fun exists(alias: String): Boolean {
        check()
        return alias in keys
    }

    @Synchronized
    override fun create(alias: String, preferStrongBox: Boolean): KeyBacking {
        check()
        require(alias !in keys) { "alias reused" }
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        keys[alias] = key to backingForNewKeys
        creations++
        return backingForNewKeys
    }

    @Synchronized
    override fun backing(alias: String): KeyBacking {
        check()
        return keys[alias]?.second ?: throw KeyProtectorException(KeyProtectorException.Kind.MISSING)
    }

    @Synchronized
    override fun seal(alias: String, plaintext: ByteArray, aad: ByteArray): Sealed {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(alias))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return Sealed(cipher.iv, ciphertext)
    }

    @Synchronized
    override fun open(alias: String, iv: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(alias), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return try {
            cipher.doFinal(ciphertext)
        } catch (e: AEADBadTagException) {
            throw KeyProtectorException(KeyProtectorException.Kind.AUTHENTICATION_FAILED, e)
        }
    }

    private fun key(alias: String): SecretKey {
        check()
        if (alias in invalidated) throw KeyProtectorException(KeyProtectorException.Kind.INVALIDATED)
        return keys[alias]?.first ?: throw KeyProtectorException(KeyProtectorException.Kind.MISSING)
    }

    @Synchronized
    override fun aliases(): List<String> {
        check()
        return keys.keys.filter { it.startsWith(KeyProtector.ALIAS_PREFIX) }
    }

    @Synchronized
    override fun delete(alias: String) {
        check()
        keys.remove(alias)
        invalidated.remove(alias)
    }

    /** Adds a key the way an interrupted earlier run would have left it. */
    @Synchronized
    fun plantKey(alias: String) {
        keys[alias] = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() to backingForNewKeys
    }

    @Synchronized
    fun forget(alias: String) {
        keys.remove(alias)
    }

    @Synchronized
    fun setBacking(alias: String, backing: KeyBacking) {
        keys[alias] = keys.getValue(alias).first to backing
    }
}
