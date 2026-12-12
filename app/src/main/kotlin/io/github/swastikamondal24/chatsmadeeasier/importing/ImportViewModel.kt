package io.github.swastikamondal24.chatsmadeeasier.importing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ActionResult
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.FinishResult
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportOptions
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportPipeline
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportProgress
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportResult
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportStage
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSummary
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.LocalDisplay
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.Rejection
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewAction
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewDecisions
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewSession
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.VerifiedConversation
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns one temporary import session and the screen state (step 9a).
 *
 * A ViewModel is an Android object that survives screen rotation (the
 * Activity is rebuilt, this is not) but not process death. That matches the
 * privacy rule: the chat lives in memory only, and if Android kills the app
 * the chat is gone and the person shares it again.
 *
 * Rules enforced here:
 * - One import at a time. Each run has a session id; a result from an older
 *   run (after Cancel or a second share) is ignored.
 * - Review actions carry the revision the screen showed; a stale one is
 *   rejected by the session and the screen refreshes.
 * - Nothing here can mark a conversation verified: only
 *   [ReviewSession.finish] or an import that passed outright does.
 * - Heavy work (import, scans) runs on [work], never on the main thread.
 *
 * Python analogy: a controller object with an observable `state` attribute;
 * the UI only reads `state` and calls methods.
 */
class ImportViewModel(
    private val pipeline: ImportPipeline = ImportPipeline(),
    private val work: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    /** How long the app may stay in the background before an open chat is discarded. */
    private val backgroundTimeoutMillis: Long = 5 * 60 * 1000L
) : ViewModel() {
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private var sessionId = 0L
    private var job: Job? = null
    private var cancelFlag = AtomicBoolean(false)
    private var source: ImportSource? = null
    private var pendingSource: ImportSource? = null
    private var options = ImportOptions(keepOriginals = true)
    private var review: ReviewSession? = null
    private var verified: VerifiedConversation? = null
    private var backgroundSince: Long? = null
    private val backStack = ArrayDeque<Screen>()

    /** True until anything happened; used to detect a restart after process death. */
    val isFresh: Boolean get() = sessionId == 0L && _state.value.screen == Screen.Home

    // ---- entry -----------------------------------------------------------

    /** A file arrived from the share sheet or the picker. */
    fun offer(newSource: ImportSource) {
        if (hasOpenChat()) {
            pendingSource = newSource
            _state.update { it.copy(confirmReplace = true) }
        } else {
            start(newSource)
        }
    }

    fun confirmReplace(replace: Boolean) {
        val next = pendingSource
        pendingSource = null
        _state.update { it.copy(confirmReplace = false) }
        if (replace && next != null) start(next)
    }

    fun refuseShare(refusal: ShareRefusal) {
        if (hasOpenChat()) return // never interrupt an open chat for a refused share
        show(Screen.Problem(ProblemKind.Share(refusal)), clearStack = true)
    }

    /** Android recreated the app after killing it: say so instead of silently showing an empty home. */
    fun noteRestart() {
        show(Screen.Problem(ProblemKind.Restarted), clearStack = true)
    }

    private fun start(newSource: ImportSource) {
        discardSession()
        source = newSource
        options = ImportOptions(keepOriginals = true)
        runImport()
    }

    private fun runImport() {
        val src = source ?: return
        val id = ++sessionId
        val cancelled = AtomicBoolean(false)
        cancelFlag = cancelled
        backStack.clear()
        _state.update { it.copy(screen = Screen.Importing(null, 0, false), session = null, view = ViewPrefs()) }
        var lastStage: ImportStage? = null
        var lastCount = 0
        val progress = ImportProgress { stage, count ->
            // Publishing every line would redraw the screen thousands of times a second.
            if (stage != lastStage || count - lastCount >= PROGRESS_STEP) {
                lastStage = stage
                lastCount = count
                if (id == sessionId && !cancelled.get()) {
                    _state.update { s -> s.copy(screen = Screen.Importing(stage, count, false)) }
                }
            }
        }
        job = viewModelScope.launch {
            val result = withContext(work) { pipeline.run(src, options, progress) { cancelled.get() } }
            if (id != sessionId) return@launch
            handle(result)
        }
    }

    private suspend fun handle(result: ImportResult) {
        when (result) {
            is ImportResult.Ready -> {
                source = null
                verified = result.conversation
                review = null
                publishSession(result.summary, result.display)
                show(Screen.Report, clearStack = true)
            }

            is ImportResult.ReviewRequired -> {
                source = null
                verified = null
                review = withContext(work) { result.pending.startReview() }
                publishSession(result.summary, result.display)
                show(Screen.Report, clearStack = true)
            }

            is ImportResult.NeedsDateOrder -> show(Screen.AskDateOrder(result.preview), clearStack = true)

            is ImportResult.NeedsTranscriptSelection -> show(Screen.AskTranscript(result.candidates), clearStack = true)

            is ImportResult.Unsupported -> fail(ProblemKind.Unsupported(result.reason))

            is ImportResult.Failed -> fail(ProblemKind.Failed(result.error))

            ImportResult.Cancelled -> {
                discardSession()
                show(Screen.Home, clearStack = true)
                notice(Notice.CANCELLED)
            }
        }
    }

    private fun fail(problem: ProblemKind) {
        discardSession()
        show(Screen.Problem(problem), clearStack = true)
    }

    fun answerDateOrder(order: DateOrder) {
        options = options.copy(dateOrder = order)
        runImport()
    }

    fun chooseTranscript(id: String) {
        options = options.copy(transcriptId = id)
        runImport()
    }

    fun cancelImport() {
        val screen = _state.value.screen
        if (screen is Screen.Importing) {
            cancelFlag.set(true)
            _state.update { it.copy(screen = screen.copy(cancelling = true)) }
        } else {
            // A question was showing: nothing is running, just drop the source.
            discardSession()
            show(Screen.Home, clearStack = true)
            notice(Notice.CANCELLED)
        }
    }

    // ---- review ----------------------------------------------------------

    fun act(action: ReviewAction) {
        val session = review ?: return
        val expected = _state.value.session?.review?.revision ?: return
        if (_state.value.busy) return // a double tap must not apply twice
        _state.update { it.copy(busy = true) }
        val id = sessionId
        viewModelScope.launch {
            val result = withContext(work) { session.apply(action, expected) }
            if (id != sessionId) return@launch
            refreshReview()
            _state.update { it.copy(busy = false) }
            when (result) {
                is ActionResult.Applied -> if (action == ReviewAction.Undo) notice(Notice.UNDONE)

                is ActionResult.Rejected -> notice(
                    when (result.reason) {
                        Rejection.CANNOT_MASK -> Notice.CANNOT_MASK
                        Rejection.NOT_ALLOWED -> Notice.NOT_ALLOWED
                        else -> Notice.CHANGED_REFRESHED
                    }
                )
            }
        }
    }

    /** Runs the full check. Only this can turn a reviewed chat into a verified one. */
    fun finishReview() {
        val session = review ?: return
        val expected = _state.value.session?.review?.revision ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        val id = sessionId
        viewModelScope.launch {
            val result = withContext(work) { session.finish(expected) }
            if (id != sessionId) return@launch
            when (result) {
                is FinishResult.Verified -> {
                    verified = result.conversation
                    refreshReview(decisions = result.decisions)
                    _state.update { it.copy(busy = false) }
                    show(Screen.Conversation, clearStack = false, replaceTop = true)
                    notice(Notice.CHECKS_COMPLETED)
                }

                is FinishResult.StillNeedsReview -> {
                    refreshReview()
                    _state.update { it.copy(busy = false) }
                    notice(Notice.STILL_NEEDS_REVIEW, result.remaining)
                }

                is FinishResult.Rejected, FinishResult.Cancelled -> {
                    refreshReview()
                    _state.update { it.copy(busy = false) }
                    notice(Notice.CHANGED_REFRESHED)
                }
            }
        }
    }

    // ---- display-only ------------------------------------------------------

    fun setMode(mode: ViewMode) = updateView { it.copy(mode = mode) }

    fun setRevealAll(on: Boolean) = updateView {
        it.copy(revealAll = on, revealed = if (on) it.revealed else emptySet())
    }

    fun inspect(alias: Alias?) = updateView { it.copy(inspecting = alias) }

    fun toggleReveal(alias: Alias) = updateView {
        it.copy(revealed = if (alias in it.revealed) it.revealed - alias else it.revealed + alias)
    }

    fun uncover(sequence: Long) = updateView { it.copy(uncovered = it.uncovered + sequence) }

    fun setDictionaryQuery(query: String) = updateView { it.copy(dictionaryQuery = query.take(MAX_QUERY)) }

    private fun updateView(change: (ViewPrefs) -> ViewPrefs) = _state.update { it.copy(view = change(it.view)) }

    // ---- navigation ----------------------------------------------------------

    fun open(screen: Screen) = show(screen, clearStack = false)

    /** System back. Returns false when the app should close (nothing to go back to). */
    fun back(): Boolean {
        val s = _state.value
        if (s.view.inspecting != null) {
            inspect(null)
            return true
        }
        return when (s.screen) {
            is Screen.Importing -> {
                cancelImport()
                true
            }

            Screen.Home -> false

            else -> {
                val previous = backStack.removeLastOrNull()
                if (previous != null) {
                    _state.update { it.copy(screen = previous) }
                } else {
                    // Leaving the chat: the screen confirms first when there is one (see AppRoot).
                    discardSession()
                    _state.update { it.copy(screen = Screen.Home) }
                }
                true
            }
        }
    }

    /**
     * True when system back would leave the open chat (and clear it from
     * memory). The screen asks before doing that.
     */
    fun backWouldCloseChat(): Boolean {
        val s = _state.value
        return s.session != null && s.view.inspecting == null && backStack.isEmpty() &&
            s.screen != Screen.Home && s.screen !is Screen.Importing
    }

    /** The person chose "Close chat": everything in memory is dropped. */
    fun closeChat() {
        discardSession()
        show(Screen.Home, clearStack = true)
    }

    fun clearNotice() = _state.update { it.copy(notice = null, noticeCount = 0) }

    // ---- lifecycle -----------------------------------------------------------

    fun onBackground() {
        backgroundSince = clock()
    }

    fun onForeground() {
        val since = backgroundSince ?: return
        backgroundSince = null
        if (hasOpenChat() && clock() - since >= backgroundTimeoutMillis) {
            discardSession()
            show(Screen.Problem(ProblemKind.Expired), clearStack = true)
        }
    }

    override fun onCleared() {
        discardSession()
    }

    // ---- helpers -------------------------------------------------------------

    fun hasOpenChat(): Boolean = _state.value.session != null || _state.value.screen is Screen.Importing ||
        _state.value.screen is Screen.AskDateOrder || _state.value.screen is Screen.AskTranscript

    private fun discardSession() {
        cancelFlag.set(true)
        job = null
        sessionId++
        source = null
        review = null
        verified = null
        backStack.clear()
        _state.update { it.copy(session = null, view = ViewPrefs(), busy = false) }
    }

    private suspend fun publishSession(summary: ImportSummary, display: LocalDisplay) {
        val r = review
        val snapshot = withContext(work) {
            if (r == null) {
                SessionState(summary, display, verified?.messages.orEmpty(), emptySet(), null, true, null)
            } else {
                SessionState(
                    summary,
                    display,
                    r.currentMessages(),
                    r.excludedSequences(),
                    ReviewState(r.revision, r.items(), r.remaining, r.decisions, r.canUndo),
                    false,
                    null
                )
            }
        }
        _state.update { it.copy(session = snapshot) }
    }

    private suspend fun refreshReview(decisions: ReviewDecisions? = null) {
        val r = review ?: return
        val current = _state.value.session ?: return
        val snapshot = withContext(work) {
            SessionState(
                current.summary,
                current.display,
                r.currentMessages(),
                r.excludedSequences(),
                ReviewState(r.revision, r.items(), r.remaining, r.decisions, r.canUndo),
                verified != null,
                decisions ?: current.decisions
            )
        }
        _state.update { it.copy(session = snapshot) }
    }

    private fun show(screen: Screen, clearStack: Boolean, replaceTop: Boolean = false) {
        val current = _state.value.screen
        if (clearStack) {
            backStack.clear()
        } else if (!replaceTop && current != screen && current !is Screen.Importing && current !is Screen.Problem) {
            backStack.addLast(current)
        }
        _state.update { it.copy(screen = screen) }
    }

    private fun notice(notice: Notice, count: Int = 0) = _state.update { it.copy(notice = notice, noticeCount = count) }

    companion object {
        private const val PROGRESS_STEP = 500
        private const val MAX_QUERY = 100
    }
}
