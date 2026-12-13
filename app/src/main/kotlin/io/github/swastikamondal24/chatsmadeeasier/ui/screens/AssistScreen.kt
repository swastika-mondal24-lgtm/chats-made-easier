package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Period
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Feeling
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Labelled
import io.github.swastikamondal24.chatsmadeeasier.core.assist.MoodReport
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Names
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.importing.AssistModel
import io.github.swastikamondal24.chatsmadeeasier.importing.AssistTab
import io.github.swastikamondal24.chatsmadeeasier.importing.AssistView
import io.github.swastikamondal24.chatsmadeeasier.ui.LinkRow
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Pill
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.StatRow
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.copySensitive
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
 * Step 13: the on-device model working on the open chat. Six tabs share one
 * screen: pick what to do, which period the model may read, type, run.
 *
 * Everything the view model holds is masked (tags). This screen puts names
 * and links back with [Names.restore] only when drawing and copying, the same
 * as the chat screens show names over tags (step 13c: people mentioned and
 * links too, and tags the model wrote loosely, like "Person 2").
 */
@Composable
fun AssistScreen(view: AssistView, actions: AssistActions) {
    val shown: (String) -> String = { Names.restore(it, view.values) }
    val name: (Alias) -> String = { view.names[it] ?: view.values[it] ?: it.value }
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

                AssistTab.MOOD -> {
                    Muted(
                        stringResource(
                            if (modelReady) R.string.assist_mood_note else R.string.assist_mood_note_no_model
                        )
                    )
                    // Works without the model too (words and emoji only), but waits for one that is loading.
                    PrimaryButton(
                        stringResource(R.string.assist_mood_run),
                        actions.onRun,
                        Modifier.testTag("assist_run"),
                        enabled = !view.running && !view.needsCheck && view.model != AssistModel.LOADING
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
                            QuietButton(
                                stringResource(R.string.assist_copy),
                                { copySensitive(context, shown(answer.text)) }
                            )
                        }
                    }
                    // Step 13c: the links the answer gives, then any others in the messages it used.
                    val links = remember(answer, view.values) {
                        (listOf(answer.text) + answer.sources.map { it.second.maskedText })
                            .flatMap { Names.found(it, view.values) }
                            .distinct()
                            .filter { it.category == "URL" }
                            .mapNotNull { view.values[it] }
                    }
                    if (links.isNotEmpty()) {
                        SectionLabel(stringResource(R.string.assist_links))
                        AppCard(Modifier.testTag("assist_links")) { links.forEach { LinkRow(it) } }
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
                                Text(
                                    shown("${slot.day} \u00B7 ${slot.time}"),
                                    style = MaterialTheme.typography.labelLarge
                                )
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

                AssistTab.MOOD -> view.mood?.let { report ->
                    MoodResult(report, shown, name, actions.onOpenSource)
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
                            a.tasks.forEach { Text("\u2022 " + shown(it)) }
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

/**
 * The mood report: overall mix, each feeling's count as a bar, the last days,
 * each member's usual tone, and the strongest messages either way (tap to open
 * them in the chat). Every number is a count of labels, so it can be checked.
 */
@Composable
private fun MoodResult(
    report: MoodReport,
    shown: (String) -> String,
    name: (Alias) -> String,
    onOpenSource: (Long) -> Unit
) {
    if (report.labelled == 0) {
        Muted(stringResource(R.string.assist_nothing_to_read))
        return
    }
    val positive = report.counts.filterKeys { it.valence > 0 }.values.sum()
    val negative = report.counts.filterKeys { it.valence < 0 }.values.sum()
    AppCard(Modifier.testTag("assist_mood")) {
        Text(
            stringResource(R.string.assist_mood_mostly, feelingLabel(report.top)),
            style = MaterialTheme.typography.titleMedium
        )
        Muted(
            stringResource(
                R.string.assist_mood_mix,
                percent(positive, report.labelled),
                percent(report.counts[Feeling.NEUTRAL] ?: 0, report.labelled),
                percent(negative, report.labelled)
            )
        )
        val most = (report.counts.values.maxOrNull() ?: 0).coerceAtLeast(1)
        Feeling.entries.filter { (report.counts[it] ?: 0) > 0 }.forEach { feeling ->
            val count = report.counts[feeling] ?: 0
            StatRow(feelingLabel(feeling), count.toString())
            FeelingBar(count.toFloat() / most, feeling)
        }
        Muted(
            stringResource(R.string.assist_mood_checked, report.checkedByModel.toString(), report.labelled.toString())
        )
    }

    if (report.days.size > 1) {
        SectionLabel(stringResource(R.string.assist_mood_days))
        report.days.takeLast(MOOD_DAYS).asReversed().forEach { day ->
            StatRow(
                dayOf(day.date.atStartOfDay()),
                stringResource(R.string.assist_mood_day, feelingLabel(day.top), day.messages.toString()),
                valueColor = toneColor(day.score)
            )
        }
    }

    if (report.members.isNotEmpty()) {
        SectionLabel(stringResource(R.string.assist_mood_members))
        report.members.forEach { member ->
            StatRow(
                name(member.member),
                stringResource(R.string.assist_mood_day, feelingLabel(member.top), member.messages.toString()),
                valueColor = toneColor(member.score)
            )
        }
    }

    if (report.brightest.isNotEmpty()) SectionLabel(stringResource(R.string.assist_mood_brightest))
    report.brightest.forEach { label -> MoodRow(label, shown, name, onOpenSource) }
    if (report.darkest.isNotEmpty()) SectionLabel(stringResource(R.string.assist_mood_darkest))
    report.darkest.forEach { label -> MoodRow(label, shown, name, onOpenSource) }
    Muted(stringResource(R.string.assist_mood_disclaimer))
}

@Composable
private fun MoodRow(label: Labelled, shown: (String) -> String, name: (Alias) -> String, onOpenSource: (Long) -> Unit) {
    val m = label.message
    SourceRow(
        feelingLabel(label.feeling) + " \u00B7",
        m.dateTime,
        (m.senderAlias?.let(name)?.let { "$it: " } ?: "") + shown(m.maskedText),
        onClick = { onOpenSource(m.sequence) }
    )
}

/** A plain proportion bar; the count is always written next to it, so colour is never the only signal. */
@Composable
private fun FeelingBar(fraction: Float, feeling: Feeling) {
    val colors = LocalAppColors.current
    val fill = when {
        feeling.valence > 0 -> colors.checked
        feeling.valence < 0 -> colors.review
        else -> colors.muted
    }
    val track = colors.elevated
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
    ) {
        drawRoundRect(track, cornerRadius = CornerRadius(3.dp.toPx()))
        drawRoundRect(fill, size = Size(size.width * fraction, size.height), cornerRadius = CornerRadius(3.dp.toPx()))
    }
}

@Composable
private fun toneColor(score: Double): Color? = when {
    score >= TONE_STEP -> LocalAppColors.current.checked
    score <= -TONE_STEP -> LocalAppColors.current.review
    else -> null
}

private fun percent(part: Int, whole: Int): String {
    if (whole == 0) return "0"
    return Math.round(part * 100.0 / whole).toString()
}

@Composable
private fun feelingLabel(feeling: Feeling): String = stringResource(
    when (feeling) {
        Feeling.HAPPY -> R.string.feeling_happy
        Feeling.GRATEFUL -> R.string.feeling_grateful
        Feeling.EXCITED -> R.string.feeling_excited
        Feeling.NEUTRAL -> R.string.feeling_neutral
        Feeling.CONFUSED -> R.string.feeling_confused
        Feeling.WORRIED -> R.string.feeling_worried
        Feeling.SAD -> R.string.feeling_sad
        Feeling.ANGRY -> R.string.feeling_angry
    }
)

/** Days listed in the report, newest first. */
private const val MOOD_DAYS = 14

/** Average score (-6..+6) from which a day or member is shown as clearly warm or tense. */
private const val TONE_STEP = 0.5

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
        AssistTab.MOOD -> R.string.assist_tab_mood
        AssistTab.SHARE -> R.string.assist_tab_share
    }
)
