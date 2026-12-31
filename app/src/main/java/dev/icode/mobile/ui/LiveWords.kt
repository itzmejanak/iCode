package dev.icode.mobile.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.StepWords
import dev.icode.mobile.domain.voice.LiveTranscript
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import kotlinx.coroutines.delay

/** What the one bubble of live voice says; an [act] is what the assistant does, else someone's words. */
internal data class LiveWords(val text: String, val act: StepWords.Act? = null)

/**
 * The one thing there is to read now (docs/voice-and-phone-control.md): the user's words while they say them, then the
 * step being [doing], then the answer while it is read. The pear shows the rest, so for that nothing stands here; as when
 * it [flash]es confused, because it listened and no word came. [inChat] has what is done and answered on the page already.
 */
internal fun liveWords(live: LiveVoiceState, words: LiveTranscript, doing: String?, flash: PearState? = null, inChat: Boolean = false): LiveWords? = when (live.phase) {
    LiveVoicePhase.Error -> live.error ?: "Voice issue"
    LiveVoicePhase.Speaking -> words.assistant.takeUnless { inChat }
    LiveVoicePhase.Awaiting, LiveVoicePhase.Listening -> words.user.ifBlank { if (flash == PearState.Confused) "I did not catch that" else "" }
    // Muted, it still works, and says so.
    LiveVoicePhase.Thinking, LiveVoicePhase.Muted -> return doing?.takeUnless { inChat || it.isBlank() }?.let { step(it) }
    LiveVoicePhase.Connecting, LiveVoicePhase.Idle -> null
}?.takeIf(String::isNotBlank)?.let { LiveWords(it) }

private fun step(doing: String) = StepWords.plain(doing).let { LiveWords(StepWords.now(it), StepWords.act(it)) }

/** [step], and a moment longer: between two of them the bubble neither goes nor comes. */
@Composable
internal fun rememberStep(step: String?): String? {
    var shown by remember { mutableStateOf(step) }
    LaunchedEffect(step) {
        if (step == null) delay(STEP_STAYS_MILLIS)
        shown = step
    }
    return step ?: shown
}

internal val StepWords.Act.icon: ImageVector
    get() = when (this) {
        StepWords.Act.Open -> Icons.AutoMirrored.Outlined.OpenInNew
        StepWords.Act.Touch -> Icons.Outlined.TouchApp
        StepWords.Act.Type -> Icons.Outlined.Keyboard
        StepWords.Act.Scroll -> Icons.Outlined.SwapVert
        StepWords.Act.Look -> Icons.Outlined.Search
        StepWords.Act.Wait -> Icons.Outlined.HourglassEmpty
        StepWords.Act.Run -> Icons.Outlined.Terminal
        StepWords.Act.Other -> Icons.Outlined.AutoAwesome
    }

private const val STEP_STAYS_MILLIS = 1_200L
