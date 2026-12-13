package io.github.swastikamondal24.chatsmadeeasier.core.storage

import java.io.File
import java.io.IOException

/**
 * Keeps the person's cloud API keys (ADR 0024), one per provider, encrypted
 * at rest.
 *
 * Each key is sealed with AES-256-GCM by a Keystore key ([KeyProtector]) that
 * never leaves StrongBox or the TEE, so a copy of the app's files is useless
 * without the phone. The file holds the IV and the ciphertext only. The
 * provider's name is the GCM "additional data": a sealed Claude key moved to
 * another provider's file fails to open instead of being sent elsewhere.
 *
 * Files live in noBackupFilesDir/cloud-keys, which backups and device
 * transfer skip (allowBackup is also off). A key is never logged and never
 * shown again after saving; the screen only says whether one is saved.
 *
 * Python analogy: a dict on disk, `{provider: encrypt(key)}`, where the
 * encryption key lives in hardware.
 */
class ApiKeyVault internal constructor(private val directory: File, private val protector: KeyProtector) {
    private val alias = protector.aliasPrefix + "main"

    fun has(provider: String): Boolean = file(provider).exists()

    /** Seals and saves [key] for [provider], replacing any earlier one. */
    @Synchronized
    fun save(provider: String, key: String) {
        require(key.isNotBlank()) { "empty key" }
        if (!protector.exists(alias)) protector.create(alias, preferStrongBox = true)
        val sealed = protector.seal(alias, key.trim().toByteArray(Charsets.UTF_8), aad(provider))
        require(sealed.iv.size in 1..MAX_IV) { "unexpected IV size" }
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("cannot create key folder")
        val target = file(provider)
        val temporary = File(directory, target.name + ".tmp")
        temporary.writeBytes(byteArrayOf(sealed.iv.size.toByte()) + sealed.iv + sealed.ciphertext)
        if (!temporary.renameTo(target)) {
            temporary.delete()
            throw IOException("cannot save key")
        }
    }

    /** The saved key, or null when none is saved or it can no longer be opened (then it is deleted). */
    @Synchronized
    fun load(provider: String): String? {
        val bytes = file(provider).takeIf { it.exists() }?.readBytes() ?: return null
        val ivSize = bytes.firstOrNull()?.toInt() ?: return null
        if (ivSize !in 1..MAX_IV || bytes.size <= 1 + ivSize) {
            delete(provider)
            return null
        }
        return try {
            val iv = bytes.copyOfRange(1, 1 + ivSize)
            val plain = protector.open(alias, iv, bytes.copyOfRange(1 + ivSize, bytes.size), aad(provider))
            String(plain, Charsets.UTF_8).also { plain.fill(0) }
        } catch (_: KeyProtectorException) {
            // Keystore key gone (for example after a security reset): the person enters the key again.
            delete(provider)
            null
        }
    }

    @Synchronized
    fun delete(provider: String) {
        file(provider).delete()
    }

    /** Deletes every saved key and the Keystore key that sealed them. */
    @Synchronized
    fun deleteAll() {
        directory.listFiles()?.forEach { it.delete() }
        if (protector.exists(alias)) protector.delete(alias)
    }

    private fun file(provider: String): File {
        require(provider.matches(NAME)) { "bad provider name" }
        return File(directory, "$provider.key")
    }

    private fun aad(provider: String) = "cme.cloudkey.v1:$provider".toByteArray(Charsets.UTF_8)

    companion object {
        private val NAME = Regex("^[A-Z][A-Z0-9_]{0,31}$")
        private const val MAX_IV = 32
        internal const val DIRECTORY = "cloud-keys"
    }
}
