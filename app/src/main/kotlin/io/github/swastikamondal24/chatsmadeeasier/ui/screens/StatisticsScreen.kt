package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.ChatStats
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Counted
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.MemberStats
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.importing.StatsView
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.StatRow
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import java.time.DayOfWeek
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * Step 11: exact statistics of one chat. Numbers only, from masked messages;
 * members are shown by their saved name when there is one, else by tag.
 * Charts are drawn with Compose's Canvas (no chart library, ADR 0017).
 */
@Composable
fun StatisticsScreen(view: StatsView, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.stats_kicker), onBack = onBack) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen)
                .testTag("statistics"),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            ScreenTitle(view.title.ifBlank { stringResource(R.string.stats_title) })
            Muted(stringResource(R.string.stats_exact_note))
            val stats = view.stats
            when {
                view.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                view.needsCheck -> Muted(stringResource(R.string.stats_needs_check))
                stats == null -> Muted(stringResource(R.string.stats_failed))
                else -> StatsBody(stats, view.names)
            }
            Row(Modifier.height(Spacing.l)) {}
        }
    }
}

@Composable
private fun StatsBody(stats: ChatStats, names: Map<Alias, String>) {
    val dayFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val name: (Alias) -> String = { names[it] ?: it.value }

    AppCard {
        SectionLabel(stringResource(R.string.stats_overview))
        StatRow(stringResource(R.string.stats_messages), "%,d".format(stats.messages))
        StatRow(stringResource(R.string.stats_members), stats.members.size.toString())
        val first = stats.first
        val last = stats.last
        if (first != null && last != null) {
            StatRow(
                stringResource(R.string.stats_dates),
                stringResource(R.string.stats_date_range, dayFormat.format(first), dayFormat.format(last))
            )
            StatRow(
                stringResource(R.string.stats_active_days),
                stringResource(R.string.stats_of, stats.activeDays, stats.spanDays)
            )
        }
        StatRow(stringResource(R.string.stats_media), stats.media.toString())
        StatRow(stringResource(R.string.stats_deleted), stats.deleted.toString())
        StatRow(stringResource(R.string.stats_links), stats.links.toString())
    }

    if (stats.members.isNotEmpty()) {
        AppCard {
            SectionLabel(stringResource(R.string.stats_per_member))
            for (m in stats.members) MemberBlock(m, name(m.alias))
        }
    }

    AppCard {
        SectionLabel(stringResource(R.string.stats_activity))
        Muted(stringResource(R.string.stats_by_hour))
        val peakHour = stats.byHour.indices.maxByOrNull { stats.byHour[it] } ?: 0
        Bars(
            stats.byHour,
            labels = List(24) { if (it % 6 == 0) it.toString() else "" },
            description = stringResource(R.string.stats_peak_hour, peakHour)
        )
        Muted(stringResource(R.string.stats_by_weekday))
        val locale = Locale.getDefault()
        val days = DayOfWeek.entries
        val peakDay = days[stats.byWeekday.indices.maxByOrNull { stats.byWeekday[it] } ?: 0]
        Bars(
            stats.byWeekday,
            labels = days.map { it.getDisplayName(TextStyle.SHORT, locale) },
            description = stringResource(R.string.stats_peak_day, peakDay.getDisplayName(TextStyle.FULL, locale))
        )
        stats.busiestDay?.let {
            StatRow(
                stringResource(R.string.stats_busiest_day),
                pluralStringResource(R.plurals.stats_day_messages, it.messages, dayFormat.format(it.date), it.messages)
            )
        }
        if (stats.longestStreakDays > 0) {
            StatRow(
                stringResource(R.string.stats_streak),
                pluralStringResource(R.plurals.stats_days, stats.longestStreakDays, stats.longestStreakDays)
            )
        }
        stats.longestSilence?.let { StatRow(stringResource(R.string.stats_silence), durationText(it)) }
    }

    if (stats.topWords.isNotEmpty()) TopList(stringResource(R.string.stats_top_words), stats.topWords)
    if (stats.topEmoji.isNotEmpty()) TopList(stringResource(R.string.stats_top_emoji), stats.topEmoji)
}

@Composable
private fun MemberBlock(m: MemberStats, name: String) {
    val colors = LocalAppColors.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        StatRow(name, stringResource(R.string.stats_member_share, m.messages, Math.round(m.share * 100).toInt()))
        // Share bar: a plain proportion, so it reads without numbers too.
        val fill = MaterialTheme.colorScheme.primary
        val track = colors.elevated
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
        ) {
            drawRoundRect(track, cornerRadius = CornerRadius(3.dp.toPx()))
            drawRoundRect(
                fill,
                size = Size(size.width * m.share.toFloat(), size.height),
                cornerRadius = CornerRadius(3.dp.toPx())
            )
        }
        Muted(
            stringResource(
                R.string.stats_member_details,
                "%.1f".format(m.averageWords),
                m.conversationsStarted,
                m.media
            ) +
                (m.medianReply?.let { " \u00B7 " + stringResource(R.string.stats_reply, durationText(it)) } ?: "")
        )
    }
}

/** A simple bar chart; [description] is what TalkBack reads instead of the bars. */
@Composable
private fun Bars(values: List<Int>, labels: List<String>, description: String) {
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    val bar = MaterialTheme.colorScheme.primary
    val empty: Color = LocalAppColors.current.elevated
    Column(Modifier.semantics { contentDescription = description }) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(72.dp)
        ) {
            val slot = size.width / values.size
            val gap = slot * 0.2f
            values.forEachIndexed { i, v ->
                val h = if (v == 0) 2.dp.toPx() else size.height * v / max
                drawRoundRect(
                    if (v == 0) empty else bar,
                    topLeft = Offset(i * slot + gap / 2, size.height - h),
                    size = Size(slot - gap, h),
                    cornerRadius = CornerRadius(2.dp.toPx())
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            for (label in labels) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TopList(title: String, items: List<Counted>) {
    AppCard {
        SectionLabel(title)
        for (item in items) StatRow(item.item, item.count.toString())
    }
}

@Composable
private fun durationText(d: Duration): String {
    val days = d.toDays()
    val hours = d.toHours() % 24
    val minutes = d.toMinutes() % 60
    return when {
        days > 0 -> stringResource(R.string.duration_days, days, hours)
        hours > 0 -> stringResource(R.string.duration_hours, hours, minutes)
        minutes > 0 -> stringResource(R.string.duration_minutes, minutes)
        else -> stringResource(R.string.duration_under_minute)
    }
}
