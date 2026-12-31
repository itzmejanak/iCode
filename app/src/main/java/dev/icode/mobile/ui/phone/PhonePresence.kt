package dev.icode.mobile.ui.phone

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantTurnEnd
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.phone.FloatingPanelNav
import dev.icode.mobile.domain.phone.FloatingPanelRoute
import dev.icode.mobile.domain.phone.FloatingPanelSavedState
import dev.icode.mobile.domain.phone.PanelMenuTarget
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.ui.PearMoments
import dev.icode.mobile.ui.screens.tools.DraftFile

/** What the panel's window shows (docs/voice-and-phone-control.md; 15-state Floating Assistant spec). */
internal enum class PanelSurface {
    /** Nothing: the bubble alone (State 1). */
    Closed,

    /** The panel: the chat shown, or inline sub-views/menus (States 2–9, 12, 14–15). */
    Open,

    /** What the turn waits on, in a small bubble over the pear, while it works on the phone (State 11). */
    Asking,

    /** What the turn is doing hands-off on the phone (State 10 — pill beside the bubble). */
    Working,

    /** The work done, its result on screen: a compact pill says so, for a moment (State 13). */
    Done,

    /** Continuous real-time voice conversation bar over other apps (Issue #67). */
    LiveVoice,
}

/**
 * Where the floating assistant stands with the user (docs/voice-and-phone-control.md).
 *
 * Inline routes (`Chat`, `Chats`, `Model`, `StepsRun`, `StepDetail`, `RowMenu`, `SelectText`)
 * live on one typed [FloatingPanelNav] stack with a deterministic close/return-point contract.
 */
@Stable
internal class PhonePresence {
    var open by mutableStateOf(false)
        private set
    var handsOff by mutableStateOf(false)
        private set
    var looking by mutableStateOf(false)
        private set
    /** The Done note's words — the reply's first line, empty with none — while it shows. */
    var note by mutableStateOf<String?>(null)
        private set

    /** Typed inline navigation stack inside the floating panel. */
    var nav by mutableStateOf(FloatingPanelNav())
        private set

    /** Composer attachment tray (orthogonal to [FloatingPanelRoute.Chat]). */
    var addOpen by mutableStateOf(false)

    /** Expanded height toggle for chat/chats list (persisted across close). */
    var tall by mutableStateOf(false)

    /** Transient inline Chats search & inline rename state (cleared on close). */
    var chatsQuery by mutableStateOf("")
    var renamingSessionId by mutableStateOf<String?>(null)
    var renameDraft by mutableStateOf("")

    /** Transient inline confirmation inside a RowMenu ("msg:<key>" or "chat:<id>"). */
    var confirmDeleteKey by mutableStateOf<String?>(null)

    /** Editing indicator shown above the composer when editing a held message. */
    var editingLabel by mutableStateOf<String?>(null)

    /** Active Option B inline permission recovery card above the composer (#73). */
    var permissionPrompt by mutableStateOf<SystemPermission?>(null)

    /** The same card for phone control, asked for by a tap on what needs it. */
    var phonePrompt by mutableStateOf(false)
        private set

    /** The microphone was tapped, and who listens is asked first. */
    var hearing by mutableStateOf<PanelVoice?>(null)

    /** A file being picked or the screen captured: nothing of the panel shows meanwhile. */
    var picking by mutableStateOf(false)
    var talk by mutableStateOf(false)

    /** The words heard go to the field, not straight to the chat: the user chose to type. */
    var typing by mutableStateOf(false)
    var draft by mutableStateOf("")
    var attached by mutableStateOf(emptyList<DraftFile>())

    /** Last voice hearing ID seen when the panel opened, suppressing stale idle mic warnings. */
    var voiceProblemSeenId by mutableLongStateOf(0L)

    private var chosen: PhoneFinish? = null

    /** What just happened, for the bubble to say. */
    val moments = PearMoments()

    val route: FloatingPanelRoute get() = nav.current

    /** Live voice stays as it is from the first word to the last: what is asked and done stands in its one bubble. */
    fun surface(asking: Boolean, working: Boolean, liveVoice: Boolean = false): PanelSurface = when {
        picking -> PanelSurface.Closed
        open -> PanelSurface.Open
        liveVoice -> PanelSurface.LiveVoice
        handsOff && asking -> PanelSurface.Asking
        handsOff && working -> PanelSurface.Working
        note != null -> PanelSurface.Done
        else -> PanelSurface.Closed
    }

    /** The user opens the panel; while a turn works on the phone, to look at it, and its next act waits. */
    fun opened(latestVoiceId: Long = voiceProblemSeenId) {
        open = true
        picking = false
        note = null
        moments.over()
        looking = handsOff
        voiceProblemSeenId = latestVoiceId
    }

    fun openAdd(show: Boolean = !addOpen) {
        addOpen = show
        if (show) {
            nav = nav.resetToChat()
            clearTransientUi()
            typing = false
        }
    }

    fun askForPhone() { resetToChat(); phonePrompt = true }

    fun openModel() {
        addOpen = false
        typing = false
        clearTransientUi()
        nav = nav.resetToChat().push(FloatingPanelRoute.Model)
    }

    fun openChats() {
        addOpen = false
        typing = false
        clearTransientUi()
        nav = nav.resetToChat().push(FloatingPanelRoute.Chats)
    }

    fun pushRoute(route: FloatingPanelRoute) {
        addOpen = false
        typing = false
        confirmDeleteKey = null
        nav = nav.push(route)
    }

    fun replaceTopRoute(route: FloatingPanelRoute) {
        addOpen = false
        confirmDeleteKey = null
        nav = nav.replaceTop(route)
    }

    fun openMenu(target: PanelMenuTarget) {
        pushRoute(FloatingPanelRoute.RowMenu(target))
    }

    fun openSelectText(title: String, subtitle: String, text: String) {
        pushRoute(FloatingPanelRoute.SelectText(title, subtitle, text))
    }

    fun resetToChat() {
        addOpen = false
        clearTransientUi()
        nav = nav.resetToChat()
    }

    fun startInlineRename(sessionId: String, currentTitle: String) {
        confirmDeleteKey = null
        if (nav.current is FloatingPanelRoute.RowMenu) nav = nav.pop()
        renamingSessionId = sessionId
        renameDraft = currentTitle
    }

    fun cancelInlineRename() {
        renamingSessionId = null
        renameDraft = ""
    }

    fun clearEditBanner() {
        editingLabel = null
    }

    /** Unwinds stale routes whose backing message, step, or session disappeared. */
    fun reconcile(validEntryKeys: Set<String>, validStepKeys: Set<String>, validSessionIds: Set<String>) {
        val next = nav.reconcile(validEntryKeys, validStepKeys, validSessionIds)
        if (next != nav) {
            nav = next
            confirmDeleteKey = null
        }
        if (renamingSessionId != null && renamingSessionId !in validSessionIds) {
            cancelInlineRename()
        }
    }

    /** Pops one level of inline UI (permission card → delete confirm → inline rename → route stack → Add tray). */
    fun dismissSubView(): Boolean = when {
        permissionPrompt != null || phonePrompt || hearing != null -> { dismissPrompt(); true }
        confirmDeleteKey != null -> { confirmDeleteKey = null; true }
        renamingSessionId != null -> { cancelInlineRename(); true }
        nav.canPop -> { nav = nav.pop(); true }
        addOpen -> { addOpen = false; true }
        else -> false
    }

    fun dismissPrompt() { permissionPrompt = null; phonePrompt = false; hearing = null }

    /** Closed by the user: Talk ends, ephemeral views reset to Chat, draft & attachments stay intact. */
    fun closed() {
        open = false
        looking = false
        talk = false
        typing = false
        addOpen = false
        nav = nav.onClose()
        clearTransientUi()
    }

    /** Turn is about to act on phone: panel steps out of the way, returning to Chat when reopened. */
    fun cleared() {
        handsOff = true
        open = false
        talk = false
        typing = false
        addOpen = false
        nav = nav.onClose()
        clearTransientUi()
        note = null
    }

    fun chose(what: PhoneFinish) {
        chosen = what
    }

    /** No turn runs: nothing is hands-off, nor holds the focus. */
    fun resetHandsOff() {
        handsOff = false
        looking = false
        chosen = null
    }

    /**
     * A turn came to its [end]; with the user [away] from iCode, the bubble or the panel says how. One they stopped says
     * nothing, and in live voice ([aloud]) it is said already: no note comes, and the panel does not open by itself.
     */
    fun ended(end: AssistantTurnEnd, reply: String?, away: Boolean, aloud: Boolean = false) {
        val shows = handsOff && !end.stopped && !aloud
        val choice = chosen
        handsOff = false
        looking = false
        chosen = null
        if (shows) when (PhoneFinish.after(choice, reply, end.failed)) {
            PhoneFinish.App -> note = PhoneFinish.note(reply)
            PhoneFinish.Answer -> opened()
        }
        moments.ended(end, seen = !away || open)
    }

    fun noted() { note = null }

    fun restore(saved: FloatingPanelSavedState) {
        draft = saved.draft
        tall = saved.tall
        attached = saved.attachmentLocations.indices.mapNotNull { i ->
            val kind = runCatching { AssistantAttachmentKind.valueOf(saved.attachmentKinds[i]) }.getOrNull() ?: return@mapNotNull null
            DraftFile(saved.attachmentLocations[i], saved.attachmentNames[i], kind)
        }
    }

    fun savedState(): FloatingPanelSavedState = FloatingPanelSavedState(
        draft = draft,
        attachmentLocations = attached.map { it.location },
        attachmentNames = attached.map { it.name },
        attachmentKinds = attached.map { it.kind.name },
        tall = tall,
    )

    private fun clearTransientUi() {
        dismissPrompt()
        confirmDeleteKey = null
        renamingSessionId = null
        renameDraft = ""
        chatsQuery = ""
    }
}
