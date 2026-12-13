package io.github.swastikamondal24.chatsmadeeasier.importing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisInput
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.ChatFinder
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.ChatStats
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.FindFilter
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.FindQuery
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Period
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.VerifiedWhenSaved
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Assistant
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Criterion
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Read
import io.github.swastikamondal24.chatsmadeeasier.core.assist.TextGenerator
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Why
import io.github.swastikamondal24.chatsmadeeasier.core.assist.WorkShare
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.CloudException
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
import io.github.swastikamondal24.chatsmadeeasier.core.llm.GenerateOptions
import io.github.swastikamondal24.chatsmadeeasier.core.llm.LocalModel
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.model.ModelFile
import io.github.swastikamondal24.chatsmadeeasier.model.ModelManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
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
    private val shelf: ChatShelf = ChatShelf.NONE,
    /** The on-device model (step 12). [ModelManager.NONE] means none in this build. */
    private val models: ModelManager = ModelManager.NONE,
    /** Cloud AI, when the person turned it on (step 14a, ADR 0024). [CloudAccess.NONE] keeps all on the phone. */
    private val cloud: CloudAccess = CloudAccess.NONE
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
    private var findJob: Job? = null
    private var statsJob: Job? = null

    // Step 11: the open chat's masked messages for search and statistics, and
    // who the person said they are. Memory only; dropped with the chat.
    private var chatMessages: List<AnalysisMessage>? = null

    /** Names and links of the checked temporary chat, worked out once (step 13c). */
    private var valuesCache: Pair<SessionState, Map<Alias, String>>? = null
    private var me: Alias? = null
    private var modelJob: Job? = null
    private val modelCancel = AtomicBoolean(false)

    // Step 13: the model loaded for Assist (hundreds of MB of native memory),
    // held only while the Assist screen is open.
    private var assistModel: LocalModel? = null
    private var assistLoad: Job? = null
    private var assistJob: Job? = null

    // Step 14a: a run waiting for the person's agreement to use cloud AI.
    private var pendingCloudRun: (() -> Unit)? = null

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
        val values = shownValues(session)
        _state.update {
            it.copy(
                save = SaveView(
                    p.destination,
                    leftOut = conversation.excludedMessages,
                    names = values.keys.count { a -> a.category == PERSON },
                    links = values.keys.count { a -> a.category == URL },
                    defaultTitle = defaultChatTitle(memberNames(session), fallback = "")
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

    /** Step 13c: the person's own name for the chat being saved. */
    fun setSaveName(name: String) =
        _state.update { it.copy(save = it.save?.copy(chatName = name.replace('\n', ' ').take(MAX_CHAT_NAME_CHARS))) }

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
        // Values of members are saved with the members; the rest (people mentioned, links) apart.
        val extras = SaveExtras(
            memberNames = names,
            shownValues = shownValues(session) - names.keys,
            chatName = _state.value.save?.chatName?.trim()?.ifBlank { null }
        )
        val id = sessionId
        viewModelScope.launch {
            val result = shelf.save(p, conversation, replace, extras)
            if (id != sessionId) return@launch
            _state.update { it.copy(busy = false) }
            when (result) {
                is SaveOutcome.Saved -> {
                    // The temporary session (originals included) is dropped once it is saved.
                    discardSession()
                    show(Screen.Home, clearStack = true)
                    if (_state.value.shelf !is ShelfView.Ready) loadShelf()
                    openSavedChat(
                        result.chatId,
                        fallbackTitle = extras.chatName ?: defaultChatTitle(names, fallback = "")
                    )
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

    /**
     * Step 13c (ADR 0021): what the screen may put back over tags in the
     * checked temporary chat: names of members and of people mentioned, and
     * links, from the messages that were kept. Never phone numbers, emails, ID
     * numbers or secrets. Worked out once per session (a regex pass over the chat).
     */
    private fun shownValues(session: SessionState): Map<Alias, String> {
        valuesCache?.let { (cached, values) -> if (cached === session) return values }
        val kept = session.messages.filter { it.sequence !in session.excluded }
        val values = session.display.namesAndLinks(kept.map { it.maskedText }, kept.mapNotNull { it.senderAlias })
        valuesCache = session to values
        return values
    }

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
                                it.copy(
                                    shelf = if (list.isEmpty()) ShelfView.Empty else ShelfView.Ready(list),
                                    // A rename shows at once in the open chat too.
                                    saved = it.saved?.let { v ->
                                        list.firstOrNull { c -> c.chatId == v.chatId }
                                            ?.let { c -> v.copy(title = c.title, customName = c.customName) } ?: v
                                    }
                                )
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
        forgetChatTools()
        _state.update {
            it.copy(
                saved = SavedChatView(
                    chatId,
                    summary?.title ?: fallbackTitle,
                    summary?.messages ?: 0,
                    summary?.needsCheck ?: false,
                    customName = summary?.customName
                ),
                view = ViewPrefs(mode = ViewMode.MASKED)
            )
        }
        show(Screen.SavedChat, clearStack = false)
        savedJob = viewModelScope.launch {
            val names = shelf.memberNames(chatId)
            // Members' names win over anything stored apart for the same tag.
            val values = shelf.shownValues(chatId) + names
            _state.update { s ->
                s.copy(saved = s.saved?.takeIf { it.chatId == chatId }?.copy(names = names, values = values))
            }
            loadPage(chatId)
        }
    }

    /**
     * Step 13c: gives the open saved chat the person's own name; blank goes
     * back to the default title. The list and the open chat update from the
     * stored row, so a failed write changes nothing on screen.
     */
    fun renameSaved(name: String) {
        val chatId = _state.value.saved?.chatId ?: return
        viewModelScope.launch {
            if (!shelf.rename(chatId, name.replace('\n', ' ').trim().take(MAX_CHAT_NAME_CHARS))) {
                notice(Notice.RENAME_FAILED)
            }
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

    /**
     * Masked messages of what is open (the saved chat, else the checked
     * temporary chat), read once and kept only while that chat is open.
     * Null when nothing checked is open or storage failed.
     */
    private suspend fun openMessages(): List<AnalysisMessage>? {
        chatMessages?.let { return it }
        val saved = _state.value.saved
        val conversation = verified
        val id = sessionId
        val loaded = when {
            saved != null -> shelf.allMessages(saved.chatId)
            conversation != null -> withContext(work) { AnalysisInput.of(conversation).messages }
            else -> null
        }
        // Only keep it if the same chat is still open.
        if (id == sessionId && _state.value.saved?.chatId == saved?.chatId) chatMessages = loaded
        return loaded
    }

    /** Names for what is open, or null when no checked chat is open. */
    private fun openNames(s: AppState): Map<Alias, String>? = when {
        s.saved != null -> s.saved.names
        verified != null && s.session != null -> memberNames(s.session)
        else -> null
    }

    /** Names and links for what is open (step 13c), or null when no checked chat is open. */
    private fun openValues(s: AppState): Map<Alias, String>? = when {
        s.saved != null -> s.saved.values
        verified != null && s.session != null -> shownValues(s.session)
        else -> null
    }

    /**
     * Statistics of what is open: a saved chat or the temporary chat once its
     * checks are complete. Never of a chat that still needs review (there is no
     * VerifiedConversation yet) or a saved chat marked "Check again".
     */
    fun openStatistics() {
        val s = _state.value
        val names = openNames(s) ?: return
        _state.update { it.copy(stats = StatsView(s.saved?.title.orEmpty(), names, me = me)) }
        show(Screen.Statistics, clearStack = false)
        refreshStats()
    }

    /** All, last 30 days, 7 days or 24 hours, counted back from the last message. */
    fun setStatsPeriod(period: Period) {
        _state.update { it.copy(stats = it.stats?.copy(period = period, loading = true)) }
        refreshStats()
    }

    /** "Which one is you?": enables "mentions of you". Kept in memory while the chat is open; null forgets it. */
    fun setMe(alias: Alias?) {
        me = alias
        _state.update {
            it.copy(stats = it.stats?.copy(me = alias, loading = true), find = it.find?.copy(me = alias))
        }
        refreshStats()
        if (_state.value.find?.filter == FindFilter.MENTIONS) runFind()
    }

    @OptIn(VerifiedWhenSaved::class)
    private fun refreshStats() {
        val view = _state.value.stats ?: return
        val saved = _state.value.saved
        val conversation = verified
        val id = sessionId
        statsJob?.cancel()
        statsJob = viewModelScope.launch {
            val messages = openMessages()
            // The two doors of ADR 0017: a VerifiedConversation, or saved messages not marked "Check again".
            val input = when {
                messages == null -> null
                saved != null -> AnalysisInput.ofSaved(messages, needsReverification = saved.needsCheck)
                conversation != null -> AnalysisInput.of(conversation)
                else -> null
            }
            val result = input?.let {
                withContext(work) {
                    Triple(
                        ChatStats.of(it.within(view.period)),
                        ChatFinder.found(it.messages, view.period, view.me),
                        it.messages.mapNotNullTo(LinkedHashSet()) { m -> m.senderAlias }.toList()
                    )
                }
            }
            if (id != sessionId) return@launch
            _state.update { st ->
                st.copy(
                    stats = st.stats?.copy(
                        loading = false,
                        stats = result?.first,
                        found = result?.second,
                        members = result?.third.orEmpty(),
                        needsCheck = messages != null && input == null,
                        failed = messages == null
                    )
                )
            }
        }
    }

    /** Opens search; from the statistics screen a "found" row opens it with that filter and period. */
    fun openSearch(filter: FindFilter = FindFilter.ALL) {
        val s = _state.value
        val names = openNames(s) ?: return
        val period = if (s.screen == Screen.Statistics) s.stats?.period ?: Period.ALL else Period.ALL
        val values = openValues(s) ?: names
        _state.update { it.copy(find = FindView(names, values, filter = filter, period = period, me = me)) }
        show(Screen.Search, clearStack = false)
        runFind()
    }

    fun setFindQuery(query: String) = _state.update { it.copy(find = it.find?.copy(query = query.take(MAX_QUERY))) }

    fun setFindFilter(filter: FindFilter) = changeFind { it.copy(filter = filter) }

    fun setFindSender(sender: Alias?) = changeFind { it.copy(sender = sender) }

    fun setFindPeriod(period: Period) = changeFind { it.copy(period = period) }

    private fun changeFind(change: (FindView) -> FindView) {
        _state.update { it.copy(find = it.find?.let(change)) }
        runFind()
    }

    /**
     * Runs the search on the open chat's masked messages in memory. A member's
     * name also finds their tag (the text says PERSON_2, not "Ravi").
     * Search is display, not analysis, so it also works on a saved chat marked
     * "Check again" (ADR 0017).
     */
    fun runFind() {
        val view = _state.value.find ?: return
        val id = sessionId
        findJob?.cancel()
        if (view.ready) _state.update { it.copy(find = it.find?.copy(loading = true, failed = false)) }
        findJob = viewModelScope.launch {
            val messages = openMessages()
            val found = if (messages != null && view.ready) {
                withContext(work) {
                    ChatFinder.find(
                        messages,
                        FindQuery(view.query, view.filter, view.sender, view.period, view.me),
                        view.names
                    )
                }
            } else {
                null
            }
            if (id != sessionId) return@launch
            _state.update { st ->
                st.copy(
                    find = st.find?.copy(
                        members = messages?.mapNotNullTo(LinkedHashSet()) { it.senderAlias }?.toList().orEmpty(),
                        results = found?.matches?.map {
                            SavedMessage(it.sequence, it.dateTime, it.senderAlias, it.kind, it.maskedText)
                        },
                        total = found?.total ?: 0,
                        loading = false,
                        failed = messages == null
                    )
                )
            }
        }
    }

    /** Opens the chat at a search result: a saved chat reloads from just before it, the temporary one scrolls. */
    fun openFindResult(sequence: Long) {
        if (_state.value.screen == Screen.Assist) releaseAssistModel()
        if (_state.value.saved != null) {
            backTo(Screen.SavedChat)
            restartSavedAt((sequence - CONTEXT_BEFORE).coerceAtLeast(0), focus = sequence)
        } else {
            backTo(Screen.Conversation)
            _state.update { it.copy(conversationFocus = sequence) }
        }
    }

    /** The temporary chat has scrolled to the search result. */
    fun conversationFocusShown() = _state.update { it.copy(conversationFocus = null) }

    /** Back to the first message after opening a search result. */
    fun savedFromStart() = restartSavedAt(0, focus = null)

    private fun restartSavedAt(start: Long, focus: Long?) {
        val v = _state.value.saved ?: return
        savedJob?.cancel()
        _state.update {
            it.copy(
                saved = v.copy(
                    messages = emptyList(),
                    startSequence = start,
                    focus = focus,
                    endReached = false,
                    loading = true,
                    failed = false
                )
            )
        }
        savedJob = viewModelScope.launch { loadPage(v.chatId) }
    }

    /** The screen has scrolled to the focused message. */
    fun focusShown() = _state.update { s -> s.copy(saved = s.saved?.copy(focus = null)) }

    /** Pops screens until [target] shows (search result: back to the chat, past statistics). */
    private fun backTo(target: Screen) {
        while (backStack.isNotEmpty() && backStack.last() != target) backStack.removeLast()
        backStack.removeLastOrNull()
        _state.update { it.copy(screen = target) }
    }

    private fun forgetChatTools() {
        findJob?.cancel()
        statsJob?.cancel()
        releaseAssistModel()
        chatMessages = null
        me = null
        _state.update { it.copy(assist = null) }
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
        forgetChatTools()
        _state.update { it.copy(saved = null, stats = null, find = null, view = ViewPrefs()) }
        val screen = _state.value.screen
        val onTool = screen == Screen.Statistics || screen == Screen.Search || screen == Screen.Assist
        val onSavedScreen = screen == Screen.SavedChat || (onTool && _state.value.session == null)
        if (onSavedScreen) show(Screen.Home, clearStack = true)
    }

    // ---- on-device model (step 12) ----------------------------------------------

    /** False in builds without a model (UI tests): Home hides the button. */
    val hasModelSupport: Boolean get() = models.available

    fun openModel() {
        show(Screen.Model, clearStack = false)
        refreshInstalledModel()
    }

    /** Settings (step 14b). Also reads which model is installed, for its status line. */
    fun openSettings() {
        show(Screen.Settings, clearStack = false)
        refreshInstalledModel()
    }

    private fun refreshInstalledModel() {
        if (modelJob?.isActive == true) return
        _state.update { it.copy(model = it.model.copy(loading = true, result = null)) }
        modelJob = viewModelScope.launch {
            val spec = models.installed()
            _state.update { it.copy(model = it.model.copy(loading = false, installed = spec)) }
        }
    }

    /** Copies and checks a picked model file. Only one install or check at a time. */
    fun installModel(file: ModelFile) {
        if (modelJob?.isActive == true) return
        modelCancel.set(false)
        _state.update {
            it.copy(model = it.model.copy(copying = 0, copyingOf = file.size, result = null, speed = null))
        }
        modelJob = viewModelScope.launch {
            val result = models.install(
                file,
                onProgress = { bytes -> _state.update { it.copy(model = it.model.copy(copying = bytes)) } },
                isCancelled = { modelCancel.get() }
            )
            val spec = models.installed()
            _state.update {
                it.copy(model = it.model.copy(copying = null, copyingOf = null, result = result, installed = spec))
            }
        }
    }

    fun cancelModelInstall() = modelCancel.set(true)

    fun deleteModel() {
        if (modelJob?.isActive == true) return
        modelJob = viewModelScope.launch {
            val deleted = models.delete()
            _state.update {
                it.copy(model = it.model.copy(installed = models.installed(), result = null, speed = null))
            }
            if (!deleted) notice(Notice.DELETE_FAILED)
        }
    }

    /** Runs the fixed synthetic prompt and reports load time and speed. */
    fun checkModelSpeed() {
        if (modelJob?.isActive == true) return
        _state.update {
            it.copy(model = it.model.copy(checking = true, speed = null, speedFailed = false, speedError = null))
        }
        modelJob = viewModelScope.launch {
            val speed = models.speedCheck()
            _state.update {
                it.copy(
                    model = it.model.copy(
                        checking = false,
                        speed = speed,
                        speedFailed = speed == null,
                        speedError = if (speed == null) models.lastError else null
                    )
                )
            }
        }
    }

    // ---- Assist: the on-device model on the open chat (step 13) ---------------

    /**
     * Opens Assist for what is open (a checked temporary chat or a saved chat)
     * and starts loading the model. Earlier results of the same chat are kept.
     */
    fun openAssist() {
        val s = _state.value
        val names = openNames(s) ?: return
        val values = openValues(s) ?: names
        if (s.assist == null) _state.update { it.copy(assist = AssistView(names, values, me = me)) }
        // The setting may have changed on the home screen since Assist was last open.
        val choice = cloud.current()
        updateAssist {
            if (it.cloud == choice) it else it.copy(cloud = choice, cloudAllowed = false, cloudError = null)
        }
        show(Screen.Assist, clearStack = false)
        if (choice == null) {
            loadAssistModel()
        } else {
            // A cloud model needs no local model: hundreds of MB stay free.
            releaseAssistModel()
            updateAssist { it.copy(model = AssistModel.READY, modelError = null) }
        }
        val id = sessionId
        viewModelScope.launch {
            val members = openMessages()?.mapNotNullTo(LinkedHashSet()) { it.senderAlias }?.toList().orEmpty()
            if (id == sessionId) updateAssist { it.copy(members = members) }
        }
    }

    private fun loadAssistModel() {
        if (assistModel != null) {
            updateAssist { it.copy(model = AssistModel.READY) }
            return
        }
        if (assistLoad?.isActive == true) return
        updateAssist { it.copy(model = AssistModel.LOADING) }
        assistLoad = viewModelScope.launch {
            val loaded = models.load()
            if (_state.value.screen != Screen.Assist || _state.value.assist?.cloud != null) {
                // The person left while it loaded, or switched to cloud AI: do not keep hundreds of MB for nothing.
                loaded?.close()
                return@launch
            }
            assistModel = loaded
            val state = when {
                loaded != null -> AssistModel.READY
                models.installed() == null -> AssistModel.MISSING
                else -> AssistModel.FAILED
            }
            updateAssist { it.copy(model = state, modelError = if (loaded == null) models.lastError else null) }
        }
    }

    /**
     * Stops any reply and frees the model. Order matters: stop the native
     * generation, cancel the coroutine reading it, and only then close the
     * engine, so no native call runs on a closed engine.
     */
    private fun releaseAssistModel() {
        // A load in progress is not cancelled: cancelling could lose a loaded
        // engine without closing it. It checks the screen when done and closes itself.
        val model = assistModel ?: return
        assistModel = null
        model.cancel()
        val running = assistJob
        assistJob = null
        running?.cancel()
        updateAssist { it.copy(running = false, streaming = "", progress = null) }
        if (running == null || running.isCompleted) {
            model.close()
        } else {
            running.invokeOnCompletion { model.close() }
        }
    }

    fun setAssistTab(tab: AssistTab) = updateAssist { it.copy(tab = tab, failed = false) }

    fun setAssistPeriod(period: Period) = updateAssist { it.copy(period = period, split = null) }

    fun setAssistQuestion(text: String) = updateAssist {
        val question = text.take(MAX_PROMPT)
        // A question about people is answered from counted evidence, so it also works without a model.
        it.copy(question = question, aboutPeople = Assistant(null).isAboutPeople(question, it.values))
    }

    fun setAssistIntent(text: String) = updateAssist { it.copy(intent = text.take(MAX_PROMPT)) }

    fun setAssistRequest(text: String) = updateAssist { it.copy(request = text.take(MAX_PROMPT)) }

    fun setAssistTasks(text: String) = updateAssist { it.copy(tasks = text.take(MAX_TASKS_TEXT), split = null) }

    /** Reply drafts are written as this member. Shared with statistics' "Which one is you?". */
    fun setAssistMe(alias: Alias?) {
        me = alias
        updateAssist { it.copy(me = alias) }
        _state.update { it.copy(stats = it.stats?.copy(me = alias), find = it.find?.copy(me = alias)) }
    }

    /** Takes a member out of (or back into) the work split. */
    fun toggleAssistExcluded(alias: Alias) = updateAssist {
        it.copy(excluded = if (alias in it.excluded) it.excluded - alias else it.excluded + alias, split = null)
    }

    fun setAssistGoal(text: String) = updateAssist { it.copy(goal = text.take(MAX_PROMPT)) }

    fun setAssistRule(text: String) = updateAssist { it.copy(rule = text.take(MAX_PROMPT)) }

    /** How tasks are shared; an existing split is shared again at once, so the person sees the difference. */
    fun setAssistCriterion(criterion: Criterion) {
        updateAssist { it.copy(criterion = criterion) }
        if (_state.value.assist?.split != null) shareWork()
    }

    /**
     * Step 13e: the model breaks [AssistView.goal] into subtasks; they fill the
     * task list and are shared out at once (by the person's rule through the
     * model, else by the chosen criterion in code). Needs the model.
     */
    fun splitAssistGoal() {
        val view = _state.value.assist ?: return
        if (view.running || view.goal.isBlank()) return
        if (view.cloud == null && assistModel == null) return
        val generator = generatorFor(view, assistModel) { splitAssistGoal() }?.model ?: return
        val id = sessionId
        updateAssist { it.copy(running = true, streaming = "", failed = false, cloudError = null) }
        assistJob = viewModelScope.launch {
            val input = assistInput()
            if (id != sessionId) return@launch
            if (input == null) {
                updateAssist { it.copy(running = false, needsCheck = true) }
                return@launch
            }
            val onPiece: (String) -> Unit = { piece ->
                if (id == sessionId) updateAssist { it.copy(streaming = it.streaming + piece) }
            }
            try {
                val (tasks, split) = withContext(work) {
                    val inPeriod = input.within(view.period).messages
                    val all = input.messages.mapNotNullTo(LinkedHashSet()) { it.senderAlias }.toList()
                    Assistant(generator).subtasks(
                        inPeriod,
                        view.goal,
                        view.rule,
                        view.values,
                        WorkShare.activity(all, inPeriod),
                        view.excluded,
                        view.criterion,
                        onPiece
                    )
                }
                if (id != sessionId) return@launch
                updateAssist {
                    it.copy(
                        running = false,
                        streaming = "",
                        tasks = tasks.joinToString("\n").take(MAX_TASKS_TEXT),
                        split = split.takeIf { tasks.isNotEmpty() },
                        announcement = null,
                        failed = tasks.isEmpty()
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                if (id == sessionId) {
                    updateAssist { it.copy(running = false, streaming = "", failed = true, cloudError = e.kind) }
                }
            } catch (e: Exception) {
                if (id == sessionId) updateAssist { it.copy(running = false, streaming = "", failed = true) }
            }
        }
    }

    /** Adds the to-dos found in the chat (step 13d) under the tasks already typed, without repeats. */
    fun findAssistTasks() {
        val view = _state.value.assist ?: return
        if (view.running) return
        val id = sessionId
        viewModelScope.launch {
            val input = assistInput()
            if (id != sessionId) return@launch
            if (input == null) {
                updateAssist { it.copy(needsCheck = true) }
                return@launch
            }
            val found = withContext(work) { WorkShare.findTasks(input.within(view.period).messages) }
            updateAssist { v ->
                val typed = WorkShare.tasks(v.tasks)
                val added = found.filter { it !in typed }
                val text = (typed + added).joinToString("\n").take(MAX_TASKS_TEXT)
                v.copy(tasks = text, split = null, foundTasks = added.size)
            }
        }
    }

    /** Moves one task of the split to another member, by hand. The announcement is written again on request. */
    fun moveAssistTask(task: String, to: Alias) = updateAssist { v ->
        val split = v.split ?: return@updateAssist v
        v.copy(split = WorkShare.move(split, task, to), announcement = null)
    }

    /** Stops the reply being written; what has streamed so far is dropped. */
    fun stopAssist() {
        assistModel?.cancel()
        assistJob?.cancel()
        assistJob = null
        updateAssist { it.copy(running = false, streaming = "", progress = null) }
    }

    /**
     * Shares the typed tasks by activity in the chosen period. Exact and
     * instant: no model needed (ADR 0019), so it works before one is installed.
     */
    fun shareWork() {
        val view = _state.value.assist ?: return
        val tasks = WorkShare.tasks(view.tasks)
        if (tasks.isEmpty() || view.running) return
        val id = sessionId
        viewModelScope.launch {
            val input = assistInput()
            if (id != sessionId) return@launch
            if (input == null) {
                updateAssist { it.copy(needsCheck = true) }
                return@launch
            }
            val split = withContext(work) {
                val all = input.messages.mapNotNullTo(LinkedHashSet()) { it.senderAlias }.toList()
                val inPeriod = input.within(view.period).messages
                // A split from subtasks keeps what the person's rule decided ("Given by your rule").
                val fixed = view.split?.assignments.orEmpty().flatMap { a ->
                    a.tasks.indices.filter { a.reasons.getOrNull(it)?.why == Why.RULE }.map { a.tasks[it] to a.member }
                }.toMap()
                WorkShare.split(
                    tasks,
                    WorkShare.activity(all, inPeriod),
                    view.excluded,
                    inPeriod,
                    view.criterion,
                    fixed
                )
            }
            updateAssist { it.copy(split = split, announcement = null) }
        }
    }

    /**
     * Runs the current tab with the model. One run at a time. Mood also runs
     * without a model (words and emoji only), but not while one is loading:
     * the closer reading is worth the few seconds' wait.
     */
    fun runAssist() {
        val view = _state.value.assist ?: return
        val model = assistModel
        if (view.running) return
        val withoutModel = (view.tab == AssistTab.MOOD && view.model != AssistModel.LOADING) ||
            (view.tab == AssistTab.ASK && view.aboutPeople) ||
            (view.tab == AssistTab.TIMETABLE && view.model != AssistModel.LOADING)
        if (view.cloud == null && model == null && !withoutModel) return
        val ready = when (view.tab) {
            AssistTab.ASK -> view.question.isNotBlank()
            AssistTab.TIMETABLE -> view.request.isNotBlank()
            AssistTab.SHARE -> view.split != null
            AssistTab.DECISIONS, AssistTab.REPLY, AssistTab.MOOD -> true
        }
        if (!ready) return
        val generator = generatorFor(view, model) { runAssist() } ?: return
        val id = sessionId
        updateAssist { it.copy(running = true, streaming = "", progress = null, failed = false, cloudError = null) }
        assistJob = viewModelScope.launch {
            val input = assistInput()
            if (id != sessionId) return@launch
            if (input == null) {
                updateAssist { it.copy(running = false, needsCheck = true) }
                return@launch
            }
            val assistant = Assistant(generator.model)
            val onPiece: (String) -> Unit = { piece ->
                if (id == sessionId) updateAssist { it.copy(streaming = it.streaming + piece) }
            }
            try {
                val change: (AssistView) -> AssistView = withContext(work) {
                    val messages = input.within(view.period).messages
                    when (view.tab) {
                        AssistTab.ASK -> {
                            val answer = assistant.ask(messages, view.question, view.values, onPiece)
                            ({ v: AssistView -> v.copy(answer = answer) })
                        }

                        AssistTab.DECISIONS -> {
                            val timeline = assistant.decisions(messages) { done, total ->
                                if (id == sessionId) updateAssist { it.copy(progress = done to total) }
                            }
                            ({ v: AssistView -> v.copy(timeline = timeline) })
                        }

                        AssistTab.REPLY -> {
                            val replies = assistant.replies(messages, view.intent, view.me, view.values, onPiece)
                            ({ v: AssistView -> v.copy(replies = replies) })
                        }

                        AssistTab.TIMETABLE -> {
                            val table = assistant.timetable(
                                messages,
                                view.request,
                                view.values,
                                java.time.LocalDate.now(),
                                onPiece
                            )
                            ({ v: AssistView -> v.copy(timetable = table) })
                        }

                        AssistTab.MOOD -> {
                            val report = assistant.mood(messages) { done, total ->
                                if (id == sessionId) updateAssist { it.copy(progress = done to total) }
                            }
                            ({ v: AssistView -> v.copy(mood = report) })
                        }

                        AssistTab.SHARE -> {
                            val split = view.split ?: return@withContext { v: AssistView -> v }
                            val text = assistant.announce(split, messages, onPiece)
                            ({ v: AssistView -> v.copy(announcement = text) })
                        }
                    }
                }
                if (id != sessionId) return@launch
                updateAssist { change(it).copy(running = false, streaming = "", progress = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                if (id == sessionId) {
                    updateAssist {
                        it.copy(running = false, streaming = "", progress = null, failed = true, cloudError = e.kind)
                    }
                }
            } catch (e: Exception) {
                // A native error from the model (out of memory, engine closed): say it failed, keep the app alive.
                if (id == sessionId) {
                    updateAssist { it.copy(running = false, streaming = "", progress = null, failed = true) }
                }
            }
        }
    }

    /** Which model a run uses: [model] null means run without one (code-only features). */
    private class Chosen(val model: TextGenerator?)

    /**
     * The model for one run (ADR 0024). With cloud AI on, it is the cloud
     * model, and the first run on an open chat first asks the person to agree
     * ([AssistView.cloudAsk]); [retry] runs again after they agree. Returns
     * null when the run must not start now (waiting for agreement, or no key).
     * Without cloud AI it is the on-device [model], or none.
     */
    private fun generatorFor(view: AssistView, model: LocalModel?, retry: () -> Unit): Chosen? {
        val choice = view.cloud ?: return Chosen(model?.let { generatorOf(it) })
        val generator = cloud.generator(choice, view.values)
        if (generator == null) {
            updateAssist { it.copy(failed = true, cloudError = CloudException.Kind.NO_KEY) }
            return null
        }
        if (!view.cloudAllowed) {
            pendingCloudRun = retry
            updateAssist { it.copy(cloudAsk = true) }
            return null
        }
        return Chosen(generator)
    }

    /** The person agreed to send this chat to the cloud model: run what was waiting. */
    fun allowCloud() {
        updateAssist { it.copy(cloudAllowed = true, cloudAsk = false) }
        val run = pendingCloudRun
        pendingCloudRun = null
        run?.invoke()
    }

    /** The person said no: nothing is sent. */
    fun refuseCloud() {
        pendingCloudRun = null
        updateAssist { it.copy(cloudAsk = false) }
    }

    /**
     * The model as Assist uses it: the whole reply, streamed piece by piece to
     * [onPiece], sampled as the feature asks ([Sampling]). A reply that starts
     * repeating itself ([Read.looping]) is cut there and the model stopped,
     * instead of running on to its length cap.
     */
    private fun generatorOf(model: LocalModel) = TextGenerator { prompt, sampling, onPiece ->
        val out = StringBuilder()
        val options = GenerateOptions(temperature = sampling.temperature, maxOutputTokens = sampling.maxTokens)
        model.generate(prompt, options)
            .takeWhile { !Read.looping(out) }
            .collect { piece ->
                out.append(piece)
                onPiece(piece)
            }
        // takeWhile stopped reading, but native generation runs on until told to stop.
        if (Read.looping(out)) model.cancel()
        out.toString()
    }

    /** The analysis door for Assist: same rules as statistics (ADR 0017, ADR 0019). */
    @OptIn(VerifiedWhenSaved::class)
    private suspend fun assistInput(): AnalysisInput? {
        val messages = openMessages() ?: return null
        val saved = _state.value.saved
        val conversation = verified
        return when {
            saved != null -> AnalysisInput.ofSaved(messages, needsReverification = saved.needsCheck)
            conversation != null -> withContext(work) { AnalysisInput.of(conversation) }
            else -> null
        }
    }

    private fun updateAssist(change: (AssistView) -> AssistView) =
        _state.update { s -> s.copy(assist = s.assist?.let(change)) }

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

            Screen.Assist -> {
                // Leaving Assist frees the model; the results stay until the chat closes.
                releaseAssistModel()
                val previous = backStack.removeLastOrNull() ?: Screen.Home
                _state.update { it.copy(screen = previous) }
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
        releaseAssistModel()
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
        valuesCache = null
        savedJob?.cancel()
        savedJob = null
        forgetChatTools()
        backStack.clear()
        _state.update {
            it.copy(
                session = null,
                view = ViewPrefs(),
                busy = false,
                save = null,
                saved = null,
                stats = null,
                find = null,
                conversationFocus = null,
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
        private const val PERSON = "PERSON"
        private const val URL = "URL"
        private const val PROGRESS_STEP = 500
        private const val MAX_QUERY = 100
        private const val SAVED_PAGE = 500
        private const val CONTEXT_BEFORE = 5L
        private const val MAX_PROMPT = 500
        private const val MAX_TASKS_TEXT = 3_000
    }
}
