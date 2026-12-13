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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.DictionaryEntry
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.DisplayRisk
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ValueKind
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.importing.SessionState
import io.github.swastikamondal24.chatsmadeeasier.importing.ViewPrefs
import io.github.swastikamondal24.chatsmadeeasier.ui.HIDDEN_MARK
import io.github.swastikamondal24.chatsmadeeasier.ui.Labels
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.StatRow
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * The masking dictionary (every tag and what it stands for) and privacy
 * insights (counts only). Both are display-only views of LocalDisplay.
 *
 * Building the dictionary walks every message, so it runs off the main thread
 * through produceState: a coroutine tied to the composable that sets a State
 * when done (Python analogy: an asyncio task whose result fills a variable the
 * UI watches). Until then a progress bar shows.
 */

@Composable
private fun rememberDictionary(session: SessionState): State<List<DictionaryEntry>?> =
    produceState<List<DictionaryEntry>?>(null, session.messages, session.display) {
        value = withContext(Dispatchers.Default) {
            session.display.dictionary(session.messages.map { it.sequence to it.maskedText })
        }
    }

@Composable
fun DictionaryScreen(
    session: SessionState,
    view: ViewPrefs,
    onQuery: (String) -> Unit,
    onToggleReveal: (Alias) -> Unit,
    onBack: () -> Unit
) {
    val entries by rememberDictionary(session)
    val kindLabels = ValueKind.entries.associateWith { stringResource(Labels.kind(it)) }
    val query = view.dictionaryQuery.trim()
    val shown = remember(entries, query, kindLabels) {
        val all = entries.orEmpty()
        if (query.isEmpty()) {
            all
        } else {
            all.filter { e ->
                e.alias.value.contains(query, ignoreCase = true) ||
                    kindLabels.getValue(e.kind).contains(query, ignoreCase = true) ||
                    // Hidden values are not searchable: a match would confirm a secret without showing it.
                    (e.risk != DisplayRisk.SECRET && e.value.contains(query, ignoreCase = true))
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = null, onBack = onBack) { OnDeviceBadge() }
        Column(Modifier.padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            ScreenTitle(stringResource(R.string.dictionary_title))
            OutlinedTextField(
                value = view.dictionaryQuery,
                onValueChange = onQuery,
                singleLine = true,
                label = { Text(stringResource(R.string.dictionary_search)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dictionary_search")
            )
            Muted(stringResource(R.string.alias_display_only))
        }
        if (entries == null) {
            LinearProgressIndicator(
                Modifier
                    .fillMaxWidth()
                    .padding(Spacing.screen)
            )
            return@Column
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.m),
            verticalArrangement = Arrangement.spacedBy(Spacing.s)
        ) {
            if (shown.isEmpty()) {
                item(key = "empty") { Muted(stringResource(R.string.dictionary_empty)) }
            }
            items(shown, key = { it.alias.value }) { e ->
                val secret = e.risk == DisplayRisk.SECRET
                val revealed = e.alias in view.revealed
                AppCard(
                    Modifier.clickable(enabled = secret, role = Role.Button) { onToggleReveal(e.alias) }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            e.alias.value,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            pluralStringResource(
                                R.plurals.dictionary_occurrences,
                                e.occurrences,
                                stringResource(Labels.kind(e.kind)),
                                e.occurrences
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (secret && !revealed) {
                        Text(HIDDEN_MARK, style = MaterialTheme.typography.bodyLarge)
                        Muted(stringResource(R.string.alias_show_value))
                    } else {
                        Text(e.value, style = MaterialTheme.typography.bodyLarge)
                        if (secret) Muted(stringResource(R.string.alias_hide_value))
                    }
                }
            }
        }
    }
}

/** Counts only: how much was protected and what the person decided. No values. */
@Composable
fun InsightsScreen(session: SessionState, onDictionary: () -> Unit, onBack: () -> Unit) {
    val entries by rememberDictionary(session)
    val colors = LocalAppColors.current
    val decisions = session.review?.decisions ?: session.decisions
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.insights_kicker), onBack = onBack) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            ScreenTitle(stringResource(R.string.insights_title))
            val list = entries
            if (list == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                val total = list.sumOf { it.occurrences }
                AppCard {
                    Text(
                        total.toString(),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Muted(stringResource(R.string.insights_total))
                    Muted(pluralStringResource(R.plurals.insights_distinct, list.size, list.size))
                }
                val byKind = list.groupBy {
                    it.kind
                }.toList().sortedByDescending { (_, v) -> v.sumOf { it.occurrences } }
                if (byKind.isNotEmpty()) {
                    AppCard {
                        for ((kind, items) in byKind) {
                            StatRow(stringResource(Labels.kind(kind)), items.sumOf { it.occurrences }.toString())
                        }
                    }
                }
            }
            if (decisions != null) {
                AppCard {
                    SectionLabel(stringResource(R.string.insights_review_title))
                    StatRow(stringResource(R.string.insights_masked), decisions.masked.toString())
                    StatRow(stringResource(R.string.insights_excluded), decisions.excluded.toString())
                    StatRow(stringResource(R.string.insights_not_sensitive), decisions.markedNotSensitive.toString())
                    StatRow(stringResource(R.string.insights_confirmed), decisions.confirmedFlags.toString())
                    StatRow(stringResource(R.string.insights_kept), decisions.keptAsIs.toString())
                    val open = session.review?.remaining ?: 0
                    StatRow(
                        stringResource(R.string.insights_open),
                        open.toString(),
                        valueColor = if (open > 0) colors.review else colors.checked
                    )
                }
            }
            Text(
                stringResource(R.string.masking_dictionary),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onDictionary)
                    .padding(vertical = Spacing.m)
            )
        }
    }
}
