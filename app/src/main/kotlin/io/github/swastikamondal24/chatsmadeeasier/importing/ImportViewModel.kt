package io.github.swastikamondal24.chatsmadeeasier.importing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisInput
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.ChatStats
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
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ValueKind
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.VerifiedConversation
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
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
    private val backgroundTimeoutMillis: Long = 5 * 60 * 1000L,
    /** Saved-chat storage (step 9b). [ChatShelf.NONE] means viewing only. */
    private val shelf: ChatShelf = ChatShelf.NONE
) : ViewModel() {
    private val _state = MutableStateFlow(AppState(shelf = if (shelf.available) ShelfView.Loading else ShelfView.Off))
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
    private var pendingPreset: Destination? = null
    private var prepared: PreparedSave? = null
    private var shelfJob: Job? = null
    private var savedJob: Job? = null
    private var searchJob: Job? = null
    private var statsJob: Job? = null

    init {
        if (shelf.available) loadShelf()
    }

    /** True until anything happened; used to detect a restart after process death. */
    val isFresh: Boolean get() = sessionId == 0L && _state.value.screen == Screen.Home

    // ---- entry -----------------------------------------------------------

    /**
     * A file arrived from the share sheet or the picker. [preset] skips the
     * "where should it go" question (for example "Add a newer export" on a saved chat).
     */
    fun offer(newSource: ImportSource, preset: Destination? = null) {
        if (hasOpenChat()) {
            pendingSource = newSource
            pendingPreset = preset
            _state.update { it.copy(confirmReplace = true) }
        } else {
            start(newSource, preset)
        }
    }

    fun confirmReplace(replace: Boolean) {
        val next = pendingSource
        val preset = pendingPreset
        pendingSource = null
        pendingPreset = null
        _state.update { it.copy(confirmReplace = false) }
        if (replace && next != null) start(next, preset)
    }

    fun refuseShare(refusal: ShareRefusal) {
        if (hasOpenChat()) return // never interrupt an open chat for a refused share
        show(Screen.Problem(ProblemKind.Share(refusal)), clearStack = true)
    }

    /** Android recreated the app after killing it: say so instead of silently showing an empty home. */
    fun noteRestart() {
        show(Screen.Problem(ProblemKind.Restarted), clearStack = true)
    }

    private fun start(newSource: ImportSource, preset: Destination?) {
        discardSession()
        source = newSource
        when {
            !shelf.available -> chooseDestination(Destination.JustLook)
            preset != null -> chooseDestination(preset)
            else -> show(Screen.ChooseDestination, clearStack = true)
        }
    }

    /**
     * The person chose where the chat goes. For a saved chat the storage
     * prepares a ticket first, and the import runs with its options so that
     * people keep the tags they have in the saved chat (step 8b).
     */
    fun chooseDestination(destination: Destination) {
        if (source == null || _state.value.busy) return
        _state.update { it.copy(destination = destination) }
        if (!destination.saves) {
            prepared = null
            options = ImportOptions(keepOriginals = true)
            runImport()
            return
        }
        val id = sessionId
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = shelf.prepare(destination)
            if (id != sessionId) return@launch
            _state.update { it.copy(busy = false) }
            when (result) {
                is PrepareResult.Ready -> {
                    prepared = result.prepared
                    options = result.prepared.optionsFor(ImportOptions(keepOriginals = true))
                    runImport()
                }

                is PrepareResult.Failed -> {
                    show(Screen.ChooseDestination, clearStack = true)
                    notice(
                        if (result.failure ==
                            SaveFailure.NOT_FOUND
                        ) {
                            Notice.SAVED_CHAT_GONE
                        } else {
                            Notice.NOTHING_SAVED
                        }
                    )
                }

                is PrepareResult.Unavailable -> {
                    _state.update { it.copy(shelf = ShelfView.Problem(result.problem)) }
                    show(Screen.ChooseDestination, clearStack = true)
                }
            }
        }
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
                verified = result.conversation
                review = null
                publishSession(result.summary, result.display)
                show(Screen.Report, clearStack = true)
            }

            is ImportResult.ReviewRequired -> {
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

    // ---- saving (step 9b) ------------------------------------------------------

    /** Opens the save step and works out what saving would do. Writes nothing. */
    fun openSave() {
        val conversation = verified ?: return
        val p = prepared ?: return
        val session = _state.value.session ?: return
        _state.update {
            it.copy(
                save = SaveView(
                    p.destination,
                    leftOut = conversation.excludedMessages,
                    names = memberNames(session).size
                )
            )
        }
        show(Screen.SaveChat, clearStack = false)
        val id = sessionId
        viewModelScope.launch {
            val result = shelf.preview(p, conversation)
            if (id != sessionId) return@launch
            _state.update { s ->
                s.copy(
                    save = s.save?.copy(
                        plan = (result as? PlanResult.Ok)?.plan,
                        failure = (result as? PlanResult.Failed)?.failure
                    )
                )
            }
        }
    }

    /**
     * Saves the checked conversation. [replace] only after the person chose
     * "Replace the saved chat" for an export that does not line up.
     */
    fun save(replace: Boolean = false) {
        val conversation = verified ?: return
        val p = prepared ?: return
        val session = _state.value.session ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        val names = memberNames(session)
        val id = sessionId
        viewModelScope.launch {
            val result = shelf.save(p, conversation, replace, names)
            if (id != sessionId) return@launch
            _state.update { it.copy(busy = false) }
            when (result) {
                is SaveOutcome.Saved -> {
                    // The temporary session (originals included) is dropped once it is saved.
                    discardSession()
                    show(Screen.Home, clearStack = true)
                    if (_state.value.shelf !is ShelfView.Ready) loadShelf()
                    openSavedChat(result.chatId, fallbackTitle = names.values.joinToString(", "))
                    notice(Notice.SAVED, result.added)
                }

                is SaveOutcome.NotSaved -> _state.update { s -> s.copy(save = s.save?.copy(plan = result.plan)) }

                is SaveOutcome.Failed -> _state.update { s -> s.copy(save = s.save?.copy(failure = result.failure)) }
            }
        }
    }

    /** The export did not line up with the saved chat: import it again as a separate new chat. */
    fun saveAsSeparateChat() {
        val src = source ?: return
        discardSession()
        source = src
        chooseDestination(Destination.NewChat)
    }

    /** "Nothing new" or "already saved": go to the saved chat instead. */
    fun openSavedTarget() {
        val target = prepared?.destination as? Destination.Existing ?: return
        discardSession()
        show(Screen.Home, clearStack = true)
        openSavedChat(target.chatId)
    }

    /** Names of the people who sent messages, for the screen of the saved chat. Never other values. */
    private fun memberNames(session: SessionState): Map<Alias, String> =
        session.messages.mapNotNullTo(LinkedHashSet()) { it.senderAlias }
            .mapNotNull { alias ->
                session.display.reveal(alias)?.takeIf { it.kind == ValueKind.NAME }?.let { alias to it.value }
            }.toMap()

    // ---- saved chats (step 9b) -------------------------------------------------

    fun retryShelf() = loadShelf()

    private fun loadShelf() {
        if (!shelf.available) return
        shelfJob?.cancel()
        _state.update { it.copy(shelf = ShelfView.Loading) }
        shelfJob = viewModelScope.launch {
            when (val opened = shelf.open(create = false)) {
                ShelfOpen.NotCreated -> _state.update { it.copy(shelf = ShelfView.Empty) }

                is ShelfOpen.Problem -> _state.update { it.copy(shelf = ShelfView.Problem(opened.problem)) }

                ShelfOpen.Ready -> {
                    val chats = shelf.chats()
                    if (chats == null) {
                        _state.update { it.copy(shelf = ShelfView.Problem(ShelfProblem.TEMPORARY)) }
                    } else {
                        chats.collect { list ->
                            _state.update {
                                it.copy(shelf = if (list.isEmpty()) ShelfView.Empty else ShelfView.Ready(list))
                            }
                        }
                    }
                }
            }
        }
    }

    fun openSavedChat(chatId: ChatId, fallbackTitle: String = "") {
        val summary = (_state.value.shelf as? ShelfView.Ready)?.chats?.firstOrNull { it.chatId == chatId }
        savedJob?.cancel()
        _state.update {
            it.copy(
                saved = SavedChatView(
                    chatId,
                    summary?.title ?: fallbackTitle,
                    summary?.messages ?: 0,
                    summary?.needsCheck ?: false
                ),
                view = ViewPrefs(mode = ViewMode.MASKED)
            )
        }
        show(Screen.SavedChat, clearStack = false)
        savedJob = viewModelScope.launch {
            val names = shelf.memberNames(chatId)
            _state.update { s -> s.copy(saved = s.saved?.takeIf { it.chatId == chatId }?.copy(names = names)) }
            loadPage(chatId)
        }
    }

    /** Next page of the open saved chat, when the list nears its end. */
    fun loadMoreSaved() {
        val v = _state.value.saved ?: return
        if (v.loading || v.endReached || v.failed) return
        _state.update { s -> s.copy(saved = s.saved?.copy(loading = true)) }
        savedJob = viewModelScope.launch { loadPage(v.chatId) }
    }

    private suspend fun loadPage(chatId: ChatId) {
        val v0 = _state.value.saved
        val from = v0?.messages?.lastOrNull()?.sequence?.plus(1) ?: v0?.startSequence ?: 0L
        val page = shelf.page(chatId, from, SAVED_PAGE)
        _state.update { s ->
            val v = s.saved?.takeIf { it.chatId == chatId } ?: return@update s
            s.copy(
                saved = if (page == null) {
                    v.copy(loading = false, failed = true)
                } else {
                    v.copy(messages = v.messages + page, loading = false, endReached = page.size < SAVED_PAGE)
                }
            )
        }
    }

    // ---- search and statistics (step 11) ---------------------------------------

    fun openSavedSearch() = _state.update { s ->
        s.copy(saved = s.saved?.copy(search = s.saved.search ?: SearchView()))
    }

    fun closeSavedSearch() {
        searchJob?.cancel()
        _state.update { s -> s.copy(saved = s.saved?.copy(search = null)) }
    }

    fun setSavedSearchQuery(query: String) = _state.update { s ->
        s.copy(saved = s.saved?.copy(search = s.saved.search?.copy(query = query.take(MAX_QUERY))))
    }

    /**
     * Searches the open saved chat's masked text. A member's saved name finds
     * their tag too (the text holds PERSON_2, not "Ravi"), so typing a name works.
     */
    fun runSavedSearch() {
        val v = _state.value.saved ?: return
        val query = v.search?.query?.trim().orEmpty()
        if (query.isEmpty()) return
        searchJob?.cancel()
        _state.update { s ->
            s.copy(saved = s.saved?.copy(search = s.saved.search?.copy(loading = true, failed = false)))
        }
        searchJob = viewModelScope.launch {
            val needles =
                listOf(query) + v.names.filterValues { it.contains(query, ignoreCase = true) }.keys.map { it.value }
            var failed = false
            val found = needles.flatMap { needle ->
                shelf.search(v.chatId, needle)
                    ?: emptyList<SavedMessage>().also { failed = true }
            }
                .distinctBy { it.sequence }
                .sortedByDescending { it.sequence }
                .take(MAX_RESULTS)
            _state.update { s ->
                val cur = s.saved?.takeIf { it.chatId == v.chatId } ?: return@update s
                s.copy(saved = cur.copy(search = cur.search?.copy(results = found, loading = false, failed = failed)))
            }
        }
    }

    /** Opens the chat at a search result, with a few messages of context before it. */
    fun openSearchResult(sequence: Long) =
        restartSavedAt((sequence - CONTEXT_BEFORE).coerceAtLeast(0), focus = sequence)

    /** Back to the first message after opening a search result. */
    fun savedFromStart() = restartSavedAt(0, focus = null)

    private fun restartSavedAt(start: Long, focus: Long?) {
        val v = _state.value.saved ?: return
        savedJob?.cancel()
        searchJob?.cancel()
        _state.update {
            it.copy(
                saved = v.copy(
                    messages = emptyList(),
                    startSequence = start,
                    focus = focus,
                    endReached = false,
                    loading = true,
                    failed = false,
                    search = null
                )
            )
        }
        savedJob = viewModelScope.launch { loadPage(v.chatId) }
    }

    /** The screen has scrolled to the focused message. */
    fun focusShown() = _state.update { s -> s.copy(saved = s.saved?.copy(focus = null)) }

    /**
     * Statistics of what is open: a saved chat (read from storage) or the
     * temporary chat once its checks are complete. Never of a chat that still
     * needs review: there is no VerifiedConversation yet.
     */
    fun openStatistics() {
        val s = _state.value
        val savedView = s.saved
        val conversation = verified
        statsJob?.cancel()
        if (s.screen == Screen.SavedChat && savedView != null) {
            _state.update { it.copy(stats = StatsView(savedView.title, savedView.names)) }
            show(Screen.Statistics, clearStack = false)
            statsJob = viewModelScope.launch {
                val r = shelf.statistics(savedView.chatId, savedView.needsCheck)
                _state.update { st ->
                    st.copy(
                        stats = st.stats?.copy(
                            loading = false,
                            stats = (r as? StatsResult.Ready)?.stats,
                            needsCheck = r == StatsResult.NeedsCheck,
                            failed = r == StatsResult.Failed
                        )
                    )
                }
            }
        } else if (conversation != null && s.session != null) {
            val names = memberNames(s.session)
            _state.update { it.copy(stats = StatsView("", names)) }
            show(Screen.Statistics, clearStack = false)
            val id = sessionId
            statsJob = viewModelScope.launch {
                val stats = withContext(work) { ChatStats.of(AnalysisInput.of(conversation)) }
                if (id != sessionId) return@launch
                _state.update { st -> st.copy(stats = st.stats?.copy(loading = false, stats = stats)) }
            }
        }
    }

    fun deleteSaved(chatId: ChatId) {
        viewModelScope.launch {
            val deleted = shelf.delete(chatId)
            if (_state.value.saved?.chatId == chatId) closeSaved()
            notice(if (deleted) Notice.DELETED else Notice.DELETE_FAILED)
        }
    }

    /** Deletes every saved chat and the storage key. The person confirmed by typing. */
    fun deleteAllSaved() {
        shelfJob?.cancel()
        closeSaved()
        viewModelScope.launch {
            val done = shelf.deleteAll()
            notice(if (done) Notice.DELETED_ALL else Notice.DELETE_FAILED)
            loadShelf()
        }
    }

    private fun closeSaved() {
        savedJob?.cancel()
        savedJob = null
        searchJob?.cancel()
        statsJob?.cancel()
        _state.update { it.copy(saved = null, stats = null, view = ViewPrefs()) }
        val screen = _state.value.screen
        val onSavedScreen = screen == Screen.SavedChat || (screen == Screen.Statistics && _state.value.session == null)
        if (onSavedScreen) show(Screen.Home, clearStack = true)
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

            Screen.SavedChat -> {
                closeSaved()
                true
            }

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
        if (clock() - since < backgroundTimeoutMillis) return
        if (hasOpenChat()) {
            discardSession()
            show(Screen.Problem(ProblemKind.Expired), clearStack = true)
        } else if (_state.value.saved != null) {
            // The saved chat stays saved; only what was on screen is dropped from memory.
            closeSaved()
            notice(Notice.CLOSED_FOR_PRIVACY)
        }
    }

    override fun onCleared() {
        discardSession()
    }

    // ---- helpers -------------------------------------------------------------

    fun hasOpenChat(): Boolean = _state.value.session != null || _state.value.screen is Screen.Importing ||
        _state.value.screen is Screen.AskDateOrder || _state.value.screen is Screen.AskTranscript ||
        _state.value.screen == Screen.ChooseDestination

    private fun discardSession() {
        cancelFlag.set(true)
        job = null
        sessionId++
        source = null
        review = null
        verified = null
        prepared = null
        savedJob?.cancel()
        savedJob = null
        searchJob?.cancel()
        statsJob?.cancel()
        backStack.clear()
        _state.update {
            it.copy(
                session = null,
                view = ViewPrefs(),
                busy = false,
                save = null,
                saved = null,
                stats = null,
                destination = Destination.JustLook
            )
        }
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
        private const val SAVED_PAGE = 500
        private const val MAX_RESULTS = 200
        private const val CONTEXT_BEFORE = 5L
    }
}
