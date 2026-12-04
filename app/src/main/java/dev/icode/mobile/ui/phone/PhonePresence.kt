package dev.icode.mobile.ui.phone

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.ui.screens.tools.DraftFile

/** What the panel's window shows (docs/voice-and-phone-control.md; 15-state Floating Assistant spec). */
internal enum class PanelSurface {
    /** Nothing: the bubble alone (State 1). */
    Closed,

    /** The panel: the chat shown, or inline Add/Model/Chats views (States 2–9, 12, 14–15). */
    Open,

    /** What the turn waits on, on its own card, while it works on the phone (State 11). */
    Asking,

    /** What the turn is doing hands-off on the phone (State 10 — pill beside the bubble). */
    Working,

    /** The work done, its result on screen: a compact pill says so, for a moment (State 13). */
    Done,
}

/**
 * Where the floating assistant stands with the user (docs/voice-and-phone-control.md; 15-state spec).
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

    /** Inline sub-views inside the floating panel (States 4, 5, 6). */
    var addOpen by mutableStateOf(false)
    var modelOpen by mutableStateOf(false)
    var chatsOpen by mutableStateOf(false)

    /** A file being picked or the screen captured: nothing of the panel shows meanwhile. */
    var picking by mutableStateOf(false)
    var talk by mutableStateOf(false)

    /** The words heard go to the field, not straight to the chat: the user chose to type. */
    var typing by mutableStateOf(false)
    var draft by mutableStateOf("")
    var attached by mutableStateOf(emptyList<DraftFile>())

    /**
     * Last voice hearing ID seen when the panel opened (or dismissed): prevents stale mic warnings
     * from cluttering idle states while still showing fresh feedback when the user taps Mic/Talk.
     */
    var voiceProblemSeenId by mutableLongStateOf(0L)

    /** The assistant's choice for the turn in hand ([PhoneFinish]). */
    private var chosen: PhoneFinish? = null

    /** The user stopped the turn: its end shows nothing more. */
    private var stopped = false

    fun surface(asking: Boolean, working: Boolean): PanelSurface = when {
        picking -> PanelSurface.Closed
        open -> PanelSurface.Open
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
        looking = handsOff
        voiceProblemSeenId = latestVoiceId
    }

    fun openAdd(show: Boolean = !addOpen) {
        addOpen = show
        if (show) {
            modelOpen = false
            chatsOpen = false
            typing = false
        }
    }

    fun openModel() {
        modelOpen = true
        addOpen = false
        chatsOpen = false
        typing = false
    }

    fun openChats() {
        chatsOpen = true
        addOpen = false
        modelOpen = false
        typing = false
    }

    /** Closes any open inline sub-view (Chats, Model, or Add) first; returns true if one was closed. */
    fun dismissSubView(): Boolean = when {
        chatsOpen -> { chatsOpen = false; true }
        modelOpen -> { modelOpen = false; true }
        addOpen -> { addOpen = false; true }
        else -> false
    }

    /** The panel closed by the user: Talk ends, sub-views close, and a turn waiting on their look goes on. */
    fun closed() {
        open = false
        looking = false
        talk = false
        typing = false
        addOpen = false
        modelOpen = false
        chatsOpen = false
    }

    /** The turn is about to act: hands-off from now, the panel out of its way. Never while the user looks ([looking]). */
    fun cleared() {
        handsOff = true
        open = false
        talk = false
        typing = false
        addOpen = false
        modelOpen = false
        chatsOpen = false
        note = null
    }

    fun chose(what: PhoneFinish) {
        chosen = what
    }

    fun stopping() {
        stopped = true
    }

    /**
     * A turn ended, [failed] or not, its last [reply] in the chat shown — null when it ran in another. A turn
     * that worked hands-off shows its result, unless the user stopped it; any other leaves the panel as it is.
     */
    fun ended(failed: Boolean, reply: String?) {
        val shows = handsOff && !stopped
        val choice = chosen
        handsOff = false
        looking = false
        stopped = false
        chosen = null
        if (!shows) return
        when (PhoneFinish.after(choice, reply, failed)) {
            PhoneFinish.App -> note = PhoneFinish.note(reply)
            PhoneFinish.Answer -> opened()
        }
    }

    /** The note's moment is over. */
    fun noted() {
        note = null
    }
}
