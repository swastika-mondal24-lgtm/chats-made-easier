package io.github.swastikamondal24.chatsmadeeasier.core.storage

/**
 * The key-encryption key (KEK): wraps and unwraps the database key without ever
 * revealing itself. On a phone this is [KeystoreKeyProtector] (Android
 * Keystore); JVM tests use an in-memory fake. An interface, so the key
 * lifecycle ([KeyLifecycle]) can be tested on every failure path without a phone.
 *
 * Every failure is a [KeyProtectorException] with a [KeyProtectorException.Kind],
 * never a raw Keystore exception, so the lifecycle can map it to a clear
 * [StorageProblem]. Messages never contain key material.
 */
interface KeyProtector {
    /** True if a KEK with this alias exists. */
    fun exists(alias: String): Boolean

    /** Creates a new KEK, in StrongBox when [preferStrongBox] and the phone has it. Returns where it actually lives. */
    fun create(alias: String, preferStrongBox: Boolean): KeyBacking

    /** Where an existing KEK lives, as reported by the platform (not assumed from the phone model). */
    fun backing(alias: String): KeyBacking

    /** Encrypts [plaintext] with a fresh IV chosen by the key store, authenticating [aad]. */
    fun seal(alias: String, plaintext: ByteArray, aad: ByteArray): Sealed

    /** Decrypts; fails with [KeyProtectorException.Kind.AUTHENTICATION_FAILED] if anything was altered. */
    fun open(alias: String, iv: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray

    /**
     * Every KEK alias that belongs to this store: all start with [aliasPrefix].
     * A reset deletes exactly these, so two stores with different prefixes
     * (the person's saved chats and the debug speed test) never delete each
     * other's keys.
     */
    fun aliases(): List<String>

    /** The namespace of this store's KEK aliases. */
    val aliasPrefix: String get() = ALIAS_PREFIX

    /** Deletes a KEK. Deleting one that does not exist is not an error. */
    fun delete(alias: String)

    companion object {
        /** Namespaced and versioned; a random suffix makes each new KEK's alias unique. */
        const val ALIAS_PREFIX = "cme.storage.kek.v1."

        /**
         * The debug speed test's own store (step 10). Deliberately does not start
         * with [ALIAS_PREFIX], so neither store's aliases() can list the other's keys.
         */
        const val SPEED_TEST_ALIAS_PREFIX = "cme.speedtest.kek.v1."

        /** The key that seals cloud API keys (ADR 0024); a namespace of its own, like the speed test's. */
        const val CLOUD_KEYS_ALIAS_PREFIX = "cme.cloudkeys.kek.v1."
    }
}

/** IV and ciphertext (with the GCM tag appended) from [KeyProtector.seal]. */
class Sealed(val iv: ByteArray, val ciphertext: ByteArray)

/** Where a key lives. Read from the platform at run time (KeyInfo), never inferred from the device name. */
enum class KeyBacking(val isHardware: Boolean) {
    /** A separate secure chip (Galaxy S24+ has one). */
    STRONGBOX(true),

    /** The main processor's trusted execution environment. */
    TRUSTED_ENVIRONMENT(true),

    /** Secure hardware, kind not reported (Android 10 and 11 only say "inside secure hardware"). */
    SECURE_HARDWARE(true),

    /** Software only: the key's bytes could be extracted by a rooted attacker. Refused by default. */
    SOFTWARE(false),

    /** The platform did not say. Treated like software. */
    UNKNOWN(false)
}

/** Whether saved storage may use a key of a given [KeyBacking]. */
data class KeyPolicy(
    /** Try StrongBox first and fall back to the TEE if the phone has no StrongBox. */
    val preferStrongBox: Boolean = true,
    /**
     * False in the app: if the phone can only offer a software key, saving chats
     * is disabled instead of silently using a weaker key. Emulator tests set it
     * true, because emulators often report software keys.
     */
    val allowSoftwareKeys: Boolean = false
) {
    fun accepts(backing: KeyBacking): Boolean = backing.isHardware || allowSoftwareKeys
}

class KeyProtectorException(val kind: Kind, cause: Throwable? = null) : Exception(kind.name, cause) {
    enum class Kind {
        /** No key under this alias. */
        MISSING,

        /** The key exists but can no longer be used (for example the platform invalidated it). */
        INVALIDATED,

        /** The ciphertext, IV or AAD did not authenticate: wrong key or altered envelope. */
        AUTHENTICATION_FAILED,

        /** The key store failed for another reason; retrying later may work. */
        UNAVAILABLE
    }
}
