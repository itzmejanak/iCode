package dev.icode.mobile.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeDock
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceHelp
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.VoiceTrouble
import dev.icode.mobile.domain.voice.phoneLanguage
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route

// The one button that helps when voice fails, the same in the chat, the floating panel and live voice
// (design/v2/settings/Voice Settings Redesign.html, "The same everywhere").

/** Does what helps: [show]s the place where it is put right, which ends a conversation that is [live], or does it [again]. */
internal fun VoiceTrouble.help(live: Boolean, dispatch: (ICodeIntent) -> Unit, again: () -> Unit, show: (BackgroundPlace) -> Unit) {
    val place = help?.place ?: return again()
    if (live) dispatch(LiveVoiceIntent.Stop)
    if (help == VoiceHelp.Account) provider?.let { dispatch(SpeechIntent.Edit(it)) }
    show(place)
}

/** The same from the chat, whose Back leads there again. */
internal fun NavigationActions.help(trouble: VoiceTrouble, live: Boolean, dispatch: (ICodeIntent) -> Unit) =
    trouble.help(live, dispatch, again = { dispatch(if (live) LiveVoiceIntent.Start(VoiceFrom.Chat) else VoiceIntent.Listen(VoiceFrom.Chat)) }) { place ->
        navigate(
            when (place) {
                BackgroundPlace.VoiceService -> Route.SpeechProvider
                BackgroundPlace.AssistantProviders -> Route.AssistantProviders
                else -> Route.VoiceSettings
            },
        )
    }

/** Why nothing was heard in the chat, on the message field. It goes once it is put right, or the [draft] is written on. */
@Composable
internal fun VoiceTroubleDock(voice: VoiceState, draft: String, onHelp: (VoiceTrouble) -> Unit) {
    val hearing = voice.heard?.id ?: 0L
    var written by rememberSaveable { mutableStateOf(draft) }
    var seen by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(draft) {
        if (draft != written) seen = hearing
        written = draft
    }
    val trouble = VoiceTrouble.of(voice, phoneLanguage(), VoiceFrom.Chat)?.takeIf { hearing > seen } ?: return
    IcodeDock(trouble.title, trouble.words, fraction = 1f, tone = IcodeTone.Error, lead = { KitIcon(Icons.Outlined.Mic, IcodeColors.Error) }) {
        trouble.help?.let { IcodeButton(it.label, { onHelp(trouble) }, mini = true) }
    }
}
