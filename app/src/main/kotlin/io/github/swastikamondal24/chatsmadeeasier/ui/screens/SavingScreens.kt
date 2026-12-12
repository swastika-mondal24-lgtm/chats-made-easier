package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import io.github.swastikamondal24.chatsmadeeasier.importing.Destination
import io.github.swastikamondal24.chatsmadeeasier.importing.SavePlan
import io.github.swastikamondal24.chatsmadeeasier.importing.SaveView
import io.github.swastikamondal24.chatsmadeeasier.importing.SavedChatView
import io.github.swastikamondal24.chatsmadeeasier.importing.SavedMessage
import io.github.swastikamondal24.chatsmadeeasier.importing.SearchView
import io.github.swastikamondal24.chatsmadeeasier.importing.ShelfView
import io.github.swastikamondal24.chatsmadeeasier.importing.ViewPrefs
import io.github.swastikamondal24.chatsmadeeasier.ui.Labels
import io.github.swastikamondal24.chatsmadeeasier.ui.ShownValue
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Pill
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.maskedText
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/*
 * Step 9b screens: where an import goes, the save step, and a saved chat.
 * All state comes from the view model; these functions only draw it and
 * report taps.
 */

/** Asked before the export is read: a saved chat's people must keep their tags. */
@Composable
fun DestinationScreen(shelf: ShelfView, busy: Boolean, onChoose: (Destination) -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.import_kicker), onBack = onCancel) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.m)
        ) {
            TitleBlock(null, stringResource(R.string.destination_title), stringResource(R.string.destination_body))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            when (shelf) {
                is ShelfView.Problem -> AppCard(accent = LocalAppColors.current.blocked) {
                    Text(stringResource(R.string.destination_unavailable), style = MaterialTheme.typography.titleSmall)
                    Muted(stringResource(Labels.shelfProblem(shelf.problem)))
                }

                else -> {
                    Choice(
                        stringResource(R.string.destination_new),
                        stringResource(R.string.destination_new_body),
                        "destination_new",
                        enabled = !busy
                    ) { onChoose(Destination.NewChat) }
                    if (shelf is ShelfView.Ready) {
                        for (chat in shelf.chats) {
                            Choice(
                                stringResource(R.string.destination_add, chat.title),
                                stringResource(R.string.destination_add_body),
                                "destination_add",
                                enabled = !busy
                            ) { onChoose(Destination.Existing(chat.chatId)) }
                        }
                    }
                }
            }
            Choice(
                stringResource(R.string.destination_look),
                stringResource(R.string.destination_look_body),
                "destination_look",
                enabled = !busy
            ) { onChoose(Destination.JustLook) }
        }
        QuietButton(
            stringResource(R.string.cancel),
            onCancel,
            Modifier
                .align(Alignment.CenterHorizontally)
                .padding(Spacing.s)
        )
    }
}

@Composable
private fun Choice(title: String, body: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    AppCard(
        Modifier
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag),
        elevated = true
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Muted(body)
    }
}

/** Says exactly what saving will do, then saves. Nothing is written before the person taps. */
@Composable
fun SaveScreen(
    save: SaveView,
    busy: Boolean,
    onSave: () -> Unit,
    onReplace: () -> Unit,
    onSeparate: () -> Unit,
    onOpenSaved: () -> Unit,
    onBack: () -> Unit
) {
    var confirmReplace by remember { mutableStateOf(false) }
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.save_kicker), onBack = onBack) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            ScreenTitle(stringResource(R.string.save_chat))
            val plan = save.plan
            AppCard(accent = if (save.failure != null) colors.blocked else colors.checked) {
                when {
                    save.failure != null -> Text(
                        stringResource(Labels.saveFailure(save.failure)),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.blocked
                    )

                    plan == null -> {
                        Muted(stringResource(R.string.save_working))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }

                    plan is SavePlan.New -> PlanTitle(
                        pluralStringResource(R.plurals.save_new, plan.messages, plan.messages)
                    )

                    plan is SavePlan.Append -> {
                        PlanTitle(pluralStringResource(R.plurals.save_append, plan.newMessages, plan.newMessages))
                        Muted(pluralStringResource(R.plurals.save_already, plan.alreadySaved, plan.alreadySaved))
                    }

                    plan is SavePlan.NothingNew -> PlanTitle(stringResource(R.string.save_nothing_new))

                    plan == SavePlan.AlreadySaved -> PlanTitle(stringResource(R.string.save_already_imported))

                    plan == SavePlan.NeedsChoice -> {
                        PlanTitle(stringResource(R.string.save_needs_choice_title))
                        Muted(stringResource(R.string.save_needs_choice_body))
                    }
                }
            }
            Muted(stringResource(R.string.save_masked_only))
            if (save.names > 0) Muted(pluralStringResource(R.plurals.save_names, save.names, save.names))
            if (save.leftOut > 0) Muted(pluralStringResource(R.plurals.save_left_out, save.leftOut, save.leftOut))
        }
        Column(Modifier.padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            when (save.plan) {
                is SavePlan.New, is SavePlan.Append -> if (save.failure == null) {
                    PrimaryButton(
                        stringResource(R.string.save_chat),
                        onSave,
                        Modifier.testTag("save_chat"),
                        enabled = !busy
                    )
                }

                is SavePlan.NothingNew, SavePlan.AlreadySaved ->
                    PrimaryButton(stringResource(R.string.save_open_saved), onOpenSaved, enabled = !busy)

                SavePlan.NeedsChoice -> {
                    SecondaryButton(stringResource(R.string.save_separate), onSeparate, enabled = !busy)
                    Muted(stringResource(R.string.save_separate_note))
                    SecondaryButton(
                        stringResource(R.string.save_replace),
                        { confirmReplace = true },
                        enabled = !busy,
                        destructive = true
                    )
                }

                null -> Unit
            }
        }
    }
    if (confirmReplace) {
        AlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text(stringResource(R.string.save_replace_title)) },
            text = { Text(stringResource(R.string.save_replace_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReplace = false
                    onReplace()
                }) { Text(stringResource(R.string.save_replace), color = colors.blocked) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReplace = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun PlanTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("save_plan"))
}

/**
 * One saved chat: masked text from encrypted storage, read 500 messages at a
 * time as the list scrolls. Member names (saved by the person's choice) show
 * who wrote what; other tags have no stored value.
 */
@Composable
fun SavedChatScreen(
    saved: SavedChatView,
    view: ViewPrefs,
    onRevealAll: (Boolean) -> Unit,
    onAlias: (Alias?) -> Unit,
    onLoadMore: () -> Unit,
    onAddExport: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    // Step 11
    onStatistics: () -> Unit = {},
    search: SearchActions = SearchActions()
) {
    val textColors = rememberTextColors()
    val dayFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val timeFormat = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    val listState = rememberLazyListState()
    var confirmDelete by remember { mutableStateOf(false) }
    val names = saved.names
    val lookup: (Alias) -> ShownValue? = { alias -> ShownValue(names[alias], secret = false) }
    val searching = saved.search
    // Load the next page when the last rows come into view (not while searching).
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 20
        }
    }
    LaunchedEffect(nearEnd, saved.messages.size, searching == null) {
        if (nearEnd && searching == null) onLoadMore()
    }
    // After opening a search result: scroll to it once it is loaded.
    LaunchedEffect(saved.focus, saved.messages.size) {
        val focus = saved.focus ?: return@LaunchedEffect
        val index = listIndexOf(saved.messages, focus) ?: return@LaunchedEffect
        listState.scrollToItem(index + if (saved.startSequence > 0) 2 else 1)
        search.onFocusShown()
    }
    val title = saved.title.ifBlank { names.values.joinToString(", ") }

    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.saved_kicker), onBack = onBack) { OnDeviceBadge() }
        // Pinned: only the controls. Title and notes scroll with the messages,
        // so a small screen still shows messages (see ConversationScreen).
        if (searching != null) {
            SearchBar(searching, search)
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.screen),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                QuietButton(stringResource(R.string.search_open), search.onOpen, Modifier.testTag("open_search"))
                QuietButton(stringResource(R.string.open_stats), onStatistics, Modifier.testTag("open_stats"))
                Row(Modifier.weight(1f)) {}
                if (names.isNotEmpty()) {
                    QuietButton(
                        stringResource(if (view.revealAll) R.string.hide_all else R.string.show_names),
                        { onRevealAll(!view.revealAll) },
                        Modifier.testTag("reveal_all")
                    )
                }
            }
        }
        LazyColumn(
            Modifier
                .weight(1f)
                .testTag("saved_messages"),
            state = listState,
            contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.m),
            verticalArrangement = Arrangement.spacedBy(Spacing.s)
        ) {
            if (searching != null) {
                searchResults(
                    searching,
                    names,
                    view,
                    lookup,
                    textColors,
                    dayFormat,
                    timeFormat,
                    onAlias,
                    search.onOpenResult
                )
                return@LazyColumn
            }
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    ScreenTitle(title)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (saved.total > 0) {
                            Muted(
                                pluralStringResource(R.plurals.conversation_count, saved.total, saved.total),
                                Modifier.weight(1f)
                            )
                        } else {
                            Row(Modifier.weight(1f)) {}
                        }
                        if (saved.needsCheck) {
                            Pill(
                                stringResource(R.string.saved_check_again),
                                LocalAppColors.current.review
                            )
                        }
                    }
                    Muted(
                        stringResource(if (names.isEmpty()) R.string.saved_masked_note else R.string.saved_names_note)
                    )
                }
            }
            if (saved.startSequence > 0) {
                item(key = "from_result") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Muted(stringResource(R.string.saved_from_result), Modifier.weight(1f))
                        QuietButton(
                            stringResource(R.string.saved_back_to_start),
                            search.onFromStart,
                            Modifier.testTag("from_start")
                        )
                    }
                }
            }
            itemsWithDays(saved.messages) { row ->
                when (row) {
                    is SavedRow.Day -> DayLine(dayFormat.format(row.date))

                    is SavedRow.Message -> SavedMessageCard(
                        row.message,
                        names,
                        view,
                        lookup,
                        textColors,
                        timeFormat,
                        onAlias
                    )
                }
            }
            if (saved.loading) item(key = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (saved.failed) item(key = "failed") { Muted(stringResource(R.string.saved_load_failed)) }
            if (saved.endReached) {
                item(key = "actions") {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        SecondaryButton(
                            stringResource(R.string.saved_add_export),
                            onAddExport,
                            Modifier.testTag("add_export")
                        )
                        SecondaryButton(
                            stringResource(R.string.saved_delete),
                            { confirmDelete = true },
                            Modifier.testTag("delete_saved"),
                            destructive = true
                        )
                    }
                }
            }
        }
    }

    val inspecting = view.inspecting
    if (inspecting != null) {
        AlertDialog(
            onDismissRequest = { onAlias(null) },
            title = { Text(inspecting.value) },
            text = {
                val name = names[inspecting]
                if (name != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Text(name, style = MaterialTheme.typography.titleMedium)
                        Muted(stringResource(R.string.saved_names_note))
                    }
                } else {
                    Muted(stringResource(R.string.alias_not_saved))
                }
            },
            confirmButton = { TextButton(onClick = { onAlias(null) }) { Text(stringResource(R.string.close)) } }
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.saved_delete_title)) },
            text = { Text(stringResource(R.string.saved_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text(stringResource(R.string.saved_delete_confirm), color = LocalAppColors.current.blocked) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

private sealed interface SavedRow {
    class Day(val date: java.time.LocalDate) : SavedRow

    class Message(val message: SavedMessage) : SavedRow
}

/** Messages with a date header before each new day, keyed by sequence (see ConversationScreen). */
private fun androidx.compose.foundation.lazy.LazyListScope.itemsWithDays(
    messages: List<SavedMessage>,
    content: @Composable (SavedRow) -> Unit
) {
    val rows = ArrayList<Pair<String, SavedRow>>(messages.size + messages.size / 20 + 1)
    var day: java.time.LocalDate? = null
    for (m in messages) {
        val d = m.dateTime.toLocalDate()
        if (d != day) {
            rows += "d${m.sequence}" to SavedRow.Day(d)
            day = d
        }
        rows += "m${m.sequence}" to SavedRow.Message(m)
    }
    items(rows, key = { it.first }, contentType = { if (it.second is SavedRow.Day) 0 else 1 }) { content(it.second) }
}

@Composable
private fun SavedMessageCard(
    m: SavedMessage,
    names: Map<Alias, String>,
    view: ViewPrefs,
    lookup: (Alias) -> ShownValue?,
    colors: io.github.swastikamondal24.chatsmadeeasier.ui.TextColors,
    timeFormat: DateTimeFormatter,
    onAlias: (Alias?) -> Unit
) {
    val sender = m.senderAlias
    AppCard(elevated = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    sender == null -> stringResource(R.string.system_sender)
                    else -> names[sender] ?: sender.value
                },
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

            else -> {
                val text = remember(m.maskedText, view.revealAll, names) {
                    maskedText(m.maskedText, lookup, view.revealAll, emptySet(), colors) { onAlias(it) }
                }
                Text(text, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Step 11: what the saved chat screen's search can do, grouped to keep the screen's parameter list short. */
class SearchActions(
    val onOpen: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onQuery: (String) -> Unit = {},
    val onRun: () -> Unit = {},
    val onOpenResult: (Long) -> Unit = {},
    val onFromStart: () -> Unit = {},
    val onFocusShown: () -> Unit = {}
)

@Composable
private fun SearchBar(search: SearchView, actions: SearchActions) {
    Column(Modifier.padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        OutlinedTextField(
            value = search.query,
            onValueChange = actions.onQuery,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.search_hint)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { actions.onRun() }),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search_field")
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Muted(stringResource(R.string.search_note), Modifier.weight(1f))
            QuietButton(stringResource(R.string.search_open), actions.onRun, Modifier.testTag("run_search"))
            QuietButton(stringResource(R.string.search_close), actions.onClose, Modifier.testTag("close_search"))
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.searchResults(
    search: SearchView,
    names: Map<Alias, String>,
    view: ViewPrefs,
    lookup: (Alias) -> ShownValue?,
    colors: io.github.swastikamondal24.chatsmadeeasier.ui.TextColors,
    dayFormat: DateTimeFormatter,
    timeFormat: DateTimeFormatter,
    onAlias: (Alias?) -> Unit,
    onOpenResult: (Long) -> Unit
) {
    val results = search.results
    when {
        search.loading -> item(key = "searching") { LinearProgressIndicator(Modifier.fillMaxWidth()) }

        search.failed -> item(key = "search_failed") { Muted(stringResource(R.string.search_failed)) }

        results == null -> Unit

        results.isEmpty() -> item(key = "no_results") { Muted(stringResource(R.string.search_none)) }

        else -> {
            item(key = "result_count") {
                Muted(pluralStringResource(R.plurals.search_count, results.size, results.size))
            }
            items(results, key = { "r${it.sequence}" }) { m ->
                Column(
                    Modifier
                        .clickable(role = Role.Button) { onOpenResult(m.sequence) }
                        .testTag("search_result"),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    DayLine(dayFormat.format(m.dateTime))
                    SavedMessageCard(m, names, view, lookup, colors, timeFormat, onAlias)
                }
            }
        }
    }
}

@Composable
private fun DayLine(text: String) {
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

/** Position of a message in [itemsWithDays]' rows (date headers included). */
private fun listIndexOf(messages: List<SavedMessage>, sequence: Long): Int? {
    var index = 0
    var day: java.time.LocalDate? = null
    for (m in messages) {
        val d = m.dateTime.toLocalDate()
        if (d != day) {
            index++
            day = d
        }
        if (m.sequence == sequence) return index
        index++
    }
    return null
}
