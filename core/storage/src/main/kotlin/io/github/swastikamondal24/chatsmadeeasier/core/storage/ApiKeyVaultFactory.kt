package io.github.swastikamondal24.chatsmadeeasier.core.storage

import android.content.Context
import java.io.File

/**
 * The app's [ApiKeyVault]: keys in noBackupFilesDir/cloud-keys, sealed by a
 * Keystore key in its own alias namespace, so saved-chat key handling
 * (which removes unknown aliases of its own prefix) can never touch it.
 * Kept apart from ApiKeyVault.kt so the vault's logic is tested on the JVM.
 * Cheap to create: it holds a folder path and a Keystore handle, no data.
 */
fun ApiKeyVault.Companion.forApp(context: Context): ApiKeyVault = ApiKeyVault(
    File(context.applicationContext.noBackupFilesDir, ApiKeyVault.DIRECTORY),
    KeystoreKeyProtector(KeyProtector.CLOUD_KEYS_ALIAS_PREFIX)
)
