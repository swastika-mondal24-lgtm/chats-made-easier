package io.github.swastikamondal24.chatsmadeeasier.importing

import androidx.compose.runtime.Immutable
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.ChatFinder
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.ChatStats
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.FindFilter
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Found
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Period
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Answer
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Criterion
import io.github.swastikamondal24.chatsmadeeasier.core.assist.MoodReport
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Timeline
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Timetable
import io.github.swastikamondal24.chatsmadeeasier.core.assist.WorkSplit
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.CloudException
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportError
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportStage
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSummary
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.LocalDisplay
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewDecisions
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewItem
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.TranscriptCandidate
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.UnsupportedImport
import io.github.swastikamondal24.chatsmadeeasier.core.llm.InstallResult
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelSpec
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.MaskedMessage
import io.github.swastikamondal24.chatsmadeeasier.core.parser.DateOrderPreview
import io.github.swastikamondal24.chatsmadeeasier.model.SpeedResult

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

    /** Step 11: search with filters, in the open checked chat or saved chat. */
    data object Search : Screen

    /** Step 12: install, check and delete the on-device model. */
    data object Model : Screen

    /** Settings (step 14b): models, cloud AI, screen capture, data. */
    data object Settings : Screen

    /** Step 13: ask, decisions, replies, timetable and work split with the on-device model. */
    data object Assist : Screen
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
    /** Names (members and people mentioned) that will be saved for the screen. */
    val names: Int = 0,
    /** Links that will be saved for the screen (step 13c, ADR 0021). */
    val links: Int = 0,
    /** The person's own name for a new saved chat; blank keeps [defaultTitle]. */
    val chatName: String = "",
    /** The title the chat gets without a name: up to three members' names. */
    val defaultTitle: String = ""
)

/** An open saved chat. Holds masked text and member names in memory only while open. */
@Immutable
data class SavedChatView(
    val chatId: ChatId,
    val title: String,
    val total: Int,
    val needsCheck: Boolean,
    /** Members' names: who wrote what. */
    val names: Map<Alias, String> = emptyMap(),
    /** The person's own name for the chat, or null when [title] is the default (step 13c). */
    val customName: String? = null,
    /**
     * Everything the screen may show over a tag: members' names, names of
     * people mentioned and links (ADR 0021). Never phone numbers or IDs.
     */
    val values: Map<Alias, String> = names,
    val messages: List<SavedMessage> = emptyList(),
    val endReached: Boolean = false,
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** Step 11: the first sequence shown (above 0 after opening a search result). */
    val startSequence: Long = 0,
    /** Step 11: scroll to this message once it is loaded (a search result). */
    val focus: Long? = null
)

/**
 * Step 11: the search screen. Results are masked messages, newest first, at
 * most [ChatFinder.MAX_RESULTS] of [total]. Dropped with the chat.
 */
data class FindView(
    val names: Map<Alias, String>,
    /** Names and links shown over tags in results (step 13c). */
    val values: Map<Alias, String> = names,
    /** Everyone who wrote in the chat, for the sender filter and "Which one is you?". */
    val members: List<Alias> = emptyList(),
    val query: String = "",
    val filter: FindFilter = FindFilter.ALL,
    val sender: Alias? = null,
    val period: Period = Period.ALL,
    val me: Alias? = null,
    val results: List<SavedMessage>? = null,
    val total: Int = 0,
    val loading: Boolean = false,
    val failed: Boolean = false
) {
    /** Something to search for: words, a filter or a sender. An empty search would list the whole chat. */
    val ready: Boolean get() = query.isNotBlank() || filter != FindFilter.ALL || sender != null
}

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
    val failed: Boolean = false,
    /** The period the numbers cover, counted back from the last message. */
    val period: Period = Period.ALL,
    /** The member the person said they are (for "mentions of you"); kept only while the chat is open. */
    val me: Alias? = null,
    val members: List<Alias> = emptyList(),
    /** Links, media, questions, amounts and dates mentioned in the period. */
    val found: Found? = null
)

/**
 * Step 12: the on-device model screen. No chat data here: the model file is
 * not personal, so this survives closing a chat.
 */
data class ModelView(
    val loading: Boolean = true,
    val installed: ModelSpec? = null,
    /** Bytes copied while installing, null when not installing. */
    val copying: Long? = null,
    /** Size of the file being installed, if the picker reported it. */
    val copyingOf: Long? = null,
    /** The last install's outcome, until the next action. */
    val result: InstallResult? = null,
    val checking: Boolean = false,
    val speed: SpeedResult? = null,
    /** The speed check could not run the model. */
    val speedFailed: Boolean = false,
    /** Why it failed (error class and message from the model library), shown so it can be reported. */
    val speedError: String? = null
)

/**
 * Step 13: the things Assist does. MOOD (step 13b), SHARE, TIMETABLE from the
 * chat's dates and people questions (step 13d) also work without the model.
 */
enum class AssistTab { ASK, DECISIONS, REPLY, TIMETABLE, MOOD, SHARE }

/** Whether the model is ready for Assist. Work sharing needs none of these. */
enum class AssistModel { LOADING, READY, MISSING, FAILED }

/**
 * Step 13: the Assist screen. Like statistics, it is private to the open chat
 * and dropped when the chat closes. Results hold masked text with tags; the
 * screen puts names back only when drawing (and when copying).
 */
data class AssistView(
    /** Members' names: who wrote (labels, "which one is you", the work split). */
    val names: Map<Alias, String>,
    /**
     * Names of members and of people mentioned, and links: put back over tags
     * in answers, on screen and in copies only (step 13c, ADR 0021). The
     * model never sees them.
     */
    val values: Map<Alias, String> = names,
    val tab: AssistTab = AssistTab.ASK,
    /** Which messages the model may read, counted back from the last message. */
    val period: Period = Period.ALL,
    val model: AssistModel = AssistModel.LOADING,
    /** Why the model could not load, when [model] is FAILED. */
    val modelError: String? = null,
    val members: List<Alias> = emptyList(),
    val me: Alias? = null,
    val question: String = "",
    /** The question is about people (step 13d): answered from counted evidence, with or without a model. */
    val aboutPeople: Boolean = false,
    val intent: String = "",
    val request: String = "",
    val tasks: String = "",
    /** Step 13e: one task for the model to break into subtasks, and the person's rule for who does what. */
    val goal: String = "",
    val rule: String = "",
    val criterion: Criterion = Criterion.ACTIVITY,
    /** How many to-dos "Find tasks in chat" just added, for the note under the box; null before it ran. */
    val foundTasks: Int? = null,
    /** Members the person took out of the work split. */
    val excluded: Set<Alias> = emptySet(),
    val running: Boolean = false,
    /** The reply as it streams in, before it is read into a result. */
    val streaming: String = "",
    /** Decisions: slices read so far, of how many. */
    val progress: Pair<Int, Int>? = null,
    /** A saved chat marked "Check again": no analysis until it is checked (ADR 0017). */
    val needsCheck: Boolean = false,
    val failed: Boolean = false,
    val answer: Answer? = null,
    val timeline: Timeline? = null,
    val replies: List<String>? = null,
    val timetable: Timetable? = null,
    val split: WorkSplit? = null,
    val announcement: String? = null,
    /** Feelings over the period. Sensitive: kept in memory only, never saved (PRIVACY_DESIGN). */
    val mood: MoodReport? = null,
    /** The cloud model in use instead of the on-device one (ADR 0024); null means on the phone. */
    val cloud: CloudChoice? = null,
    /** The person agreed to send this chat's (masked or unmasked) text to [cloud]. Per open chat. */
    val cloudAllowed: Boolean = false,
    /** Asking for that agreement now (a dialog). */
    val cloudAsk: Boolean = false,
    /** Why the last cloud request failed, when it did. */
    val cloudError: CloudException.Kind? = null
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
    CHECKS_COMPLETED,
    RENAME_FAILED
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
    val stats: StatsView? = null,
    /** Step 11: search, while that screen is open. */
    val find: FindView? = null,
    /** Step 11: scroll the temporary chat to this message (a search result). */
    val conversationFocus: Long? = null,
    /** Step 12: the on-device model screen's state. */
    val model: ModelView = ModelView(),
    /** Step 13: Assist, while the open chat has it. */
    val assist: AssistView? = null
)
