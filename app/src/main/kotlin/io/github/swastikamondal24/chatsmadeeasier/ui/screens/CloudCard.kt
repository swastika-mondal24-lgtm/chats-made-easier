package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.cloud.AppCloudAccess
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.CloudProvider
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.SendMode
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing

/**
 * Step 14a: the cloud AI setting on the home screen (ADR 0024).
 *
 * - Off by default. Pick a provider (Claude or Gemini); turning it on needs
 *   that provider's key saved first. Only one provider is on at a time.
 * - Gemini has a free tier; the card says that free-tier requests may be used
 *   by Google to improve its products.
 * - The key field hides what is typed, offers no suggestions, and is cleared
 *   after saving; a saved key is never shown again, only "Key saved".
 * - "Masked" is the default. "Unmasked" asks once more, because real names
 *   and links then leave the phone.
 */
@Composable
fun CloudCard() {
    val context = LocalContext.current
    val cloud = remember { AppCloudAccess(context) }
    var provider by remember { mutableStateOf(cloud.provider() ?: CloudProvider.GEMINI) }
    var on by remember { mutableStateOf(cloud.provider() == provider) }
    var hasKey by remember { mutableStateOf(cloud.hasKey(provider)) }
    var mode by remember { mutableStateOf(cloud.mode()) }
    var typed by remember { mutableStateOf("") }
    var keyProblem by remember { mutableStateOf(false) }
    var confirmUnmasked by remember { mutableStateOf(false) }

    AppCard(Modifier.testTag("cloud_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            CloudProvider.entries.forEach { p ->
                ModeRow(p.label, p == provider, "cloud_provider_" + p.name.lowercase()) {
                    provider = p
                    on = cloud.provider() == p
                    hasKey = cloud.hasKey(p)
                    typed = ""
                    keyProblem = false
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.cloud_title, provider.label), style = MaterialTheme.typography.titleMedium)
                Muted(stringResource(if (on) R.string.cloud_on else R.string.cloud_off))
            }
            Switch(
                checked = on,
                onCheckedChange = { wanted ->
                    on = wanted && hasKey
                    cloud.setProvider(if (on) provider else null)
                },
                enabled = hasKey || on,
                modifier = Modifier.testTag("cloud_switch")
            )
        }
        if (hasKey) {
            Muted(stringResource(R.string.cloud_key_saved))
            SecondaryButton(
                stringResource(R.string.cloud_key_delete),
                {
                    cloud.deleteKey(provider)
                    hasKey = false
                    on = false
                },
                Modifier.testTag("cloud_key_delete"),
                destructive = true
            )
        } else {
            OutlinedTextField(
                value = typed,
                onValueChange = {
                    typed = it.take(MAX_KEY)
                    keyProblem = false
                },
                label = { Text(stringResource(R.string.cloud_key_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                isError = keyProblem,
                modifier = Modifier.fillMaxWidth().testTag("cloud_key")
            )
            if (keyProblem) Muted(stringResource(R.string.cloud_key_bad, provider.keyPrefixes.joinToString(" or ")))
            SecondaryButton(
                stringResource(R.string.cloud_key_save),
                {
                    val key = typed.trim()
                    if (!provider.looksLikeKey(key) || key.length < MIN_KEY) {
                        keyProblem = true
                    } else {
                        cloud.saveKey(provider, key)
                        typed = ""
                        hasKey = true
                    }
                },
                Modifier.testTag("cloud_key_save")
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            ModeRow(stringResource(R.string.cloud_masked), mode == SendMode.MASKED, "cloud_masked") {
                mode = SendMode.MASKED
                cloud.setMode(SendMode.MASKED)
            }
            ModeRow(stringResource(R.string.cloud_unmasked), mode == SendMode.UNMASKED, "cloud_unmasked") {
                if (mode != SendMode.UNMASKED) confirmUnmasked = true
            }
        }
        if (provider.mayTrainOnFreeTier) Muted(stringResource(R.string.cloud_free_tier, provider.label))
        Muted(stringResource(R.string.cloud_how))
    }
    if (confirmUnmasked) {
        AlertDialog(
            onDismissRequest = { confirmUnmasked = false },
            title = { Text(stringResource(R.string.cloud_unmasked_title)) },
            text = { Text(stringResource(R.string.cloud_unmasked_body, provider.label)) },
            confirmButton = {
                TextButton(onClick = {
                    mode = SendMode.UNMASKED
                    cloud.setMode(SendMode.UNMASKED)
                    confirmUnmasked = false
                }) { Text(stringResource(R.string.cloud_unmasked_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnmasked = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun ModeRow(label: String, selected: Boolean, tag: String, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val MAX_KEY = 300
private const val MIN_KEY = 20
