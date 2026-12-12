package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.importing.SessionState
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.StatRow
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing

/** Import quality first, then the privacy decision: progressive disclosure, one main action. */
@Composable
fun ReportScreen(
    session: SessionState,
    onReview: () -> Unit,
    onView: () -> Unit,
    onInsights: () -> Unit,
    onClose: () -> Unit,
    /** Step 9b: set when this import goes to a saved chat. Shown once the chat passed every check. */
    onSave: (() -> Unit)? = null
) {
    val summary = session.summary
    val open = session.review?.remaining ?: 0
    val blocked = session.review?.items?.count { it.blocked } ?: 0
    val people = remember(session.messages) { session.messages.mapNotNull { it.senderAlias }.toSet().size }
    val tags = remember(session.messages) {
        session.messages.sumOf { m ->
            TAG.findAll(m.maskedText).count { session.display.reveal(Alias(it.value)) != null }
        }
    }
    val unreadable = summary.parse.failedRecords + summary.parse.orphanLines
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.report_kicker), onBack = onClose) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            TitleBlock(
                null,
                stringResource(if (open > 0) R.string.report_title_review else R.string.report_title_ready),
                null
            )
            AppCard {
                Text(
                    summary.messages.toString(),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Muted(stringResource(R.string.report_recognised))
                StatRow(stringResource(R.string.report_people), people.toString())
                StatRow(stringResource(R.string.report_masked_values), tags.toString())
                StatRow(
                    stringResource(R.string.report_unreadable),
                    unreadable.toString(),
                    valueColor = if (unreadable > 0) colors.review else null
                )
                if (unreadable > 0) Muted(stringResource(R.string.report_partial))
            }
            if (open > 0) {
                AppCard(accent = if (blocked > 0) colors.blocked else colors.review) {
                    Text(
                        pluralStringResource(R.plurals.report_attention, open, open),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (blocked > 0) colors.blocked else colors.review
                    )
                    Muted(stringResource(R.string.report_attention_detail, blocked, open - blocked))
                    Muted(stringResource(R.string.report_attention_body))
                }
            } else {
                AppCard(accent = colors.checked) {
                    Text(
                        stringResource(R.string.status_checked),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.checked
                    )
                    Muted(stringResource(R.string.report_all_clear))
                }
            }
            QuietButton(stringResource(R.string.privacy_insights), onInsights)
            Spacer(Modifier.height(Spacing.s))
        }
        Column(Modifier.padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            if (open > 0) {
                PrimaryButton(
                    pluralStringResource(R.plurals.report_review_button, open, open),
                    onReview,
                    Modifier.testTag("start_review")
                )
                SecondaryButton(stringResource(R.string.view_conversation), onView)
            } else if (onSave != null && session.verified) {
                PrimaryButton(stringResource(R.string.save_chat), onSave, Modifier.testTag("open_save"))
                SecondaryButton(
                    stringResource(R.string.view_conversation),
                    onView,
                    Modifier.testTag("view_conversation")
                )
            } else {
                PrimaryButton(stringResource(R.string.view_conversation), onView, Modifier.testTag("view_conversation"))
            }
        }
    }
}

private val TAG = Regex("\\b[A-Z]+_[1-9][0-9]{0,5}\\b")
