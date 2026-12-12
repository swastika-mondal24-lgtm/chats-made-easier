package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.DisplayRisk
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.LocalDisplay
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MaskedMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import io.github.swastikamondal24.chatsmadeeasier.importing.SessionState
import io.github.swastikamondal24.chatsmadeeasier.importing.ViewMode
import io.github.swastikamondal24.chatsmadeeasier.importing.ViewPrefs
import io.github.swastikamondal24.chatsmadeeasier.ui.HIDDEN_MARK
import io.github.swastikamondal24.chatsmadeeasier.ui.Labels
import io.github.swastikamondal24.chatsmadeeasier.ui.TextColors
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Pill
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.lookup
import io.github.swastikamondal24.chatsmadeeasier.ui.maskedText
import io.github.swastikamondal24.chatsmadeeasier.ui.originalText
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/*
 * The temporary conversation view. Three display modes over the same data:
 *  - Original: what the person sent, for reading. Secret-looking parts stay
 *    dotted until tapped. Never used by anything but this screen.
 *  - Masked: exactly what analysis may read. Tags are tappable.
 *  - Compare: both, one above the other, per message.
 *
 * A LazyColumn only composes the rows on screen (like a RecyclerView or a
 * virtualised list), so a 50k-message chat scrolls without building 50k rows.
 * Each row has a stable key (the message sequence), so Compose can keep scroll
 * position and reuse rows when the list changes after a review action.
 */

/** One row of the list: a date header or a message. */
@Immutable
private sealed interface ListRow {
    val key: String

    /**
     * Keyed by the first message under it, not by the date: exports can go back
     * in time (phone clock changes), so one date may head two groups, and
     * LazyColumn crashes on duplicate keys.
     */
    class Day(val date: LocalDate, firstSequence: Long) : ListRow {
        override val key = "d$firstSequence"
    }

    class Message(val message: MaskedMessage) : ListRow {
        override val key = "m" + message.sequence
    }
}

private fun rowsOf(messages: List<MaskedMessage>): List<ListRow> {
    val rows = ArrayList<ListRow>(messages.size + messages.size / 20 + 1)
    var day: LocalDate? = null
    for (m in messages) {
        val d = m.dateTime.toLocalDate()
        if (d != day) {
            rows += ListRow.Day(d, m.sequence)
            day = d
        }
        rows += ListRow.Message(m)
    }
    return rows
}

@Composable
fun ConversationScreen(
    session: SessionState,
    view: ViewPrefs,
    onMode: (ViewMode) -> Unit,
    onRevealAll: (Boolean) -> Unit,
    onAlias: (Alias?) -> Unit,
    onToggleReveal: (Alias) -> Unit,
    onUncover: (Long) -> Unit,
    onReview: () -> Unit,
    onDictionary: () -> Unit,
    onBack: () -> Unit,
    /** Step 9b: set when this import goes to a saved chat. */
    onSave: (() -> Unit)? = null,
    /** Step 11: statistics and search, offered once the checks are complete. */
    onStatistics: () -> Unit = {},
    onSearch: () -> Unit = {},
    /** Step 13: Assist (the on-device model); null hides it (no model support in this build). */
    onAssist: (() -> Unit)? = null,
    /** Step 11: scroll to this message (a search result), then call [onFocusShown]. */
    focus: Long? = null,
    onFocusShown: () -> Unit = {}
) {
    val rows = remember(session.messages) { rowsOf(session.messages) }
    val count = session.messages.size
    val textColors = rememberTextColors()
    val dayFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val timeFormat = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    // Without originals, Original and Compare would only repeat the masked text.
    val mode = if (session.display.originalsAvailable) view.mode else ViewMode.MASKED

    val listState = rememberLazyListState()
    // After a search result: scroll to it. Index = header, the "on this phone"
    // card in Original view, then the rows (date headers included).
    LaunchedEffect(focus, rows) {
        val target = focus ?: return@LaunchedEffect
        val row = rows.indexOfFirst { it is ListRow.Message && it.message.sequence == target }
        if (row >= 0) listState.scrollToItem(row + 1 + if (mode == ViewMode.ORIGINAL) 1 else 0)
        onFocusShown()
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            kicker = stringResource(
                R.string.conversation_kicker_temporary,
                pluralStringResource(R.plurals.conversation_count, count, count)
            ),
            onBack = onBack
        ) {
            if (onSave != null && session.verified) {
                QuietButton(stringResource(R.string.save_chat), onSave, Modifier.testTag("open_save"))
            } else {
                OnDeviceBadge()
            }
        }
        // Only the view controls stay pinned; the title, status and explanation
        // scroll away with the messages. On a small screen (or with large
        // text) a pinned header left room for one line of messages (found by
        // ImportFlowTest on the CI emulators).
        Column(Modifier.padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            if (session.display.originalsAvailable) ModePicker(mode, onMode)
            if (mode != ViewMode.ORIGINAL) {
                QuietButton(
                    stringResource(if (view.revealAll) R.string.hide_all else R.string.reveal_all),
                    { onRevealAll(!view.revealAll) },
                    Modifier
                        .align(Alignment.End)
                        .testTag("reveal_all")
                )
            }
        }
        LazyColumn(
            Modifier
                .weight(1f)
                .testTag("messages"),
            state = listState,
            contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.m),
            verticalArrangement = Arrangement.spacedBy(Spacing.s)
        ) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    ScreenTitle(stringResource(R.string.conversation_title))
                    StatusBanner(session, onReview, onDictionary)
                    if (session.verified) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                            QuietButton(stringResource(R.string.search_open), onSearch, Modifier.testTag("open_search"))
                            QuietButton(
                                stringResource(R.string.open_stats),
                                onStatistics,
                                Modifier.testTag("open_stats")
                            )
                            if (onAssist != null) {
                                QuietButton(
                                    stringResource(R.string.assist_open),
                                    onAssist,
                                    Modifier.testTag("open_assist")
                                )
                            }
                        }
                    }
                    if (!session.display.originalsAvailable) Muted(stringResource(R.string.original_unavailable))
                    if (mode != ViewMode.ORIGINAL) Muted(stringResource(R.string.masked_note))
                }
            }
            if (mode == ViewMode.ORIGINAL) {
                item(key = "local_only") {
                    AppCard(accent = LocalAppColors.current.info) {
                        Text(
                            stringResource(R.string.local_only_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = LocalAppColors.current.info
                        )
                        Muted(stringResource(R.string.local_only_body))
                    }
                }
            }
            items(rows, key = { it.key }, contentType = { if (it is ListRow.Day) 0 else 1 }) { row ->
                when (row) {
                    is ListRow.Day -> DayHeader(dayFormat.format(row.date))

                    is ListRow.Message -> MessageRow(
                        row.message,
                        session,
                        view,
                        mode,
                        textColors,
                        timeFormat,
                        onAlias,
                        onUncover
                    )
                }
            }
        }
    }

    val inspecting = view.inspecting
    if (inspecting != null) {
        AliasDialog(inspecting, session.display, inspecting in view.revealed, onToggleReveal) { onAlias(null) }
    }
}

@Composable
private fun StatusBanner(session: SessionState, onReview: () -> Unit, onDictionary: () -> Unit) {
    val colors = LocalAppColors.current
    val open = session.review?.remaining ?: 0
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (session.verified) {
            Pill(stringResource(R.string.status_checked), colors.checked, Modifier.testTag("status_checked"))
        } else {
            Pill(pluralStringResource(R.plurals.status_open, open, open), colors.review)
        }
        Box(Modifier.weight(1f))
        if (!session.verified && open > 0) {
            QuietButton(stringResource(R.string.review_remaining_button), onReview)
        } else {
            QuietButton(stringResource(R.string.masking_dictionary), onDictionary)
        }
    }
}

/** Three-way switch. Built from selectable rows so TalkBack reads it as a group of tabs. */
@Composable
private fun ModePicker(mode: ViewMode, onMode: (ViewMode) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, shape)
            .padding(Spacing.xs)
            .selectableGroup()
    ) {
        for ((m, label) in listOf(
            ViewMode.ORIGINAL to R.string.mode_original,
            ViewMode.MASKED to R.string.mode_masked,
            ViewMode.COMPARE to R.string.mode_compare
        )) {
            val selected = m == mode
            val scheme = MaterialTheme.colorScheme
            val textColor = if (selected) scheme.primary else scheme.onSurfaceVariant
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .background(
                        if (selected) LocalAppColors.current.elevated else MaterialTheme.colorScheme.surface,
                        shape
                    )
                    .selectable(selected = selected, role = Role.Tab, onClick = { onMode(m) })
                    .testTag("mode_" + m.name.lowercase()),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.labelLarge,
                    color = textColor
                )
            }
        }
    }
}

@Composable
private fun DayHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.s)
            .semantics { heading() }
    )
}

@Composable
private fun MessageRow(
    m: MaskedMessage,
    session: SessionState,
    view: ViewPrefs,
    mode: ViewMode,
    textColors: TextColors,
    timeFormat: DateTimeFormatter,
    onAlias: (Alias?) -> Unit,
    onUncover: (Long) -> Unit
) {
    val display = session.display
    val excluded = m.sequence in session.excluded
    val sender = m.senderAlias
    AppCard(elevated = !excluded) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val name = when {
                sender == null -> stringResource(R.string.system_sender)

                // The original view shows real names; the masked view shows the tag.
                mode == ViewMode.ORIGINAL -> display.reveal(sender)?.value ?: sender.value

                view.revealAll -> display.reveal(sender)?.value ?: sender.value

                else -> sender.value
            }
            Text(
                name,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            Text(
                timeFormat.format(m.dateTime),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        when (m.kind) {
            MessageKind.MEDIA_OMITTED -> Muted(stringResource(R.string.media_omitted))

            MessageKind.DELETED -> Muted(stringResource(R.string.message_deleted))

            else -> when (mode) {
                ViewMode.ORIGINAL -> OriginalBody(m, display, view, textColors, onUncover)

                ViewMode.MASKED -> MaskedBody(m, display, view, textColors, onAlias)

                ViewMode.COMPARE -> {
                    SectionLabel(stringResource(R.string.compare_original))
                    OriginalBody(m, display, view, textColors, onUncover)
                    SectionLabel(stringResource(R.string.compare_masked))
                    MaskedBody(m, display, view, textColors, onAlias)
                }
            }
        }
        if (excluded) Pill(stringResource(R.string.excluded_label), LocalAppColors.current.blocked)
    }
}

@Composable
private fun OriginalBody(
    m: MaskedMessage,
    display: LocalDisplay,
    view: ViewPrefs,
    colors: TextColors,
    onUncover: (Long) -> Unit
) {
    val original = display.original(m.sequence)
    if (original == null) {
        MaskedBody(m, display, view, colors) {}
        return
    }
    val uncovered = m.sequence in view.uncovered
    if (original.containsUnmaskedSecret && !uncovered) {
        Muted(stringResource(R.string.covered_message))
        QuietButton(stringResource(R.string.review_show), { onUncover(m.sequence) })
    } else {
        Text(originalText(original, uncovered, colors), style = MaterialTheme.typography.bodyLarge)
        if (original.secretRanges.isNotEmpty() && !uncovered) {
            QuietButton(stringResource(R.string.review_show), { onUncover(m.sequence) })
        }
    }
}

@Composable
private fun MaskedBody(
    m: MaskedMessage,
    display: LocalDisplay,
    view: ViewPrefs,
    colors: TextColors,
    onAlias: (Alias) -> Unit
) {
    val text = remember(m.maskedText, view.revealAll, view.revealed) {
        maskedText(m.maskedText, display::lookup, view.revealAll, view.revealed, colors, onAlias)
    }
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

/** What a tag stands for. Showing a value is display only and never changes analysis. */
@Composable
private fun AliasDialog(
    alias: Alias,
    display: LocalDisplay,
    revealed: Boolean,
    onToggle: (Alias) -> Unit,
    onDismiss: () -> Unit
) {
    val value = display.reveal(alias)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(alias.value) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (value == null) {
                    Muted(stringResource(R.string.alias_unknown))
                } else {
                    SectionLabel(stringResource(Labels.kind(value.kind)))
                    val secret = value.risk == DisplayRisk.SECRET
                    if (secret && !revealed) {
                        Text(HIDDEN_MARK, style = MaterialTheme.typography.titleMedium)
                        Muted(stringResource(R.string.alias_detail_secret))
                    } else {
                        Text(
                            value.value,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.testTag("alias_value")
                        )
                    }
                    Muted(stringResource(R.string.alias_display_only))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = {
            if (value != null && value.risk == DisplayRisk.SECRET) {
                TextButton(onClick = { onToggle(alias) }) {
                    Text(stringResource(if (revealed) R.string.alias_hide_value else R.string.alias_show_value))
                }
            }
        }
    )
}
