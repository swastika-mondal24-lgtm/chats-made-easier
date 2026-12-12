package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportStage
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.TranscriptCandidate
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.parser.DateOrderPreview
import io.github.swastikamondal24.chatsmadeeasier.core.parser.DateSpan
import io.github.swastikamondal24.chatsmadeeasier.importing.ProblemKind
import io.github.swastikamondal24.chatsmadeeasier.importing.Screen
import io.github.swastikamondal24.chatsmadeeasier.ui.Labels
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Import progress. The total is unknown while streaming, so the bar is
 * indeterminate and the screen shows the stage and a line count, never an ETA.
 */
@Composable
fun ProgressScreen(state: Screen.Importing, onCancel: () -> Unit) {
    val stages = listOf(
        R.string.stage_opening to setOf(ImportStage.OPENING, ImportStage.ARCHIVE, ImportStage.DECODING),
        R.string.stage_reading to setOf(ImportStage.PARSING),
        R.string.stage_masking to setOf(ImportStage.MASKING),
        R.string.stage_checking to setOf(ImportStage.VERIFYING)
    )
    val current = stages.indexOfFirst { state.stage in it.second }.coerceAtLeast(0)
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.import_kicker), onBack = null) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            TitleBlock(null, stringResource(R.string.import_title), stringResource(R.string.import_body))
            AppCard {
                Text(
                    stringResource(stages[current].first),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.count > 0) {
                    Muted(pluralStringResource(R.plurals.import_lines, state.count, state.count))
                }
            }
            AppCard {
                stages.forEachIndexed { i, (label, _) ->
                    val status = when {
                        i < current -> R.string.stage_done
                        i == current -> R.string.stage_active
                        else -> R.string.stage_next
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(label),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            stringResource(status),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (i <=
                                current
                            ) {
                                LocalAppColors.current.checked
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
        Column(Modifier.padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            SecondaryButton(
                stringResource(if (state.cancelling) R.string.cancelling else R.string.cancel_import),
                onCancel,
                enabled = !state.cancelling,
                modifier = Modifier.testTag("cancel_import")
            )
            Muted(stringResource(R.string.nothing_saved), Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

private val dateFormat: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

private fun LocalDateTime.short(): String = format(dateFormat)

@Composable
fun DateOrderScreen(preview: DateOrderPreview, onAnswer: (DateOrder) -> Unit, onCancel: () -> Unit) {
    QuestionFrame(stringResource(R.string.date_order_title), stringResource(R.string.date_order_body), onCancel) {
        DateChoice(stringResource(R.string.date_order_day_first), preview.dayFirst) { onAnswer(DateOrder.DAY_FIRST) }
        DateChoice(stringResource(R.string.date_order_month_first), preview.monthFirst) {
            onAnswer(DateOrder.MONTH_FIRST)
        }
    }
}

@Composable
private fun DateChoice(label: String, span: DateSpan?, onClick: () -> Unit) {
    if (span == null) return
    AppCard(elevated = true) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Muted(stringResource(R.string.date_order_range, span.first.short(), span.last.short()))
        PrimaryButton(label, onClick)
    }
}

@Composable
fun TranscriptScreen(candidates: List<TranscriptCandidate>, onChoose: (String) -> Unit, onCancel: () -> Unit) {
    QuestionFrame(stringResource(R.string.transcript_title), stringResource(R.string.transcript_body), onCancel) {
        for (c in candidates) {
            AppCard(elevated = true) {
                Text(
                    pluralStringResource(R.plurals.transcript_messages, c.recognisedMessages, c.recognisedMessages),
                    style = MaterialTheme.typography.titleMedium
                )
                val first = c.firstMessageAt
                val last = c.lastMessageAt
                Muted(
                    if (first != null && last != null) {
                        stringResource(R.string.date_order_range, first.short(), last.short())
                    } else {
                        stringResource(R.string.unknown_dates)
                    }
                )
                PrimaryButton(stringResource(R.string.open_export), { onChoose(c.id) })
            }
        }
    }
}

@Composable
private fun QuestionFrame(title: String, body: String, onCancel: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.question_kicker), onBack = onCancel) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            TitleBlock(null, title, body)
            content()
            Spacer(Modifier.height(Spacing.section))
        }
    }
}

@Composable
fun ProblemScreen(problem: ProblemKind, onOpenAnother: () -> Unit, onHome: () -> Unit) {
    val (title, body) = Labels.problem(problem)
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = null, onBack = onHome)
        Box(
            Modifier
                .weight(1f)
                .padding(horizontal = Spacing.screen)
        ) {
            TitleBlock(null, stringResource(title), stringResource(body))
        }
        Column(Modifier.padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            PrimaryButton(stringResource(R.string.open_another), onOpenAnother)
            SecondaryButton(stringResource(R.string.back_home), onHome)
        }
    }
}
