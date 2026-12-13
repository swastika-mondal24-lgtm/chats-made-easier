package io.github.swastikamondal24.chatsmadeeasier.cloud

import android.content.Context
import androidx.core.content.edit
import io.github.swastikamondal24.chatsmadeeasier.core.assist.TextGenerator
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.CloudGenerator
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.CloudProvider
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.SendMode
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.storage.ApiKeyVault
import io.github.swastikamondal24.chatsmadeeasier.core.storage.forApp
import io.github.swastikamondal24.chatsmadeeasier.importing.CloudAccess
import io.github.swastikamondal24.chatsmadeeasier.importing.CloudChoice

/**
 * The cloud AI setting on the phone (step 14a, ADR 0024).
 *
 * Two kinds of data, kept apart on purpose:
 * - The choice (provider on or off, masked or unmasked): two plain values in
 *   private preferences. No chat data, nothing secret.
 * - The API key: only in [ApiKeyVault], sealed by a Keystore key and never
 *   backed up. It is read when a request is made and never shown again.
 *
 * Off by default: until the person turns a provider on, [current] is null and
 * the app behaves exactly as before, fully on the phone.
 */
class AppCloudAccess(context: Context) : CloudAccess {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val vault: ApiKeyVault = ApiKeyVault.forApp(app)

    override fun current(): CloudChoice? {
        val provider = provider() ?: return null
        return CloudChoice(provider, mode())
    }

    override fun generator(choice: CloudChoice, values: Map<Alias, String>): TextGenerator? {
        val key = vault.load(choice.provider.name) ?: return null
        return CloudGenerator(choice.provider, key, choice.mode, values)
    }

    /** The provider in use, or null when cloud AI is off. */
    fun provider(): CloudProvider? =
        prefs.getString(KEY_PROVIDER, null)?.let { name -> CloudProvider.entries.firstOrNull { it.name == name } }

    fun setProvider(provider: CloudProvider?) = prefs.edit {
        if (provider == null) remove(KEY_PROVIDER) else putString(KEY_PROVIDER, provider.name)
    }

    fun mode(): SendMode = if (prefs.getString(KEY_MODE, null) ==
        SendMode.UNMASKED.name
    ) {
        SendMode.UNMASKED
    } else {
        SendMode.MASKED
    }

    fun setMode(mode: SendMode) = prefs.edit { putString(KEY_MODE, mode.name) }

    fun hasKey(provider: CloudProvider): Boolean = vault.has(provider.name)

    fun saveKey(provider: CloudProvider, key: String) = vault.save(provider.name, key)

    /** Forgets the key and turns cloud AI off, back to on-device only. */
    fun deleteKey(provider: CloudProvider) {
        vault.delete(provider.name)
        if (provider() == provider) setProvider(null)
    }

    private companion object {
        const val PREFS = "cloud"
        const val KEY_PROVIDER = "provider"
        const val KEY_MODE = "mode"
    }
}
