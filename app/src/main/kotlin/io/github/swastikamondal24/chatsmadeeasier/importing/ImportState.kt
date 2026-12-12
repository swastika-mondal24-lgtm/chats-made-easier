package io.github.swastikamondal24.chatsmadeeasier.importing

import androidx.compose.runtime.Immutable
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.ChatStats
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportError
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportStage
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSummary
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.LocalDisplay
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewDecisions
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewItem
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.TranscriptCandidate
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.UnsupportedImport
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.MaskedMessage
import io.github.swastikamondal24.chatsmadeeasier.core.parser.DateOrderPreview

/*
 * Everything the screens draw comes from one immutable AppState, published by
 * ImportViewModel through a StateFlow (an observable value: the screen redraws
 * when it changes, like a Python property with change listeners).
 *
 * None of this is put into a Bundle, SavedStateHandle or rememberSaveable: it
 * holds chat text and real names, and must vanish with the process.
 */

/** Which screen is showing. A small sealed type instead of a navigation library: the flow is a short wizard. */
sealed interface Screen {
    data object Home : Screen

    data class Importing(val stage: ImportStage?, val count: Int, val cancelling: Boolean) : Screen

    data class AskDateOrder(val preview: DateOrderPreview) : Screen

    data class AskTranscript(val candidates: List<TranscriptCandidate>) : Screen

    data class Problem(val problem: ProblemKind) : Screen

    /** Import quality and privacy counts, first thing after an import. */
    data object Report : Screen

    data object Review : Screen

    data object Conversation : Screen

    data object Dictionary : Screen

    data object Insights : Screen

    /** Step 9b: where should this chat go (new saved chat, add to one, or just look)? Asked before reading. */
    data object ChooseDestination : Screen

    /** Step 9b: what saving will do, then save. */
    data object SaveChat : Screen

    /** Step 9b: one saved chat, read from encrypted storage a page at a time. */
    data object SavedChat : Screen

    /** Step 11: exact statistics of the open checked chat or saved chat. */
    data object Statistics : Screen
}

/** Why the problem screen is showing. Each has its own words and actions. */
sealed interface ProblemKind {
    data class Unsupported(val reason: UnsupportedImport) : ProblemKind

    data class Failed(val error: ImportError) : ProblemKind

    data class Share(val refusal: ShareRefusal) : ProblemKind

    /** The app was in the background longer than the session timeout; the chat was discarded. */
    data object Expired : ProblemKind

    /** Android closed the app while a chat was open; nothing was kept. */
    data object Restarted : ProblemKind
}

/** How the conversation is shown. Display only: never changes what analysis may read. */
enum class ViewMode { ORIGINAL, MASKED, COMPARE }

/** Display-only choices, kept in memory for this session. */
@Immutable
data class ViewPrefs(
    val mode: ViewMode = ViewMode.ORIGINAL,
    /** Show names and contact details in place of their aliases in the masked view. Never secrets. */
    val revealAll: Boolean = false,
    /** Aliases the person tapped to reveal (secrets included, one at a time). */
    val revealed: Set<Alias> = emptySet(),
    /** Messages whose covered original the person asked to see. */
    val uncovered: Set<Long> = emptySet(),
    /** Alias whose detail card is open. */
    val inspecting: Alias? = null,
    val dictionaryQuery: String = ""
)

/** The current review, as the screen needs it. */
@Immutable
class ReviewState(
    val revision: Int,
    val items: List<ReviewItem>,
    val remaining: Int,
    val decisions: ReviewDecisions,
    val canUndo: Boolean
)

/** One import session in memory. */
@Immutable
class SessionState(
    val summary: ImportSummary,
    val display: LocalDisplay,
    /** Current masked messages (after the person's masks), in chat order, excluded ones included. */
    val messages: List<MaskedMessage>,
    val excluded: Set<Long>,
    /** Null when every message passed at import. */
    val review: ReviewState?,
    /** True once the whole conversation passed the final check. */
    val verified: Boolean,
    /** Counts the person decided, for the import report. */
    val decisions: ReviewDecisions?
)

/** The saved-chat list as Home shows it. */
sealed interface ShelfView {
    /** This build has no storage (UI tests): viewing only. */
    data object Off : ShelfView

    data object Loading : ShelfView

    /** Nothing saved yet. */
    data object Empty : ShelfView

    data class Ready(val chats: List<SavedChatSummary>) : ShelfView

    data class Problem(val problem: ShelfProblem) : ShelfView
}

/** The save step. [plan] is null while it is being worked out. */
@Immutable
data class SaveView(
    val destination: Destination,
    val plan: SavePlan? = null,
    val failure: SaveFailure? = null,
    /** Messages the person left out in review: never saved. */
    val leftOut: Int = 0,
    /** Members whose names will be saved for the screen. */
    val names: Int = 0
)

/** An open saved chat. Holds masked text and member names in memory only while open. */
@Immutable
data class SavedChatView(
    val chatId: ChatId,
    val title: String,
    val total: Int,
    val needsCheck: Boolean,
    val names: Map<Alias, String> = emptyMap(),
    val messages: List<SavedMessage> = emptyList(),
    val endReached: Boolean = false,
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** Step 11: the first sequence shown (above 0 after opening a search result). */
    val startSequence: Long = 0,
    /** Step 11: scroll to this message once it is loaded (a search result). */
    val focus: Long? = null,
    /** Step 11: search, while it is open. */
    val search: SearchView? = null
)

/** Step 11: search in a saved chat. Results are masked messages, newest first. */
data class SearchView(
    val query: String = "",
    val results: List<SavedMessage>? = null,
    val loading: Boolean = false,
    val failed: Boolean = false
)

/**
 * Step 11: the statistics screen. Counts and top words of one chat: private
 * like the chat itself, so it is dropped whenever the chat is closed.
 */
data class StatsView(
    val title: String,
    val names: Map<Alias, String>,
    val loading: Boolean = true,
    val stats: ChatStats? = null,
    val needsCheck: Boolean = false,
    val failed: Boolean = false
)

/** A short message shown once, at the bottom of the screen. */
enum class Notice {
    SAVED,
    NOTHING_SAVED,
    DELETED,
    DELETED_ALL,
    DELETE_FAILED,
    CLOSED_FOR_PRIVACY,
    SAVED_CHAT_GONE,
    CANCELLED,
    STILL_NEEDS_REVIEW,
    CHANGED_REFRESHED,
    CANNOT_MASK,
    NOT_ALLOWED,
    UNDONE,
    CHECKS_COMPLETED
}

@Immutable
data class AppState(
    val screen: Screen = Screen.Home,
    val session: SessionState? = null,
    val view: ViewPrefs = ViewPrefs(),
    /** A second chat was shared while one is open: ask before discarding. */
    val confirmReplace: Boolean = false,
    /** A review action or the final check is running. */
    val busy: Boolean = false,
    val notice: Notice? = null,
    /** Saved chats (step 9b). */
    val shelf: ShelfView = ShelfView.Off,
    /** The save step, while it is showing. */
    val save: SaveView? = null,
    /** The open saved chat, if any. */
    val saved: SavedChatView? = null,
    /** Where the current import goes. */
    val destination: Destination = Destination.JustLook,
    /** Number for the notice (for example how many messages still need review). */
    val noticeCount: Int = 0,
    /** Step 11: statistics, while that screen is open. */
    val stats: StatsView? = null
)
