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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Criterion
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Feeling
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Labelled
import io.github.swastikamondal24.chatsmadeeasier.core.assist.MoodReport
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Names
import io.github.swastikamondal24.chatsmadeeasier.core.assist.PeopleRanking
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Reason
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Schedule
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Signal
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Slot
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Why
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.CloudException
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.SendMode
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.importing.AssistModel
import io.github.swastikamondal24.chatsmadeeasier.importing.AssistTab
import io.github.swastikamondal24.chatsmadeeasier.importing.AssistView
import io.github.swastikamondal24.chatsmadeeasier.importing.CloudChoice
import io.github.swastikamondal24.chatsmadeeasier.ui.CalendarLink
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
    val onFindTasks: () -> Unit = {},
    val onGoal: (String) -> Unit = {},
    val onRule: (String) -> Unit = {},
    val onCriterion: (Criterion) -> Unit = {},
    val onSplitGoal: () -> Unit = {},
    val onMoveTask: (String, Alias) -> Unit = { _, _ -> },
    val onOpenSource: (Long) -> Unit = {},
    val onOpenModel: () -> Unit = {},
    val onAllowCloud: () -> Unit = {},
    val onRefuseCloud: () -> Unit = {},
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
    var moving by remember { mutableStateOf<String?>(null) }
    val canRunWithoutModel = !view.running && !view.needsCheck && view.model != AssistModel.LOADING

    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.assist_kicker), onBack = actions.onBack) {
            val cloud = view.cloud
            if (cloud == null) OnDeviceBadge() else CloudBadge(cloud)
        }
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
                    // Step 13d: questions about people are answered from counted evidence, model or not.
                    if (view.aboutPeople) Muted(stringResource(R.string.assist_people_note))
                    PrimaryButton(
                        stringResource(R.string.assist_ask_run),
                        actions.onRun,
                        Modifier.testTag("assist_run"),
                        enabled = (canRun || (view.aboutPeople && canRunWithoutModel)) && view.question.isNotBlank()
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
                    if (!modelReady) Muted(stringResource(R.string.assist_timetable_no_model))
                    PrimaryButton(
                        stringResource(R.string.assist_timetable_run),
                        actions.onRun,
                        Modifier.testTag("assist_run"),
                        enabled = canRunWithoutModel && view.request.isNotBlank()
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
                    // Step 13e: one task in, subtasks out, shared at once.
                    SectionLabel(stringResource(R.string.assist_goal_label))
                    Field(view.goal, actions.onGoal, R.string.assist_goal_hint, "assist_goal")
                    Field(view.rule, actions.onRule, R.string.assist_rule_hint, "assist_rule")
                    SectionLabel(stringResource(R.string.assist_criterion))
                    ChipRow(Criterion.entries, view.criterion, {
                        criterionLabel(it)
                    }, actions.onCriterion, "assist_criterion_")
                    PrimaryButton(
                        stringResource(R.string.assist_goal_run),
                        actions.onSplitGoal,
                        Modifier.testTag("assist_split_goal"),
                        enabled = canRun && view.goal.isNotBlank()
                    )
                    if (!modelReady) Muted(stringResource(R.string.assist_goal_needs_model))
                    SectionLabel(stringResource(R.string.assist_tasks_label))
                    Field(view.tasks, actions.onTasks, R.string.assist_tasks_hint, "assist_tasks", singleLine = false)
                    QuietButton(
                        stringResource(R.string.assist_find_tasks),
                        actions.onFindTasks,
                        Modifier.testTag("assist_find_tasks"),
                        enabled = !view.running && !view.needsCheck
                    )
                    view.foundTasks?.let { found ->
                        Muted(
                            if (found == 0) {
                                stringResource(R.string.assist_found_none)
                            } else {
                                stringResource(R.string.assist_found_tasks, found.toString())
                            }
                        )
                    }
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
            if (view.failed) {
                Muted(
                    stringResource(
                        view.cloudError?.let {
                            cloudErrorText(it)
                        } ?: R.string.assist_failed
                    )
                )
            }

            when (view.tab) {
                AssistTab.ASK -> view.answer?.let { answer ->
                    val people = answer.people
                    if (people != null) {
                        PeopleResult(answer.text, people, shown, name, actions.onOpenSource)
                        return@let
                    }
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
                    if (table.fromChat &&
                        table.slots.isNotEmpty()
                    ) {
                        Muted(stringResource(R.string.assist_timetable_from_chat))
                    }
                    val (past, upcoming) = table.slots.partition { it.past }
                    upcoming.forEach { slot -> SlotCard(slot, shown, actions.onOpenSource) }
                    if (past.isNotEmpty()) {
                        SectionLabel(stringResource(R.string.assist_timetable_past))
                        past.forEach { slot -> SlotCard(slot, shown, actions.onOpenSource) }
                    }
                    if (table.slots.isNotEmpty()) {
                        QuietButton(stringResource(R.string.assist_copy_all), {
                            copySensitive(context, table.slots.joinToString("\n") { slotLine(it, shown) })
                        })
                    }
                }

                AssistTab.MOOD -> view.mood?.let { report ->
                    MoodResult(report, shown, name, actions.onOpenSource)
                }

                AssistTab.SHARE -> view.split?.let { split ->
                    moving?.let { task ->
                        MoveDialog(
                            task = shown(task),
                            members = split.assignments.map { it.member },
                            name = name,
                            onPick = { to ->
                                actions.onMoveTask(task, to)
                                moving = null
                            },
                            onDismiss = { moving = null }
                        )
                    }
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
                            a.tasks.forEachIndexed { i, task ->
                                TaskRow(
                                    task,
                                    a.reasons.getOrNull(i),
                                    shown,
                                    onOpenSource = actions.onOpenSource,
                                    onMove = { moving = task }
                                )
                            }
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
    val cloud = view.cloud
    if (view.cloudAsk && cloud != null) CloudConsentDialog(cloud, actions.onAllowCloud, actions.onRefuseCloud)
}

/** Shown instead of "On this phone" while a cloud model answers (ADR 0024). */
@Composable
private fun CloudBadge(cloud: CloudChoice) {
    val text = stringResource(
        if (cloud.mode == SendMode.MASKED) R.string.cloud_badge_masked else R.string.cloud_badge_unmasked,
        cloud.provider.label.substringBefore(' ')
    )
    Pill(text, LocalAppColors.current.review, Modifier.padding(end = Spacing.s).testTag("cloud_badge"))
}

/**
 * Asked before the first cloud request on an open chat: what is sent, to
 * whom, and that the provider's own data rules apply. Nothing is sent on "No".
 */
@Composable
private fun CloudConsentDialog(cloud: CloudChoice, onAllow: () -> Unit, onRefuse: () -> Unit) {
    val body = if (cloud.mode == SendMode.MASKED) R.string.cloud_consent_masked else R.string.cloud_consent_unmasked
    AlertDialog(
        onDismissRequest = onRefuse,
        title = { Text(stringResource(R.string.cloud_consent_title, cloud.provider.label)) },
        text = {
            val main = stringResource(body, cloud.provider.label)
            val free = stringResource(R.string.cloud_free_tier, cloud.provider.label)
            Text(if (cloud.provider.mayTrainOnFreeTier) main + "\n\n" + free else main)
        },
        confirmButton = {
            TextButton(onClick = onAllow, modifier = Modifier.testTag("cloud_allow")) {
                Text(stringResource(R.string.cloud_consent_yes))
            }
        },
        dismissButton = { TextButton(onClick = onRefuse) { Text(stringResource(R.string.cancel)) } }
    )
}

/** A sentence for each way a cloud request can fail. */
private fun cloudErrorText(kind: CloudException.Kind): Int = when (kind) {
    CloudException.Kind.NO_KEY -> R.string.cloud_error_no_key
    CloudException.Kind.BAD_KEY -> R.string.cloud_error_bad_key
    CloudException.Kind.RATE_LIMITED -> R.string.cloud_error_rate
    CloudException.Kind.BUSY -> R.string.cloud_error_busy
    CloudException.Kind.REJECTED -> R.string.cloud_error_rejected
    CloudException.Kind.REFUSED -> R.string.cloud_error_refused
    CloudException.Kind.LOOKS_PRIVATE -> R.string.cloud_error_private
    CloudException.Kind.NETWORK -> R.string.cloud_error_network
    CloudException.Kind.BAD_REPLY -> R.string.cloud_error_bad_reply
}

/**
 * Step 13d: the answer to a question about people. The model's judgement
 * (when there is a model), then the ranking it was given: each person's
 * counted signs and their strongest messages, so the person can check it.
 */
@Composable
private fun PeopleResult(
    text: String,
    ranking: PeopleRanking,
    shown: (String) -> String,
    name: (Alias) -> String,
    onOpenSource: (Long) -> Unit
) {
    val context = LocalContext.current
    if (text.isNotBlank()) {
        AppCard(Modifier.testTag("assist_answer")) {
            Text(shown(text), style = MaterialTheme.typography.bodyLarge)
            QuietButton(stringResource(R.string.assist_copy), { copySensitive(context, shown(text)) })
        }
    }
    if (ranking.standings.isEmpty()) {
        AppCard(Modifier.testTag("assist_people_none")) { Text(stringResource(R.string.assist_people_none)) }
        Muted(stringResource(R.string.assist_people_disclaimer))
        return
    }
    SectionLabel(stringResource(R.string.assist_people_ranking))
    ranking.standings.forEachIndexed { i, standing ->
        AppCard(Modifier.testTag("assist_person_" + standing.member.value)) {
            Text("${i + 1}. " + name(standing.member), style = MaterialTheme.typography.titleMedium)
            Muted(stringResource(R.string.assist_people_messages, standing.messages.toString()))
            standing.counts.entries.sortedByDescending { it.value }.forEach { (signal, count) ->
                StatRow(signalLabel(signal), count.toString())
            }
            standing.evidence.forEach { e ->
                SourceRow(
                    signalLabel(e.signal) + " \u00B7",
                    e.message.dateTime,
                    shown(e.message.maskedText),
                    onClick = { onOpenSource(e.message.sequence) }
                )
            }
        }
    }
    Muted(stringResource(R.string.assist_people_disclaimer))
}

@Composable
private fun signalLabel(signal: Signal): String = stringResource(
    when (signal) {
        Signal.PROMISE -> R.string.signal_promise
        Signal.DONE -> R.string.signal_done
        Signal.MISSED -> R.string.signal_missed
        Signal.FOLLOW_UP -> R.string.signal_follow_up
        Signal.PROPOSE -> R.string.signal_propose
        Signal.ASSIGN -> R.string.signal_assign
        Signal.STARTED -> R.string.signal_started
        Signal.ANSWERED -> R.string.signal_answered
        Signal.SHARED -> R.string.signal_shared
        Signal.THANKED -> R.string.signal_thanked
        Signal.OFFER -> R.string.signal_offer
        Signal.LAUGHED -> R.string.signal_laughed
        Signal.RUDE -> R.string.signal_rude
        Signal.DISMISS -> R.string.signal_dismiss
        Signal.SHOUT -> R.string.signal_shout
        Signal.ANGRY -> R.string.signal_angry
        Signal.ON_TOPIC -> R.string.signal_on_topic
    }
)

/** One timetable row: when, what, who, its marks, and buttons to open its message or add it to the calendar. */
@Composable
private fun SlotCard(slot: Slot, shown: (String) -> String, onOpenSource: (Long) -> Unit) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    AppCard(Modifier.testTag("assist_slot")) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(shown(whenOf(slot)), style = MaterialTheme.typography.labelLarge)
            if (slot.suggested) Pill(stringResource(R.string.assist_suggested), colors.checked)
            if (slot.clash) Pill(stringResource(R.string.assist_timetable_clash), colors.review)
            if (slot.past) Pill(stringResource(R.string.assist_timetable_past_pill), colors.muted)
        }
        Text(shown(slot.what))
        if (slot.who != "-") Muted(shown(slot.who))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            slot.source?.let { seq ->
                QuietButton(stringResource(R.string.assist_timetable_open), { onOpenSource(seq) })
            }
            val start = Schedule.startOf(slot)
            if (start != null && !slot.past) {
                QuietButton(
                    stringResource(R.string.assist_timetable_calendar),
                    { CalendarLink.add(context, shown(slot.what), start, allDay = slot.start == null) },
                    Modifier.testTag("assist_calendar")
                )
            }
        }
    }
}

/** "Fri 20 Mar 2026, a dot, 17:00" from the worked-out date when there is one, else the model's own words. */
private fun whenOf(slot: Slot): String {
    val day = slot.date?.let { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(it) } ?: slot.day
    val time = slot.start?.let { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(it) } ?: slot.time
    return if (time == "-") day else "$day \u00B7 $time"
}

private fun slotLine(slot: Slot, shown: (String) -> String): String =
    shown(whenOf(slot) + ": " + slot.what + if (slot.who != "-") " (${slot.who})" else "")

/** One shared-out task, why it went there, and a way to move it. */
@Composable
private fun TaskRow(
    task: String,
    reason: Reason?,
    shown: (String) -> String,
    onOpenSource: (Long) -> Unit,
    onMove: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onMove)
            .padding(vertical = Spacing.xs)
    ) {
        Text("\u2022 " + shown(task))
        val why = when (reason?.why) {
            Why.CLAIMED -> stringResource(R.string.assist_why_claimed)
            Why.TOPIC -> stringResource(R.string.assist_why_topic, reason.count.toString())
            Why.MOVED -> stringResource(R.string.assist_why_moved)
            Why.RULE -> stringResource(R.string.assist_why_rule)
            Why.EVEN -> stringResource(R.string.assist_why_even)
            Why.ACTIVITY, null -> stringResource(R.string.assist_why_activity)
        }
        Muted(why)
        val claim = reason?.sequence
        if (reason?.why == Why.CLAIMED && claim != null) {
            QuietButton(stringResource(R.string.assist_timetable_open), { onOpenSource(claim) })
        }
    }
}

@Composable
private fun MoveDialog(
    task: String,
    members: List<Alias>,
    name: (Alias) -> String,
    onPick: (Alias) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.assist_move_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(task, maxLines = 3)
                members.forEach { member ->
                    QuietButton(name(member), { onPick(member) }, Modifier.testTag("assist_move_" + member.value))
                }
            }
        },
        confirmButton = {},
        dismissButton = { QuietButton(stringResource(R.string.assist_move_cancel), onDismiss) }
    )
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
private fun criterionLabel(criterion: Criterion): String = stringResource(
    when (criterion) {
        Criterion.ACTIVITY -> R.string.assist_criterion_activity
        Criterion.EXPERIENCE -> R.string.assist_criterion_experience
        Criterion.EVEN -> R.string.assist_criterion_even
    }
)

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
