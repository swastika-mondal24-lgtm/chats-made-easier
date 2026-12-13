package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.importing.ModelView
import io.github.swastikamondal24.chatsmadeeasier.ui.ScreenCapture
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.findActivity
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing

/**
 * Settings (step 14b): everything that is a choice rather than a chat, in
 * four groups, so Home only shows chats and the main action.
 *
 * - AI: the on-device model (opens the model screen; the row shows which
 *   model is installed) and cloud AI ([CloudCard]: provider, key, masked or
 *   unmasked).
 * - Privacy: "Allow screenshots and screen recording".
 * - Data: delete all saved chats (shown only when there are some).
 * - About: what stays on the phone and what is sent, in plain words.
 *
 * (Python analogy: a page of a settings dialog that reads and writes a few
 * stored preferences; the view model is not involved except for the model
 * status and deleting chats.)
 */
@Composable
fun SettingsScreen(
    model: ModelView,
    hasModelSupport: Boolean,
    hasChats: Boolean,
    onModel: () -> Unit,
    onDeleteAll: () -> Unit,
    onBack: () -> Unit
) {
    var confirmDeleteAll by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.settings), onBack = onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen)
                .testTag("settings_body"),
            verticalArrangement = Arrangement.spacedBy(Spacing.m)
        ) {
            ScreenTitle(stringResource(R.string.settings))

            SectionLabel(stringResource(R.string.settings_ai))
            if (hasModelSupport) ModelRow(model, onModel)
            CloudCard()

            SectionLabel(stringResource(R.string.settings_privacy))
            ScreenCaptureSwitch()

            if (hasChats) {
                SectionLabel(stringResource(R.string.settings_data))
                AppCard {
                    Muted(stringResource(R.string.settings_delete_all_body))
                    SecondaryButton(
                        stringResource(R.string.delete_all),
                        { confirmDeleteAll = true },
                        Modifier.testTag("delete_all"),
                        destructive = true
                    )
                }
            }

            SectionLabel(stringResource(R.string.settings_about))
            AppCard(accent = LocalAppColors.current.checked) {
                Text(stringResource(R.string.home_privacy_title), style = MaterialTheme.typography.titleMedium)
                Muted(stringResource(R.string.home_privacy_body))
                Muted(stringResource(R.string.settings_about_cloud))
            }
            Spacer(Modifier.height(Spacing.section))
        }
    }
    if (confirmDeleteAll) {
        DeleteAllDialog(
            onConfirm = {
                confirmDeleteAll = false
                onDeleteAll()
            },
            onDismiss = { confirmDeleteAll = false }
        )
    }
}

/** One tappable row: the on-device model and its state, opening the model screen. */
@Composable
private fun ModelRow(model: ModelView, onModel: () -> Unit) {
    val installed = model.installed
    AppCard(
        Modifier
            .clickable(role = Role.Button, onClick = onModel)
            .testTag("open_model")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.home_model), style = MaterialTheme.typography.titleMedium)
                Muted(
                    when {
                        model.loading -> stringResource(R.string.settings_model_checking)
                        installed != null -> stringResource(R.string.settings_model_ready, installed.displayName)
                        else -> stringResource(R.string.settings_model_none)
                    }
                )
            }
            Text("\u203A", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/**
 * Step 13e: "Allow screenshots and screen recording". On by default (ADR 0023);
 * turning it back on after switching it off asks once more.
 */
@Composable
private fun ScreenCaptureSwitch() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ScreenCapture.allowed(context)) }
    var confirm by remember { mutableStateOf(false) }
    AppCard(Modifier.testTag("screen_capture")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.capture_title), style = MaterialTheme.typography.titleMedium)
                Muted(stringResource(if (allowed) R.string.capture_on else R.string.capture_off))
            }
            Switch(
                checked = allowed,
                onCheckedChange = { on ->
                    if (on) {
                        confirm = true
                    } else {
                        context.findActivity()?.let { ScreenCapture.set(it, false) }
                        allowed = false
                    }
                },
                modifier = Modifier.testTag("screen_capture_switch")
            )
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.capture_confirm_title)) },
            text = { Text(stringResource(R.string.capture_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    context.findActivity()?.let { ScreenCapture.set(it, true) }
                    allowed = true
                    confirm = false
                }) { Text(stringResource(R.string.capture_confirm_yes)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

/** Deleting everything is irreversible, so the person types a word instead of tapping twice. */
@Composable
internal fun DeleteAllDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    val word = stringResource(R.string.delete_all_word)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_all_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.delete_all_body))
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it.take(20) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.delete_all_field)) },
                    modifier = Modifier.testTag("delete_all_field")
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = typed.trim() == word) {
                Text(stringResource(R.string.saved_delete_confirm), color = LocalAppColors.current.blocked)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}
