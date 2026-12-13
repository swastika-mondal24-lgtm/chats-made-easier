package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.importing.SavedChatSummary
import io.github.swastikamondal24.chatsmadeeasier.importing.ShelfProblem
import io.github.swastikamondal24.chatsmadeeasier.importing.ShelfView
import io.github.swastikamondal24.chatsmadeeasier.ui.Labels
import io.github.swastikamondal24.chatsmadeeasier.ui.ScreenCapture
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Pill
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.findActivity
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Start screen: saved chats (step 9b) first, then the main action (open an
 * export) and a short export guide. With no saved chats it is the 9a welcome.
 */
@Composable
fun HomeScreen(
    onOpenExport: () -> Unit,
    modifier: Modifier = Modifier,
    shelf: ShelfView = ShelfView.Off,
    onOpenChat: (ChatId) -> Unit = {},
    onRetry: () -> Unit = {},
    onDeleteAll: () -> Unit = {},
    /** Step 12: the on-device model screen; null hides the button (builds without a model). */
    onModel: (() -> Unit)? = null
) {
    var confirmDeleteAll by remember { mutableStateOf(false) }
    val hasChats = shelf is ShelfView.Ready
    Column(modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.app_name), onBack = null) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            Spacer(Modifier.height(Spacing.s))
            if (hasChats) {
                ScreenTitle(stringResource(R.string.saved_title))
                for (chat in shelf.chats) SavedChatRow(chat) { onOpenChat(chat.chatId) }
                PrimaryButton(stringResource(R.string.open_export), onOpenExport, Modifier.testTag("open_export"))
            } else {
                SectionLabel(stringResource(R.string.home_kicker))
                Text(
                    stringResource(R.string.home_title),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Muted(stringResource(R.string.home_body))
                when (shelf) {
                    is ShelfView.Problem -> ShelfProblemCard(shelf.problem, onRetry) { confirmDeleteAll = true }
                    ShelfView.Loading -> Muted(stringResource(R.string.saved_loading))
                    ShelfView.Empty -> Muted(stringResource(R.string.saved_empty))
                    else -> Unit
                }
                AppCard(accent = LocalAppColors.current.checked) {
                    Text(stringResource(R.string.home_privacy_title), style = MaterialTheme.typography.titleMedium)
                    Muted(stringResource(R.string.home_privacy_body))
                }
                PrimaryButton(stringResource(R.string.open_export), onOpenExport, Modifier.testTag("open_export"))
            }
            AppCard {
                ScreenTitleSmall(stringResource(R.string.home_how_title))
                Step(1, stringResource(R.string.home_how_1))
                Step(2, stringResource(R.string.home_how_2))
                Step(3, stringResource(R.string.home_how_3))
            }
            Muted(stringResource(R.string.home_formats))
            if (onModel != null) {
                SecondaryButton(stringResource(R.string.home_model), onModel, Modifier.testTag("open_model"))
            }
            ScreenCaptureSwitch()
            CloudCard()
            if (hasChats) {
                SecondaryButton(
                    stringResource(R.string.delete_all),
                    { confirmDeleteAll = true },
                    Modifier.testTag("delete_all"),
                    destructive = true
                )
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

/**
 * Step 13e: "Allow screenshots and screen recording". Off by default; turning
 * it on asks once more, because every screen can then be captured.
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

@Composable
private fun SavedChatRow(chat: SavedChatSummary, onClick: () -> Unit) {
    val date = remember(chat.updatedAt) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(chat.updatedAt.atZone(ZoneId.systemDefault()))
    }
    AppCard(
        Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("saved_chat")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(chat.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (chat.needsCheck) Pill(stringResource(R.string.saved_check_again), LocalAppColors.current.review)
        }
        Muted(
            stringResource(
                R.string.saved_row_detail,
                pluralStringResource(R.plurals.conversation_count, chat.messages, chat.messages),
                date
            )
        )
        Muted(pluralStringResource(R.plurals.saved_people, chat.people, chat.people))
    }
}

@Composable
private fun ShelfProblemCard(problem: ShelfProblem, onRetry: () -> Unit, onReset: () -> Unit) {
    AppCard(accent = LocalAppColors.current.blocked) {
        Text(
            stringResource(R.string.shelf_problem_title),
            style = MaterialTheme.typography.titleMedium,
            color = LocalAppColors.current.blocked
        )
        Muted(stringResource(Labels.shelfProblem(problem)))
        if (problem == ShelfProblem.TEMPORARY || problem == ShelfProblem.RESET_INCOMPLETE) {
            QuietButton(stringResource(R.string.shelf_retry), onRetry)
        }
        if (problem != ShelfProblem.NEWER_VERSION && problem != ShelfProblem.INSECURE_DEVICE) {
            SecondaryButton(stringResource(R.string.shelf_reset_button), onReset, destructive = true)
        }
    }
}

/** Deleting everything is irreversible, so the person types a word instead of tapping twice. */
@Composable
private fun DeleteAllDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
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

@Composable
private fun ScreenTitleSmall(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Step(number: Int, text: String) {
    Row {
        Text(
            number.toString(),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(Spacing.xxl)
        )
        Muted(text)
    }
}

/** Used by screens that only need a big title under the top bar. */
@Composable
fun TitleBlock(kicker: String?, title: String, body: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (kicker != null) SectionLabel(kicker)
        ScreenTitle(title)
        if (body != null) Muted(body)
    }
}
