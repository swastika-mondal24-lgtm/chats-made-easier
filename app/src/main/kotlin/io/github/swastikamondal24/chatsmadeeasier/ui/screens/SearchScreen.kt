package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.FindFilter
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Period
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.importing.FindView
import io.github.swastikamondal24.chatsmadeeasier.importing.ViewPrefs
import io.github.swastikamondal24.chatsmadeeasier.ui.ShownValue
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What the search screen can do, grouped so the screen's parameter list stays short. */
class FindActions(
    val onQuery: (String) -> Unit = {},
    val onRun: () -> Unit = {},
    val onFilter: (FindFilter) -> Unit = {},
    val onSender: (Alias?) -> Unit = {},
    val onPeriod: (Period) -> Unit = {},
    val onMe: (Alias?) -> Unit = {},
    val onOpenResult: (Long) -> Unit = {},
    val onBack: () -> Unit = {}
)

/**
 * Step 11: search one chat (temporary or saved) by words, "exact phrases",
 * member names, sender, period, and kind (links, media, questions, amounts,
 * dates, mentions of you). Only the text field is pinned; the filters scroll
 * with the results so a small screen still has room for them.
 */
@Composable
fun SearchScreen(find: FindView, view: ViewPrefs, actions: FindActions) {
    val textColors = rememberTextColors()
    val dayFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val timeFormat = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    val names = find.names
    // Step 13c: names of people mentioned and links show over their tags too.
    val values = find.values
    val lookup: (Alias) -> ShownValue? = { alias -> ShownValue(values[alias], secret = false) }
    val name: (Alias) -> String = { names[it] ?: it.value }

    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.search_kicker), onBack = actions.onBack) { OnDeviceBadge() }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.screen),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = find.query,
                onValueChange = actions.onQuery,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { actions.onRun() }),
                modifier = Modifier
                    .weight(1f)
                    .testTag("search_field")
            )
            QuietButton(stringResource(R.string.search_run), actions.onRun, Modifier.testTag("run_search"))
        }
        LazyColumn(
            Modifier
                .weight(1f)
                .testTag("search_results"),
            contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.m),
            verticalArrangement = Arrangement.spacedBy(Spacing.s)
        ) {
            item(key = "filters") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Muted(stringResource(R.string.search_note))
                    SectionLabel(stringResource(R.string.search_show))
                    ChipRow(FindFilter.entries, find.filter, { filterLabel(it) }, actions.onFilter, "filter_")
                    SectionLabel(stringResource(R.string.search_when))
                    ChipRow(Period.entries, find.period, { periodLabel(it) }, actions.onPeriod, "period_")
                    if (find.members.size > 1) {
                        SectionLabel(stringResource(R.string.search_from))
                        ChipRow(
                            listOf<Alias?>(null) + find.members,
                            find.sender,
                            { it?.let(name) ?: stringResource(R.string.search_anyone) },
                            actions.onSender,
                            "sender_"
                        )
                    }
                    if (find.filter == FindFilter.MENTIONS) {
                        MePicker(find.members, find.me, name, actions.onMe)
                    }
                }
            }
            val results = find.results
            when {
                find.loading -> item(key = "searching") { LinearProgressIndicator(Modifier.fillMaxWidth()) }

                find.failed -> item(key = "search_failed") { Muted(stringResource(R.string.search_failed)) }

                !find.ready || results == null -> item(key = "start") { Muted(stringResource(R.string.search_start)) }

                results.isEmpty() -> item(key = "no_results") { Muted(stringResource(R.string.search_none)) }

                else -> {
                    item(key = "result_count") {
                        Muted(
                            if (find.total > results.size) {
                                stringResource(R.string.search_count_capped, results.size, find.total)
                            } else {
                                pluralStringResource(R.plurals.search_count, find.total, find.total)
                            }
                        )
                        if (find.filter == FindFilter.MEDIA) Muted(stringResource(R.string.found_media_note))
                    }
                    items(results, key = { "r${it.sequence}" }) { m ->
                        Column(
                            Modifier
                                .clickable(role = Role.Button) { actions.onOpenResult(m.sequence) }
                                .testTag("search_result"),
                            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                        ) {
                            DayLine(dayFormat.format(m.dateTime))
                            SavedMessageCard(m, names, view, lookup, textColors, timeFormat) {}
                        }
                    }
                }
            }
        }
    }
}

/** "Which one is you?": one chip per member, plus "Not me" to forget the choice. */
@Composable
internal fun MePicker(members: List<Alias>, me: Alias?, name: (Alias) -> String, onMe: (Alias?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        SectionLabel(stringResource(R.string.me_question))
        ChipRow<Alias?>(members, me, { it?.let(name).orEmpty() }, { onMe(if (it == me) null else it) }, "me_")
        Muted(stringResource(R.string.me_note))
    }
}

/**
 * One row of choices that scrolls sideways, with one selected. FilterChip is
 * Material's toggle chip; TalkBack reads it as selected or not.
 */
@Composable
internal fun <T> ChipRow(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    tagPrefix: String
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        options.forEachIndexed { i, option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(label(option)) },
                modifier = Modifier.testTag(tagPrefix + ((option as? Enum<*>)?.name?.lowercase() ?: i.toString()))
            )
        }
    }
}

@Composable
internal fun filterLabel(filter: FindFilter): String = stringResource(
    when (filter) {
        FindFilter.ALL -> R.string.find_all
        FindFilter.LINKS -> R.string.find_links
        FindFilter.MEDIA -> R.string.find_media
        FindFilter.QUESTIONS -> R.string.find_questions
        FindFilter.MONEY -> R.string.find_money
        FindFilter.DATES -> R.string.find_dates
        FindFilter.MENTIONS -> R.string.find_mentions
    }
)

@Composable
internal fun periodLabel(period: Period): String = stringResource(
    when (period) {
        Period.ALL -> R.string.period_all
        Period.MONTH -> R.string.period_month
        Period.WEEK -> R.string.period_week
        Period.DAY -> R.string.period_day
    }
)
