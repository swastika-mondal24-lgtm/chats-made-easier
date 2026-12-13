package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.llm.InstallResult
import io.github.swastikamondal24.chatsmadeeasier.core.llm.KnownModels
import io.github.swastikamondal24.chatsmadeeasier.importing.ModelView
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.StatRow
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing

/**
 * Step 12: the on-device model. The person downloads a pinned model file
 * (the app has no internet permission), picks it here, and the app checks
 * its size and SHA-256 before keeping it. A speed check runs one synthetic
 * prompt; no chat is ever used here.
 */
@Composable
fun ModelScreen(
    model: ModelView,
    onPick: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onCheck: () -> Unit,
    onBack: () -> Unit
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    fun gb(bytes: Long) = String.format(locale, "%.2f GB", bytes / 1_000_000_000.0)

    Column(Modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.model_kicker), onBack = onBack) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen)
                .testTag("model_screen"),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            ScreenTitle(stringResource(R.string.model_title))
            Muted(stringResource(R.string.model_intro))
            val installed = model.installed
            val copying = model.copying
            when {
                model.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())

                copying != null -> AppCard {
                    SectionLabel(stringResource(R.string.model_copying))
                    val total = model.copyingOf
                    if (total != null && total > 0) {
                        LinearProgressIndicator(
                            progress = { (copying.toFloat() / total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Muted(stringResource(R.string.model_copied, gb(copying), gb(total)))
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Muted(gb(copying))
                    }
                    Muted(stringResource(R.string.model_copying_note))
                    SecondaryButton(stringResource(R.string.cancel), onCancel, Modifier.testTag("model_cancel"))
                }

                installed != null -> AppCard(accent = LocalAppColors.current.checked) {
                    SectionLabel(stringResource(R.string.model_ready))
                    StatRow(stringResource(R.string.model_name), installed.displayName)
                    StatRow(stringResource(R.string.model_size), gb(installed.sizeBytes))
                    StatRow(stringResource(R.string.model_licence), installed.licence)
                    Muted(stringResource(R.string.model_verified))
                    PrimaryButton(
                        stringResource(R.string.model_check),
                        onCheck,
                        Modifier.testTag("model_check"),
                        enabled = !model.checking
                    )
                    if (model.checking) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Muted(stringResource(R.string.model_checking))
                    }
                    SecondaryButton(
                        stringResource(R.string.model_delete),
                        { confirmDelete = true },
                        Modifier.testTag("model_delete"),
                        destructive = true
                    )
                }

                else -> AppCard {
                    SectionLabel(stringResource(R.string.model_none))
                    Muted(stringResource(R.string.model_how))
                    for (spec in KnownModels.ALL) {
                        Text(spec.displayName, style = MaterialTheme.typography.titleSmall)
                        Muted(
                            stringResource(R.string.model_spec_line, gb(spec.sizeBytes), spec.fileName, spec.source)
                        )
                    }
                    Muted(stringResource(R.string.model_recommend))
                    PrimaryButton(stringResource(R.string.model_pick), onPick, Modifier.testTag("model_pick"))
                }
            }
            model.result?.let { ResultCard(it, ::gb) }
            model.speed?.let { s ->
                AppCard {
                    SectionLabel(stringResource(R.string.model_speed_title))
                    StatRow(stringResource(R.string.model_backend), s.backend)
                    StatRow(stringResource(R.string.model_load), stringResource(R.string.model_ms, s.loadMs.toString()))
                    StatRow(
                        stringResource(R.string.model_first),
                        stringResource(R.string.model_ms, s.firstPieceMs.toString())
                    )
                    StatRow(
                        stringResource(R.string.model_rate),
                        String.format(locale, "%.1f", s.piecesPerSecond)
                    )
                    SectionLabel(stringResource(R.string.model_reply))
                    Text(
                        s.reply,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("model_reply")
                    )
                }
            }
            if (model.speedFailed) {
                Muted(stringResource(R.string.model_check_failed))
                // The library's own error, so a screenshot tells us what went wrong.
                model.speedError?.let { Muted(it, Modifier.testTag("model_error")) }
            }
            Spacer(Modifier.height(Spacing.section))
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.model_delete_title)) },
            text = { Text(stringResource(R.string.model_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text(stringResource(R.string.model_delete), color = LocalAppColors.current.blocked) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun ResultCard(result: InstallResult, gb: (Long) -> String) {
    when (result) {
        is InstallResult.Installed -> AppCard(accent = LocalAppColors.current.checked) {
            Muted(stringResource(R.string.model_installed, result.spec.displayName))
        }

        is InstallResult.Unknown -> AppCard(accent = LocalAppColors.current.blocked) {
            SectionLabel(stringResource(R.string.model_unknown_title))
            Muted(stringResource(R.string.model_unknown_body))
            result.sha256?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("model_hash"))
            }
        }

        is InstallResult.NoSpace -> AppCard(accent = LocalAppColors.current.blocked) {
            Muted(stringResource(R.string.model_no_space, gb(result.needed), gb(result.free)))
        }

        InstallResult.Cancelled -> Muted(stringResource(R.string.model_cancelled))

        InstallResult.Failed -> AppCard(accent = LocalAppColors.current.blocked) {
            Muted(stringResource(R.string.model_failed))
        }
    }
}
