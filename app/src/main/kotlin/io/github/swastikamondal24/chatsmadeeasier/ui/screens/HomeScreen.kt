package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.cloud.AppCloudAccess
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.importing.SavedChatSummary
import io.github.swastikamondal24.chatsmadeeasier.importing.ShelfProblem
import io.github.swastikamondal24.chatsmadeeasier.importing.ShelfView
import io.github.swastikamondal24.chatsmadeeasier.ui.Labels
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppLogo
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppWordmark
import io.github.swastikamondal24.chatsmadeeasier.ui.components.FeatureTile
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Pill
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TileRow
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Start screen (redesigned in step 14b).
 *
 * Top to bottom: the hero (logo, the app name in the display serif and the
 * tagline), the main action (open an export), saved chats as one
 * collapsible section (closed by default, so a long list does not push
 * everything else down), then the short export guide until the first chat is
 * saved, with four feature tiles in between. Everything that is a setting (models, cloud AI, screen capture,
 * deleting everything) moved to [SettingsScreen], behind the top-bar button.
 *
 * The badge says where AI runs: "On device", or "Cloud: Gemini" when cloud
 * AI is on. It is read from the saved setting each time Home is drawn.
 */
@Composable
fun HomeScreen(
    onOpenExport: () -> Unit,
    modifier: Modifier = Modifier,
    shelf: ShelfView = ShelfView.Off,
    onOpenChat: (ChatId) -> Unit = {},
    onRetry: () -> Unit = {},
    onDeleteAll: () -> Unit = {},
    onSettings: () -> Unit = {}
) {
    var confirmDeleteAll by remember { mutableStateOf(false) }
    var showSaved by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val cloud = remember { AppCloudAccess(context) }.current()
    Column(modifier.fillMaxSize()) {
        TopBar(kicker = null, onBack = null) {
            if (cloud == null) OnDeviceBadge() else CloudPill(cloud.provider.label.substringBefore(' '))
            QuietButton(stringResource(R.string.settings), onSettings, Modifier.testTag("open_settings"))
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            Hero()
            PrimaryButton(stringResource(R.string.open_export), onOpenExport, Modifier.testTag("open_export"))

            when (shelf) {
                is ShelfView.Ready -> SavedChats(shelf.chats, showSaved, { showSaved = !showSaved }, onOpenChat)
                is ShelfView.Problem -> ShelfProblemCard(shelf.problem, onRetry) { confirmDeleteAll = true }
                ShelfView.Loading -> Muted(stringResource(R.string.saved_loading))
                ShelfView.Empty -> Muted(stringResource(R.string.saved_empty))
                ShelfView.Off -> Unit
            }

            SectionLabel(stringResource(R.string.home_features))
            Features()

            if (shelf !is ShelfView.Ready) {
                AppCard {
                    ScreenTitleSmall(stringResource(R.string.home_how_title))
                    Step(1, stringResource(R.string.home_how_1))
                    Step(2, stringResource(R.string.home_how_2))
                    Step(3, stringResource(R.string.home_how_3))
                }
                AppCard(accent = LocalAppColors.current.checked) {
                    Text(stringResource(R.string.home_privacy_title), style = MaterialTheme.typography.titleMedium)
                    Muted(stringResource(R.string.home_privacy_body))
                }
            }
            Muted(stringResource(R.string.home_formats))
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
 * The top of Home: the logo, the app name in the display serif and the
 * tagline, over a soft mint glow (a vertical gradient that fades to the
 * background, so it adds depth without a picture).
 */
@Composable
private fun Hero() {
    val mint = MaterialTheme.colorScheme.primary
    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(listOf(mint.copy(alpha = 0.10f), Color.Transparent)),
                MaterialTheme.shapes.extraLarge
            )
            .padding(Spacing.l)
            .testTag("home_hero"),
        verticalArrangement = Arrangement.spacedBy(Spacing.m)
    ) {
        AppLogo(size = 60.dp)
        AppWordmark(stringResource(R.string.app_name), stringResource(R.string.app_name_accent))
        Text(
            stringResource(R.string.home_tagline),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Muted(stringResource(R.string.home_body))
    }
}

/** What the app can do, as a 2 x 2 grid of small tiles. */
@Composable
private fun Features() {
    val colors = LocalAppColors.current
    val mint = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        TileRow {
            FeatureTile(
                "\uD83D\uDCAC",
                stringResource(R.string.feature_ask),
                stringResource(R.string.feature_ask_body),
                mint,
                Modifier.weight(1f).fillMaxHeight()
            )
            FeatureTile(
                "\uD83D\uDCC5",
                stringResource(R.string.feature_plan),
                stringResource(R.string.feature_plan_body),
                colors.info,
                Modifier.weight(1f).fillMaxHeight()
            )
        }
        TileRow {
            FeatureTile(
                "\uD83E\uDD1D",
                stringResource(R.string.feature_share),
                stringResource(R.string.feature_share_body),
                colors.review,
                Modifier.weight(1f).fillMaxHeight()
            )
            FeatureTile(
                "\uD83D\uDD12",
                stringResource(R.string.feature_private),
                stringResource(R.string.feature_private_body),
                colors.checked,
                Modifier.weight(1f).fillMaxHeight()
            )
        }
    }
}

/** Saved chats as one section that opens and closes, with the count in its header. */
@Composable
private fun SavedChats(
    chats: List<SavedChatSummary>,
    open: Boolean,
    onToggle: () -> Unit,
    onOpenChat: (ChatId) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        AppCard(
            Modifier
                .clickable(role = Role.Button, onClick = onToggle)
                .testTag("saved_toggle")
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.saved_header, chats.size.toString()),
                        style = MaterialTheme.typography.titleMedium
                    )
                    val waiting = chats.count { it.needsCheck }
                    Muted(
                        if (waiting > 0) {
                            stringResource(R.string.saved_header_check, waiting.toString())
                        } else {
                            stringResource(if (open) R.string.saved_header_hide else R.string.saved_header_show)
                        }
                    )
                }
                Text(
                    if (open) "\u25B4" else "\u25BE",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        AnimatedVisibility(open) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                for (chat in chats) SavedChatRow(chat) { onOpenChat(chat.chatId) }
            }
        }
    }
}

/** "Cloud: Gemini" on Home, matching the Assist badge. */
@Composable
private fun CloudPill(name: String) {
    Pill(
        stringResource(R.string.cloud_badge_home, name),
        LocalAppColors.current.review,
        Modifier.padding(end = Spacing.s).testTag("home_cloud_badge")
    )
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
