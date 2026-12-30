package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.PearTap
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.phone.PearGround
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.PearMoments
import dev.icode.mobile.ui.seen

/**
 * The pear of the chat page (docs/design-and-navigation.md), while the floating one is away: large over an empty chat,
 * where it [greets], and small [onField] once there is something to read; never both. It shows what the floating one
 * would, and how a turn ended too: here one sees it.
 */
internal class ChatPear(val overlay: PhoneOverlay, val moments: PearMoments, val greets: PearState, val onField: Boolean)

@Composable
internal fun rememberChatPear(snapshot: ICodeSnapshot, greets: PearState): ChatPear {
    val overlay = PhoneOverlay.of(snapshot, PearGround.Chat, looking = false)
    val moments = remember { PearMoments() }
    var ends by remember { mutableIntStateOf(snapshot.assistant.ended?.number ?: 0) }
    LaunchedEffect(snapshot) {
        moments.news(snapshot)
        snapshot.assistant.ended?.takeIf { it.number != ends }?.let {
            ends = it.number
            moments.ended(it, seen = false)
        }
    }
    val now by rememberUpdatedState(overlay)
    LaunchedEffect(moments) { moments.passing(free = { now.look == PearState.Idle && !now.asking }, show = {}) }
    // Live voice has a face of its own, and who put the assistant away finds none in the way here either.
    return ChatPear(overlay, moments, greets, onField = !overlay.liveVoice && !snapshot.phone.bubbleAway)
}

/** [pear], [size] high: a tap leads to what it shows ([PearTap]) — to a step ([onOpen]), or to the [onNewest]. */
@Composable
internal fun ChatPearFace(pear: ChatPear, rows: List<AssistantEntry>, size: Dp, onOpen: (row: String, step: String?) -> Unit, onNewest: () -> Unit, modifier: Modifier = Modifier) {
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val overlay = pear.overlay
    val moment = pear.moments.last ?: pear.greets.takeIf { rows.isEmpty() }
    val shown = PearState.shown(overlay.look, overlay.asking, finger = false, pear.moments.flash, moment, resting = null)
    Box(
        modifier.size(size)
            .semantics { contentDescription = PearState.words(overlay.look, overlay.asking, moment) }
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                when (val to = PearTap.of(shown, snapshot.assistant, snapshot.codingAgents.pendingActions, rows)) {
                    PearTap.Silence -> gateway.dispatch(VoiceIntent.Silence)
                    is PearTap.Chat -> gateway.dispatch(ICodeIntent.OpenAssistantSession(to.session))
                    is PearTap.Step -> onOpen(to.row, to.step)
                    PearTap.Newest -> onNewest()
                }
                pear.moments.over()
            },
    ) {
        Pear(seen(if (pressed) PearState.Pressed else shown, overlay.commands), Modifier.fillMaxSize())
    }
}

/**
 * What the end of the chat leaves free, so that the pear on the field stands on no words: Copy and Play leave the right
 * of their row to it, and while a turn works its line is under the chat, beside the pear.
 */
@Composable
internal fun chatFoot(pear: ChatPear, state: AssistantState, last: AssistantEntry?): Dp = when {
    !pear.onField -> IcodeSpacing.Gutter
    state.turn != null -> IcodeSpacing.Gutter * 2
    last is AssistantEntry.Answer && state.failure == null -> IcodeSpacing.Gutter
    else -> IcodeSizes.Bubble
}
