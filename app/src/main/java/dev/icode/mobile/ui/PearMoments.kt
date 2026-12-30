package dev.icode.mobile.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.icode.mobile.domain.AssistantTurnEnd
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.voice.VoiceFrom
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** What just happened, for the pear to show for its moment ([PearState.lasts]): each told once, by a fact of the snapshot. */
@Stable
internal class PearMoments {
    /** What startled it, over whatever goes on: [PearState.Surprised] or [PearState.Confused]. */
    var flash by mutableStateOf<PearState?>(null)
        private set

    /** How the last turn ended, or its greeting: shown once nothing goes on, until it has passed or the user looks. */
    var last by mutableStateOf<PearState?>(null)
        private set

    val none: Boolean get() = flash == null && last == null

    private var began = false
    private var ends = 0
    private var cutIns = 0
    private var hearing = 0L

    /** It listened in vain, and has shown so: in a live talk, which listens again by itself, silence is not told twice. */
    private var puzzled = false

    /** What is new in [next]; what the first one holds happened before. */
    fun news(next: ICodeSnapshot) {
        val end = next.assistant.ended
        val stopped = end != null && end.number != ends && end.stopped
        val cutIn = next.voice.cutIns != cutIns
        val heard = next.voice.heard?.takeIf { it.final && it.id != hearing && it.from != VoiceFrom.Test }
        ends = end?.number ?: 0
        cutIns = next.voice.cutIns
        if (heard != null) hearing = heard.id
        if (began) when {
            stopped || cutIn -> flash = PearState.Surprised
            heard?.wordless == true && !(puzzled && heard.from == VoiceFrom.Live) -> flash = PearState.Confused
        }
        if (heard != null) puzzled = heard.wordless
        if (next.assistant.turn != null) last = null
        began = true
    }

    /** A turn came to its [end]; one the user has [seen] end has nothing more to say, nor has what was there before it. */
    fun ended(end: AssistantTurnEnd, seen: Boolean) {
        last = PearState.of(end).takeUnless { seen }
    }

    /** The pear has just been turned on. */
    fun greet() {
        last = PearState.Hello
    }

    /** The user looks, or it is out of sight: nothing is left to say. */
    fun over() {
        flash = null
        last = null
    }

    /** Lets each pass in its time, which for how a turn ended begins once the pear is [free] to show it: an answer may be read aloud first. */
    suspend fun passing(free: () -> Boolean, show: () -> Unit): Unit = coroutineScope {
        launch {
            snapshotFlow { flash }.collectLatest { shown ->
                delay(shown?.lasts ?: return@collectLatest)
                flash = null
                show()
            }
        }
        launch {
            snapshotFlow { last.takeIf { flash == null && free() } }.collectLatest { shown ->
                delay(shown?.lasts ?: return@collectLatest)
                last = null
                show()
            }
        }
    }
}

/** [wanted], but the state before it stays long enough to be seen ([PearState.wait]), and so does each of the [commands]. */
@Composable
internal fun seen(wanted: PearState, commands: Int): PearState {
    var state by remember { mutableStateOf(wanted) }
    var since by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var told by remember { mutableIntStateOf(commands) }
    LaunchedEffect(wanted, commands) {
        suspend fun to(next: PearState) {
            if (next == state) return
            delay(PearState.wait(state, SystemClock.uptimeMillis() - since, next))
            state = next
            since = SystemClock.uptimeMillis()
        }
        if (PearState.missed(commands, told, wanted)) to(PearState.Working)
        to(wanted)
        told = commands
    }
    return state
}
