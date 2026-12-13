package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewAction
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewFinding
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewItem
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewPolicy
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.FindingCategory
import io.github.swastikamondal24.chatsmadeeasier.importing.SessionState
import io.github.swastikamondal24.chatsmadeeasier.importing.ViewPrefs
import io.github.swastikamondal24.chatsmadeeasier.ui.Labels
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Pill
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.findingText
import io.github.swastikamondal24.chatsmadeeasier.ui.originalText
import io.github.swastikamondal24.chatsmadeeasier.ui.suggestedText
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing

/** Categories whose text stays hidden until the person taps Show. */
private val secretCategories = setOf(
    FindingCategory.CREDENTIAL,
    FindingCategory.CARD,
    FindingCategory.BANK,
    FindingCategory.GOVERNMENT_ID
)

/** The tag family a finding would get, as shown in the suggestion (the number is assigned on masking). */
private fun tagFamily(c: FindingCategory): String = when (c) {
    FindingCategory.PHONE -> "PHONE"
    FindingCategory.CARD -> "CARD"
    FindingCategory.GOVERNMENT_ID -> "ID"
    FindingCategory.BANK -> "ACCOUNT"
    FindingCategory.CREDENTIAL, FindingCategory.PLACEHOLDER, FindingCategory.UNSCANNABLE -> "SECRET"
    FindingCategory.EMAIL -> "EMAIL"
    FindingCategory.PAYMENT -> "UPI"
    FindingCategory.URL -> "URL"
    FindingCategory.LOCATION -> "GEO"
    FindingCategory.NAME -> "PERSON"
    FindingCategory.ADDRESS -> "ADDRESS"
    FindingCategory.NUMBER -> "NUMBER"
}

/**
 * One decision at a time: what was found, why, the original message beside
 * what analysis would keep, and the allowed actions. Blocked items first.
 */
@Composable
fun ReviewScreen(
    session: SessionState,
    view: ViewPrefs,
    busy: Boolean,
    onAction: (ReviewAction) -> Unit,
    onUncover: (Long) -> Unit,
    onFinish: () -> Unit,
    onBack: () -> Unit
) {
    val review = session.review ?: return
    val items =
        remember(review.items) {
            review.items.sortedWith(compareByDescending<ReviewItem> { it.blocked }.thenBy { it.sequence })
        }
    var index by remember { mutableIntStateOf(0) }
    var confirmAll by remember { mutableStateOf(false) }
    val at = index.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val colors = LocalAppColors.current
    val textColors = rememberTextColors()

    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.review_title), onBack = onBack) {
            if (review.canUndo) {
                QuietButton(stringResource(R.string.review_undo), { onAction(ReviewAction.Undo) }, enabled = !busy)
            }
        }
        if (items.isEmpty()) {
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = Spacing.screen),
                verticalArrangement = Arrangement.spacedBy(Spacing.l)
            ) {
                TitleBlock(null, stringResource(R.string.review_done_title), stringResource(R.string.review_done_body))
                Muted(stringResource(R.string.review_rechecked_note))
            }
            Column(Modifier.padding(Spacing.screen)) {
                PrimaryButton(
                    stringResource(R.string.review_finish),
                    onFinish,
                    Modifier.testTag("finish_review"),
                    enabled = !busy
                )
            }
            return@Column
        }
        val item = items[at]
        val finding = item.findings.maxByOrNull { it.severity }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.review_progress, at + 1, items.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                )
                if (item.blocked) {
                    Pill(stringResource(R.string.review_blocked), colors.blocked)
                } else {
                    Pill(stringResource(R.string.review_needs_check), colors.review)
                }
            }
            TitleBlock(
                null,
                if (finding !=
                    null
                ) {
                    stringResource(Labels.category(finding.category))
                } else {
                    stringResource(R.string.review_engine_flag)
                },
                if (finding != null) stringResource(Labels.reason(finding.reason)) else null
            )
            for (flag in item.engineFlags) Muted(stringResource(Labels.flag(flag)))

            OriginalCard(session, item, view, onUncover)

            val secret = finding != null && finding.category in secretCategories
            val showSecret = item.sequence in view.uncovered
            AppCard(elevated = true) {
                SectionLabel(stringResource(R.string.review_masked))
                if (finding != null) {
                    Text(
                        findingText(
                            item.message.maskedText,
                            finding.start,
                            finding.end,
                            secret,
                            showSecret,
                            textColors
                        ),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    if (finding.canMask) {
                        Text(
                            suggestedText(
                                item.message.maskedText,
                                finding.start,
                                finding.end,
                                tagFamily(finding.category) + "_\u2026",
                                textColors
                            ),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    if (secret &&
                        !showSecret
                    ) {
                        QuietButton(stringResource(R.string.review_show), { onUncover(item.sequence) })
                    }
                } else {
                    Text(item.message.maskedText, style = MaterialTheme.typography.bodyLarge)
                }
            }

            Actions(item, finding, busy, onAction)
            Muted(stringResource(R.string.review_rechecked_note))
            Spacer(Modifier.height(Spacing.s))
        }
        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.s)) {
            Row(Modifier.fillMaxWidth()) {
                QuietButton(stringResource(R.string.review_previous), { index = at - 1 }, enabled = at > 0)
                Spacer(Modifier.weight(1f))
                QuietButton(stringResource(R.string.review_next), { index = at + 1 }, enabled = at < items.size - 1)
            }
            QuietButton(
                pluralStringResource(R.plurals.review_leave_out_all, items.size, items.size),
                { confirmAll = true },
                Modifier.align(Alignment.CenterHorizontally),
                enabled = !busy
            )
        }
    }

    if (confirmAll) {
        val n = items.size
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text(stringResource(R.string.review_leave_out_all_title)) },
            text = { Text(pluralStringResource(R.plurals.review_leave_out_all_body, n, n)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmAll = false
                    onAction(ReviewAction.ExcludeAllRemaining)
                }) { Text(pluralStringResource(R.plurals.review_leave_out_all, n, n)) }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@Composable
private fun OriginalCard(session: SessionState, item: ReviewItem, view: ViewPrefs, onUncover: (Long) -> Unit) {
    val original = session.display.original(item.sequence) ?: return
    val textColors = rememberTextColors()
    val uncovered = item.sequence in view.uncovered
    val sender = item.message.senderAlias?.let { session.display.reveal(it)?.value }
    AppCard {
        SectionLabel(stringResource(R.string.review_original))
        if (sender !=
            null
        ) {
            Text(sender, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        if (original.containsUnmaskedSecret && !uncovered) {
            Muted(stringResource(R.string.review_secret_hidden))
            QuietButton(stringResource(R.string.review_show), { onUncover(item.sequence) })
        } else {
            Text(originalText(original, uncovered, textColors), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Actions(item: ReviewItem, finding: ReviewFinding?, busy: Boolean, onAction: (ReviewAction) -> Unit) {
    // A "keep as written" on a password, card, bank or ID number waits here for a second yes.
    var confirmKeep by remember { mutableStateOf<ReviewAction.KeepAsIs?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (finding != null && finding.canMask) {
            PrimaryButton(
                stringResource(R.string.review_mask),
                { onAction(ReviewAction.Mask(item.sequence, finding.id)) },
                Modifier.testTag("mask_value"),
                enabled = !busy
            )
            if (finding.sameValueElsewhere > 0) {
                SecondaryButton(
                    pluralStringResource(
                        R.plurals.review_mask_everywhere,
                        finding.sameValueElsewhere,
                        finding.sameValueElsewhere
                    ),
                    { onAction(ReviewAction.MaskEverywhere(item.sequence, finding.id)) },
                    enabled = !busy
                )
            }
        }
        if (finding == null && item.engineFlags.isNotEmpty()) {
            PrimaryButton(
                stringResource(R.string.review_confirm_flag),
                { onAction(ReviewAction.ConfirmEngineFlags(item.sequence)) },
                enabled = !busy
            )
        }
        if (finding != null && finding.canMarkNotSensitive) {
            SecondaryButton(
                stringResource(R.string.review_not_sensitive),
                { onAction(ReviewAction.NotSensitive(item.sequence, finding.id)) },
                Modifier.testTag("not_sensitive"),
                enabled = !busy
            )
            Muted(stringResource(R.string.review_not_sensitive_note))
        }
        // Step 13c: the third choice, keep the text as written. Not next to "This is not
        // private", which already keeps the text for names and places flagged by mistake.
        if (finding != null && finding.canKeepAsIs && !finding.canMarkNotSensitive) {
            val keep: (Boolean) -> Unit = { everywhere ->
                val action = ReviewAction.KeepAsIs(item.sequence, finding.id, everywhere)
                if (ReviewPolicy.needsConfirmToKeep(finding.category)) confirmKeep = action else onAction(action)
            }
            SecondaryButton(
                stringResource(R.string.review_keep),
                { keep(false) },
                Modifier.testTag("keep_as_is"),
                enabled = !busy
            )
            if (finding.sameValueElsewhere > 0) {
                SecondaryButton(
                    pluralStringResource(
                        R.plurals.review_keep_everywhere,
                        finding.sameValueElsewhere,
                        finding.sameValueElsewhere
                    ),
                    { keep(true) },
                    enabled = !busy
                )
            }
            Muted(stringResource(R.string.review_keep_note))
        }
        SecondaryButton(
            stringResource(R.string.review_leave_out),
            { onAction(ReviewAction.Exclude(item.sequence)) },
            Modifier.testTag("leave_out"),
            enabled = !busy,
            destructive = true
        )
        Muted(stringResource(R.string.review_leave_out_note))
        if (item.blocked) Muted(stringResource(R.string.review_blocked_note))
    }
    confirmKeep?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmKeep = null },
            title = { Text(stringResource(R.string.review_keep_secret_title)) },
            text = { Text(stringResource(R.string.review_keep_secret_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmKeep = null
                    onAction(action)
                }) { Text(stringResource(R.string.review_keep_secret_confirm), color = LocalAppColors.current.blocked) }
            },
            dismissButton = { TextButton(onClick = { confirmKeep = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}
