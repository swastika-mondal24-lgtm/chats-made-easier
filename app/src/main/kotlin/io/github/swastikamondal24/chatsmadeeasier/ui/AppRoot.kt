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
import io.github.swastikamondal24.chatsmadeeasier.importing.Destination
import io.github.swastikamondal24.chatsmadeeasier.importing.ImportViewModel
import io.github.swastikamondal24.chatsmadeeasier.importing.Notice
import io.github.swastikamondal24.chatsmadeeasier.importing.Screen
import io.github.swastikamondal24.chatsmadeeasier.importing.ShelfView
import io.github.swastikamondal24.chatsmadeeasier.importing.UriImportSource
import io.github.swastikamondal24.chatsmadeeasier.model.modelFileOf
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.AssistActions
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.AssistScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ConversationScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.DateOrderScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.DestinationScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.DictionaryScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.FindActions
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.HomeScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.InsightsScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ModelScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ProblemScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ProgressScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ReportScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.ReviewScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.SaveScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.SavedChatScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.SearchActions
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.SearchScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.SettingsScreen
import io.github.swastikamondal24.chatsmadeeasier.ui.screens.StatisticsScreen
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
    // Set when the picker was opened from a saved chat ("Add a newer export"), so the import goes there.
    var pickFor by remember { mutableStateOf<Destination?>(null) }
    // Step 12: the model file has no standard type, so the picker shows every file.
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.installModel(modelFileOf(resolver, uri))
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.offer(UriImportSource(resolver, uri), pickFor)
        pickFor = null
    }
    val openPicker = {
        pickFor = null
        picker.launch(PICKER_TYPES)
    }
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
                Screen.Model -> ModelScreen(
                    state.model,
                    onPick = { modelPicker.launch(arrayOf("*/*")) },
                    onCancel = vm::cancelModelInstall,
                    onDelete = vm::deleteModel,
                    onCheck = vm::checkModelSpeed,
                    onBack = { vm.back() }
                )

                Screen.Home -> HomeScreen(
                    onOpenExport = openPicker,
                    shelf = state.shelf,
                    onOpenChat = { vm.openSavedChat(it) },
                    onRetry = vm::retryShelf,
                    onDeleteAll = vm::deleteAllSaved,
                    onSettings = vm::openSettings
                )

                Screen.Settings -> SettingsScreen(
                    model = state.model,
                    hasModelSupport = vm.hasModelSupport,
                    hasChats = state.shelf is ShelfView.Ready,
                    onModel = vm::openModel,
                    onDeleteAll = vm::deleteAllSaved,
                    onBack = { vm.back() }
                )

                Screen.ChooseDestination -> DestinationScreen(
                    state.shelf,
                    state.busy,
                    vm::chooseDestination,
                    vm::cancelImport
                )

                Screen.SaveChat -> state.save?.let { save ->
                    SaveScreen(
                        save,
                        state.busy,
                        onSave = { vm.save() },
                        onReplace = { vm.save(replace = true) },
                        onSeparate = vm::saveAsSeparateChat,
                        onOpenSaved = vm::openSavedTarget,
                        onBack = { vm.back() },
                        onName = vm::setSaveName
                    )
                }

                Screen.SavedChat -> state.saved?.let { saved ->
                    SavedChatScreen(
                        saved,
                        state.view,
                        onRevealAll = vm::setRevealAll,
                        onAlias = vm::inspect,
                        onLoadMore = vm::loadMoreSaved,
                        onAddExport = {
                            pickFor = Destination.Existing(saved.chatId)
                            picker.launch(PICKER_TYPES)
                        },
                        onDelete = { vm.deleteSaved(saved.chatId) },
                        onBack = { vm.back() },
                        onStatistics = vm::openStatistics,
                        search = SearchActions(
                            onOpen = { vm.openSearch() },
                            onFromStart = vm::savedFromStart,
                            onFocusShown = vm::focusShown
                        ),
                        onAssist = if (vm.hasModelSupport) vm::openAssist else null,
                        onRename = vm::renameSaved
                    )
                }

                Screen.Statistics -> state.stats?.let {
                    StatisticsScreen(
                        it,
                        onBack = { vm.back() },
                        onPeriod = vm::setStatsPeriod,
                        onMe = vm::setMe,
                        onFind = vm::openSearch
                    )
                }

                Screen.Search -> state.find?.let {
                    SearchScreen(
                        it,
                        state.view,
                        FindActions(
                            onQuery = vm::setFindQuery,
                            onRun = vm::runFind,
                            onFilter = vm::setFindFilter,
                            onSender = vm::setFindSender,
                            onPeriod = vm::setFindPeriod,
                            onMe = vm::setMe,
                            onOpenResult = vm::openFindResult,
                            onBack = { vm.back() }
                        )
                    )
                }

                Screen.Assist -> state.assist?.let {
                    AssistScreen(
                        it,
                        AssistActions(
                            onTab = vm::setAssistTab,
                            onPeriod = vm::setAssistPeriod,
                            onQuestion = vm::setAssistQuestion,
                            onIntent = vm::setAssistIntent,
                            onRequest = vm::setAssistRequest,
                            onTasks = vm::setAssistTasks,
                            onMe = vm::setAssistMe,
                            onExclude = vm::toggleAssistExcluded,
                            onRun = vm::runAssist,
                            onStop = vm::stopAssist,
                            onShare = vm::shareWork,
                            onFindTasks = vm::findAssistTasks,
                            onGoal = vm::setAssistGoal,
                            onRule = vm::setAssistRule,
                            onCriterion = vm::setAssistCriterion,
                            onSplitGoal = vm::splitAssistGoal,
                            onMoveTask = vm::moveAssistTask,
                            onOpenSource = vm::openFindResult,
                            onOpenModel = vm::openModel,
                            onAllowCloud = vm::allowCloud,
                            onRefuseCloud = vm::refuseCloud,
                            onBack = { vm.back() }
                        )
                    )
                }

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
                        onClose = requestClose,
                        onSave = if (state.destination.saves) vm::openSave else null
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
                        onBack = { if (vm.backWouldCloseChat()) confirmClose = true else vm.back() },
                        onSave = if (state.destination.saves) vm::openSave else null,
                        onStatistics = vm::openStatistics,
                        onSearch = { vm.openSearch() },
                        onAssist = if (vm.hasModelSupport) vm::openAssist else null,
                        focus = state.conversationFocus,
                        onFocusShown = vm::conversationFocusShown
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
    Notice.SAVED -> pluralStringResource(R.plurals.notice_saved, count, count)
    Notice.NOTHING_SAVED -> stringResource(R.string.notice_nothing_saved)
    Notice.DELETED -> stringResource(R.string.notice_deleted)
    Notice.DELETED_ALL -> stringResource(R.string.notice_deleted_all)
    Notice.DELETE_FAILED -> stringResource(R.string.notice_delete_failed)
    Notice.CLOSED_FOR_PRIVACY -> stringResource(R.string.notice_closed_privacy)
    Notice.SAVED_CHAT_GONE -> stringResource(R.string.notice_saved_chat_gone)
    Notice.CANCELLED -> stringResource(R.string.notice_cancelled)
    Notice.STILL_NEEDS_REVIEW -> pluralStringResource(R.plurals.notice_still_open, count, count)
    Notice.CHANGED_REFRESHED -> stringResource(R.string.notice_refreshed)
    Notice.CANNOT_MASK -> stringResource(R.string.notice_cannot_mask)
    Notice.NOT_ALLOWED -> stringResource(R.string.notice_not_allowed)
    Notice.UNDONE -> stringResource(R.string.notice_undone)
    Notice.CHECKS_COMPLETED -> stringResource(R.string.notice_checks_completed)
    Notice.RENAME_FAILED -> stringResource(R.string.notice_rename_failed)
}
