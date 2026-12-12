package io.github.swastikamondal24.chatsmadeeasier.core.storage

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * [KeyProtector] backed by Android Keystore.
 *
 * The KEK is an AES-256 key generated inside Keystore for GCM encryption only.
 * Its bytes never enter the app's memory: the app asks Keystore to encrypt or
 * decrypt, and Keystore does it in StrongBox or the TEE.
 *
 * Choices:
 * - `setRandomizedEncryptionRequired(true)`: Keystore picks a fresh random IV
 *   for every wrap and refuses a caller-chosen one, so an IV is never reused.
 * - No user-authentication requirement yet. The key is usable whenever the
 *   app runs, so saved data is encrypted at rest but readable while the phone
 *   is unlocked and the app is open. An app lock (BiometricPrompt with an
 *   authentication-bound key) is a later step; until it exists the app must not
 *   show any "protected by fingerprint" badge (PRIVACY_DESIGN, "Storage").
 * - StrongBox is requested first; [StrongBoxUnavailableException] falls back
 *   to the TEE. Where the key really lives is read back from [KeyInfo].
 */
internal class KeystoreKeyProtector(override val aliasPrefix: String = KeyProtector.ALIAS_PREFIX) : KeyProtector {
    private val keyStore: KeyStore by lazy {
        try {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        } catch (e: GeneralSecurityException) {
            throw KeyProtectorException(KeyProtectorException.Kind.UNAVAILABLE, e)
        } catch (e: java.io.IOException) {
            throw KeyProtectorException(KeyProtectorException.Kind.UNAVAILABLE, e)
        }
    }

    override fun exists(alias: String): Boolean = guard { keyStore.containsAlias(alias) }

    override fun create(alias: String, preferStrongBox: Boolean): KeyBacking = guard {
        if (preferStrongBox) {
            try {
                generate(alias, strongBox = true)
            } catch (_: StrongBoxUnavailableException) {
                generate(alias, strongBox = false)
            }
        } else {
            generate(alias, strongBox = false)
        }
        backing(alias)
    }

    private fun generate(alias: String, strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(spec)
        generator.generateKey()
    }

    override fun backing(alias: String): KeyBacking = guard {
        val key = secretKey(alias)
        val factory = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE)
        val info = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeyBacking.STRONGBOX
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeyBacking.TRUSTED_ENVIRONMENT
                KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> KeyBacking.SECURE_HARDWARE
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> KeyBacking.SOFTWARE
                else -> KeyBacking.UNKNOWN
            }
        } else {
            // Android 10 and 11 only report "inside secure hardware or not".
            @Suppress("DEPRECATION")
            if (info.isInsideSecureHardware) KeyBacking.SECURE_HARDWARE else KeyBacking.SOFTWARE
        }
    }

    override fun seal(alias: String, plaintext: ByteArray, aad: ByteArray): Sealed = guard {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(alias))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        Sealed(cipher.iv, ciphertext)
    }

    override fun open(alias: String, iv: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray = guard {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(alias), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        cipher.doFinal(ciphertext)
    }

    override fun aliases(): List<String> = guard { keyStore.aliases().toList().filter { it.startsWith(aliasPrefix) } }

    override fun delete(alias: String) = guard {
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    private fun secretKey(alias: String): SecretKey =
        keyStore.getKey(alias, null) as? SecretKey ?: throw KeyProtectorException(KeyProtectorException.Kind.MISSING)

    /**
     * Maps Keystore's many exception types to the four kinds the lifecycle
     * understands. The order matters: the specific subclasses come first.
     */
    private inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: KeyProtectorException) {
        throw e
    } catch (e: KeyPermanentlyInvalidatedException) {
        throw KeyProtectorException(KeyProtectorException.Kind.INVALIDATED, e)
    } catch (e: AEADBadTagException) {
        throw KeyProtectorException(KeyProtectorException.Kind.AUTHENTICATION_FAILED, e)
    } catch (e: UnrecoverableKeyException) {
        throw KeyProtectorException(KeyProtectorException.Kind.INVALIDATED, e)
    } catch (e: KeyStoreException) {
        throw KeyProtectorException(KeyProtectorException.Kind.UNAVAILABLE, e)
    } catch (e: GeneralSecurityException) {
        throw KeyProtectorException(KeyProtectorException.Kind.UNAVAILABLE, e)
    } catch (e: ProviderException) {
        // Keystore reports some hardware failures as ProviderException (unchecked).
        throw KeyProtectorException(KeyProtectorException.Kind.UNAVAILABLE, e)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}
