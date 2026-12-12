package io.github.swastikamondal24.chatsmadeeasier.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.importing.ImportViewModel
import io.github.swastikamondal24.chatsmadeeasier.importing.Notice
import io.github.swastikamondal24.chatsmadeeasier.importing.Screen
import io.github.swastikamondal24.chatsmadeeasier.importing.UriImportSource
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ConversationScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.DateOrderScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.DictionaryScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.HomeScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.InsightsScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ProblemScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ProgressScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ReportScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ReviewScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.TranscriptScreen

/**
 * MIME types offered in the file picker. Only a filter for convenience: the
 * import checks the real bytes, so a wrongly labelled file is still refused.
 */
private val PICKER_TYPES =
    arrayOf("text/*", "application/zip", "application/x-zip-compressed", "application/octet-stream")

/**
 * The whole UI: picks the screen from [ImportViewModel.state] and wires
 * buttons to view-model calls. No navigation library: the screen is a value
 * in state, and system back goes through [ImportViewModel.back].
 */
@Composable
fun AppRoot(vm: ImportViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.contentResolver
    // The system file picker. It grants read access to the one file chosen, so no storage permission is needed.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.offer(UriImportSource(resolver, uri))
    }
    val openPicker = { picker.launch(PICKER_TYPES) }
    var confirmClose by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    BackHandler(enabled = state.screen != Screen.Home) {
        if (vm.backWouldCloseChat()) confirmClose = true else vm.back()
    }

    val noticeText = noticeText(state.notice, state.noticeCount)
    LaunchedEffect(state.notice, state.noticeCount) {
        if (noticeText != null) {
            snackbar.showSnackbar(noticeText)
            vm.clearNotice()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            val session = state.session
            val requestClose = { confirmClose = true }
            when (val screen = state.screen) {
                Screen.Home -> HomeScreen(onOpenExport = openPicker)

                is Screen.Importing -> ProgressScreen(screen, vm::cancelImport)

                is Screen.AskDateOrder -> DateOrderScreen(screen.preview, vm::answerDateOrder, vm::cancelImport)

                is Screen.AskTranscript -> TranscriptScreen(screen.candidates, vm::chooseTranscript, vm::cancelImport)

                is Screen.Problem -> ProblemScreen(screen.problem, onOpenAnother = openPicker, onHome = vm::closeChat)

                Screen.Report -> if (session != null) {
                    ReportScreen(
                        session,
                        onReview = { vm.open(Screen.Review) },
                        onView = { vm.open(Screen.Conversation) },
                        onInsights = { vm.open(Screen.Insights) },
                        onClose = requestClose
                    )
                }

                Screen.Review -> if (session != null) {
                    ReviewScreen(
                        session,
                        state.view,
                        state.busy,
                        onAction = vm::act,
                        onUncover = vm::uncover,
                        onFinish = vm::finishReview,
                        onBack = { vm.back() }
                    )
                }

                Screen.Conversation -> if (session != null) {
                    ConversationScreen(
                        session,
                        state.view,
                        onMode = vm::setMode,
                        onRevealAll = vm::setRevealAll,
                        onAlias = vm::inspect,
                        onToggleReveal = vm::toggleReveal,
                        onUncover = vm::uncover,
                        onReview = { vm.open(Screen.Review) },
                        onDictionary = { vm.open(Screen.Dictionary) },
                        onBack = { if (vm.backWouldCloseChat()) confirmClose = true else vm.back() }
                    )
                }

                Screen.Dictionary -> if (session != null) {
                    DictionaryScreen(session, state.view, vm::setDictionaryQuery, vm::toggleReveal, onBack = {
                        vm.back()
                    })
                }

                Screen.Insights -> if (session != null) {
                    InsightsScreen(session, onDictionary = { vm.open(Screen.Dictionary) }, onBack = { vm.back() })
                }
            }
        }
    }

    if (state.confirmReplace) {
        AlertDialog(
            onDismissRequest = { vm.confirmReplace(false) },
            title = { Text(stringResource(R.string.replace_title)) },
            text = { Text(stringResource(R.string.replace_body)) },
            confirmButton = {
                TextButton(onClick = { vm.confirmReplace(true) }) { Text(stringResource(R.string.replace_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { vm.confirmReplace(false) }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text(stringResource(R.string.close_title)) },
            text = { Text(stringResource(R.string.close_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClose = false
                    vm.closeChat()
                }) { Text(stringResource(R.string.close_chat)) }
            },
            dismissButton = { TextButton(onClick = { confirmClose = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@Composable
private fun noticeText(notice: Notice?, count: Int): String? = when (notice) {
    null -> null
    Notice.CANCELLED -> stringResource(R.string.notice_cancelled)
    Notice.STILL_NEEDS_REVIEW -> pluralStringResource(R.plurals.notice_still_open, count, count)
    Notice.CHANGED_REFRESHED -> stringResource(R.string.notice_refreshed)
    Notice.CANNOT_MASK -> stringResource(R.string.notice_cannot_mask)
    Notice.NOT_ALLOWED -> stringResource(R.string.notice_not_allowed)
    Notice.UNDONE -> stringResource(R.string.notice_undone)
    Notice.CHECKS_COMPLETED -> stringResource(R.string.notice_checks_completed)
}
