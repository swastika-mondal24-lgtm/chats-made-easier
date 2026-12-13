package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Period
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Names
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.importing.AssistModel
import io.github.swastikamondal24.chatsmadeeasier.importing.AssistTab
import io.github.swastikamondal24.chatsmadeeasier.importing.AssistView
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Pill
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What the Assist screen can ask the view model to do. One object instead of fifteen parameters. */
class AssistActions(
    val onTab: (AssistTab) -> Unit = {},
    val onPeriod: (Period) -> Unit = {},
    val onQuestion: (String) -> Unit = {},
    val onIntent: (String) -> Unit = {},
    val onRequest: (String) -> Unit = {},
    val onTasks: (String) -> Unit = {},
    val onMe: (Alias?) -> Unit = {},
    val onExclude: (Alias) -> Unit = {},
    val onRun: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onOpenSource: (Long) -> Unit = {},
    val onOpenModel: () -> Unit = {},
    val onBack: () -> Unit = {}
)

/**
 * Step 13: the on-device model working on the open chat. Five tabs share one
 * screen: pick what to do, which period the model may read, type, run.
 *
 * Everything the view model holds is masked (tags). This screen puts members'
 * names back with [Names.restore] only when drawing and copying, the same as
 * the chat screens show names over tags.
 */
@Composable
fun AssistScreen(view: AssistView, actions: AssistActions) {
    val shown: (String) -> String = { Names.restore(it, view.names) }
    val name: (Alias) -> String = { view.names[it] ?: it.value }
    val context = LocalContext.current
    val modelReady = view.model == AssistModel.READY
    val canRun = modelReady && !view.running && !view.needsCheck

    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.assist_kicker), onBack = actions.onBack) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen, vertical = Spacing.m)
                .testTag("assist_body"),
            verticalArrangement = Arrangement.spacedBy(Spacing.s)
        ) {
            ChipRow(AssistTab.entries, view.tab, { tabLabel(it) }, actions.onTab, "assist_tab_")
            ModelStatus(view.model, actions.onOpenModel)
            if (view.model == AssistModel.FAILED) view.modelError?.let { Muted(it) }
            if (view.needsCheck) Muted(stringResource(R.string.assist_needs_check))
            SectionLabel(stringResource(R.string.assist_period))
            ChipRow(Period.entries, view.period, { periodLabel(it) }, actions.onPeriod, "assist_period_")

            when (view.tab) {
                AssistTab.ASK -> {
                    Field(view.question, actions.onQuestion, R.string.assist_ask_hint, "assist_question")
                    PrimaryButton(
                        stringResource(R.string.assist_ask_run),
                        actions.onRun,
                        Modifier.testTag("assist_run"),
                        enabled = canRun && view.question.isNotBlank()
                    )
                }

                AssistTab.DECISIONS -> {
                    Muted(stringResource(R.string.assist_decisions_note))
                    PrimaryButton(
                        stringResource(R.string.assist_decisions_run),
                        actions.onRun,
                        Modifier.testTag("assist_run"),
                        enabled = canRun
                    )
                }

                AssistTab.REPLY -> {
                    MePicker(view.members, view.me, name, actions.onMe)
                    Field(view.intent, actions.onIntent, R.string.assist_reply_hint, "assist_intent")
                    PrimaryButton(
                        stringResource(R.string.assist_reply_run),
                        actions.onRun,
                        Modifier.testTag("assist_run"),
                        enabled = canRun
                    )
                }

                AssistTab.TIMETABLE -> {
                    Field(view.request, actions.onRequest, R.string.assist_timetable_hint, "assist_request")
                    PrimaryButton(
                        stringResource(R.string.assist_timetable_run),
                        actions.onRun,
                        Modifier.testTag("assist_run"),
                        enabled = canRun && view.request.isNotBlank()
                    )
                }

                AssistTab.SHARE -> {
                    Field(view.tasks, actions.onTasks, R.string.assist_tasks_hint, "assist_tasks", singleLine = false)
                    if (view.members.size > 1) {
                        SectionLabel(stringResource(R.string.assist_share_who))
                        view.members.forEach { alias ->
                            FilterChip(
                                selected = alias !in view.excluded,
                                onClick = { actions.onExclude(alias) },
                                label = { Text(name(alias)) },
                                modifier = Modifier.testTag("assist_member_" + alias.value)
                            )
                        }
                    }
                    // Works without the model: the split is computed exactly (ADR 0019).
                    PrimaryButton(
                        stringResource(R.string.assist_share_run),
                        actions.onShare,
                        Modifier.testTag("assist_share"),
                        enabled = view.tasks.isNotBlank() && !view.running && !view.needsCheck
                    )
                }
            }

            if (view.running) Running(view, shown, actions.onStop)
            if (view.failed) Muted(stringResource(R.string.assist_failed))

            when (view.tab) {
                AssistTab.ASK -> view.answer?.let { answer ->
                    AppCard(Modifier.testTag("assist_answer")) {
                        if (answer.read == 0) {
                            Muted(stringResource(R.string.assist_nothing_to_read))
                        } else {
                            Text(shown(answer.text), style = MaterialTheme.typography.bodyLarge)
                            Muted(stringResource(R.string.assist_read_count, answer.read.toString()))
                        }
                    }
                    if (answer.sources.isNotEmpty()) SectionLabel(stringResource(R.string.assist_sources))
                    answer.sources.forEach { (n, m) ->
                        SourceRow(
                            "[$n]",
                            m.dateTime,
                            (m.senderAlias?.let(name)?.let { "$it: " } ?: "") + shown(m.maskedText),
                            onClick = { actions.onOpenSource(m.sequence) }
                        )
                    }
                }

                AssistTab.DECISIONS -> view.timeline?.let { timeline ->
                    val from = timeline.coveredFrom
                    if (timeline.read < timeline.total && from != null) {
                        Muted(stringResource(R.string.assist_decisions_partial, dayOf(from)))
                    }
                    if (timeline.decisions.isEmpty()) Muted(stringResource(R.string.assist_decisions_none))
                    timeline.decisions.forEach { d ->
                        SourceRow("", d.dateTime, shown(d.text), onClick = { actions.onOpenSource(d.sequence) })
                    }
                    if (timeline.decisions.isNotEmpty()) {
                        QuietButton(stringResource(R.string.assist_copy_all), {
                            copySensitive(
                                context,
                                timeline.decisions.joinToString("\n") { "${dayOf(it.dateTime)}: ${shown(it.text)}" }
                            )
                        })
                    }
                }

                AssistTab.REPLY -> view.replies?.let { replies ->
                    if (replies.isEmpty()) Muted(stringResource(R.string.assist_nothing_to_read))
                    replies.forEachIndexed { i, reply ->
                        AppCard(Modifier.testTag("assist_reply_$i")) {
                            Text(shown(reply), style = MaterialTheme.typography.bodyLarge)
                            QuietButton(stringResource(R.string.assist_copy), { copySensitive(context, shown(reply)) })
                        }
                    }
                }

                AssistTab.TIMETABLE -> view.timetable?.let { table ->
                    if (table.slots.isEmpty()) {
                        if (table.raw.isBlank()) {
                            Muted(stringResource(R.string.assist_nothing_to_read))
                        } else {
                            AppCard { Text(shown(table.raw)) }
                        }
                    }
                    table.slots.forEach { slot ->
                        AppCard {
                            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                Text(shown("${slot.day} · ${slot.time}"), style = MaterialTheme.typography.labelLarge)
                                if (slot.suggested) {
                                    Pill(stringResource(R.string.assist_suggested), LocalAppColors.current.checked)
                                }
                            }
                            Text(shown(slot.what))
                            if (slot.who != "-") Muted(shown(slot.who))
                        }
                    }
                    if (table.slots.isNotEmpty()) {
                        QuietButton(stringResource(R.string.assist_copy_all), {
                            copySensitive(
                                context,
                                table.slots.joinToString("\n") {
                                    shown(
                                        "${it.day} ${it.time}: ${it.what}" + if (it.who !=
                                            "-"
                                        ) {
                                            " (${it.who})"
                                        } else {
                                            ""
                                        }
                                    )
                                }
                            )
                        })
                    }
                }

                AssistTab.SHARE -> view.split?.let { split ->
                    split.assignments.forEach { a ->
                        AppCard(Modifier.testTag("assist_assignment_" + a.member.value)) {
                            Text(name(a.member), style = MaterialTheme.typography.titleMedium)
                            Muted(
                                stringResource(
                                    R.string.assist_activity,
                                    a.activity.activeDays.toString(),
                                    a.activity.messages.toString()
                                )
                            )
                            if (a.tasks.isEmpty()) Muted(stringResource(R.string.assist_no_tasks))
                            a.tasks.forEach { Text("• " + shown(it)) }
                        }
                    }
                    if (split.inactive.isNotEmpty()) {
                        Muted(stringResource(R.string.assist_inactive, split.inactive.joinToString(", ") { name(it) }))
                    }
                    if (split.unassigned.isNotEmpty()) Muted(stringResource(R.string.assist_unassigned))
                    PrimaryButton(
                        stringResource(R.string.assist_announce_run),
                        actions.onRun,
                        Modifier.testTag("assist_run"),
                        enabled = canRun && split.assignments.any { it.tasks.isNotEmpty() }
                    )
                    view.announcement?.let { text ->
                        AppCard(Modifier.testTag("assist_announcement")) {
                            Text(shown(text))
                            QuietButton(stringResource(R.string.assist_copy), { copySensitive(context, shown(text)) })
                        }
                    }
                }
            }
            Muted(stringResource(R.string.assist_note))
        }
    }
}

@Composable
private fun ModelStatus(model: AssistModel, onOpenModel: () -> Unit) {
    when (model) {
        AssistModel.READY -> Unit

        AssistModel.LOADING -> {
            Muted(stringResource(R.string.assist_loading))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        AssistModel.MISSING -> AppCard(Modifier.testTag("assist_no_model")) {
            Text(stringResource(R.string.assist_no_model))
            QuietButton(stringResource(R.string.assist_set_up), onOpenModel)
        }

        AssistModel.FAILED -> Muted(stringResource(R.string.assist_load_failed))
    }
}

@Composable
private fun Running(view: AssistView, shown: (String) -> String, onStop: () -> Unit) {
    val progress = view.progress
    if (progress != null && progress.second > 0) {
        LinearProgressIndicator(
            progress = { progress.first.toFloat() / progress.second },
            modifier = Modifier.fillMaxWidth()
        )
        Muted(stringResource(R.string.assist_progress, progress.first.toString(), progress.second.toString()))
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (view.streaming.isNotBlank()) AppCard { Text(shown(view.streaming)) }
    QuietButton(stringResource(R.string.assist_stop), onStop, Modifier.testTag("assist_stop"))
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, hint: Int, tag: String, singleLine: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = singleLine,
        minLines = if (tag == "assist_tasks") 4 else 1,
        placeholder = { Text(stringResource(hint)) },
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
    )
}

/** One cited message or decision: date, text; tapping opens the chat at it. */
@Composable
private fun SourceRow(label: String, time: LocalDateTime, text: String, onClick: () -> Unit) {
    val format = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) }
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = Spacing.xs)
    ) {
        Muted((if (label.isEmpty()) "" else "$label ") + format.format(time))
        Text(text, maxLines = 4)
    }
}

private fun dayOf(time: LocalDateTime): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(time)

@Composable
private fun tabLabel(tab: AssistTab): String = stringResource(
    when (tab) {
        AssistTab.ASK -> R.string.assist_tab_ask
        AssistTab.DECISIONS -> R.string.assist_tab_decisions
        AssistTab.REPLY -> R.string.assist_tab_reply
        AssistTab.TIMETABLE -> R.string.assist_tab_timetable
        AssistTab.SHARE -> R.string.assist_tab_share
    }
)

/**
 * Copies with names put back, marked sensitive so Android 13+ hides it from
 * the clipboard preview and keyboards' clipboard suggestions. The string key
 * is ClipDescription.EXTRA_IS_SENSITIVE, written out so it compiles for API 29.
 */
private fun copySensitive(context: Context, text: String) {
    val clip = ClipData.newPlainText("Chats Made Easier", text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}
