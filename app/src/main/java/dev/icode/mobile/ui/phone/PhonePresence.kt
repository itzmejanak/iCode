package dev.icode.mobile.ui.phone

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.ui.screens.tools.DraftFile

/** What the panel's window shows (docs/voice-and-phone-control.md; owner's design, 2026-12-03). */
internal enum class PanelSurface {
    /** Nothing: the bubble alone. */
    Closed,

    /** The panel: the chat shown, and what to send it. */
    Open,

    /** What the turn waits on, on its own card, while it works on the phone. */
    Asking,

    /** What the turn is doing, a line at the bottom, while it works on the phone. */
    Working,

    /** The work done, its result on screen: a note says so, for a moment. */
    Done,
}

/**
 * Where the floating assistant stands with the user (docs/voice-and-phone-control.md; owner's design,
 * 2026-12-03). Opened, the panel shows the chat, and the answers stay in it. Once a turn first acts on
 * the phone it is hands-off: the panel gives way, and the glow, the working bubble and the turn's step
 * show while it works. Opened again meanwhile, the user is looking, and the turn's next act waits until
 * they close it. When it is done, the user sees the app with a note, or the panel with the answer, as
 * [PhoneFinish] says. Talk keeps the conversation going by voice: each answer read, it listens again.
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

    /** A file being picked or the screen captured: nothing of the panel shows meanwhile. */
    var picking by mutableStateOf(false)
    var talk by mutableStateOf(false)

    /** The words heard go to the field, not straight to the chat: the user chose to type. */
    var typing by mutableStateOf(false)
    var draft by mutableStateOf("")
    var attached by mutableStateOf(emptyList<DraftFile>())

    /** Talk sent a message: once it is answered, and read, it listens again. */
    var answering = false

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
    fun opened() {
        open = true
        picking = false
        note = null
        looking = handsOff
    }

    /** The panel closed by the user: Talk ends, and a turn waiting on their look goes on. */
    fun closed() {
        open = false
        looking = false
        talk = false
        typing = false
    }

    /** The turn is about to act: hands-off from now, the panel out of its way. Never while the user looks ([looking]). */
    fun cleared() {
        handsOff = true
        open = false
        talk = false
        typing = false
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
