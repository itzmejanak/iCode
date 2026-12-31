package dev.icode.mobile.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeDock
import dev.icode.mobile.designsystem.IcodeIconKey
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.languageName
import dev.icode.mobile.domain.voice.phoneLanguage
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceRows
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.ui.setup.DockFace

/**
 * Voice tried out where it is set up: iCode shows what it heard and says it back. What is heard here goes nowhere
 * else. Without the microphone, this is where that is asked for.
 */
@Composable
internal fun VoiceTryDock(voice: VoiceState, phone: String, rows: VoiceRows, dispatch: (ICodeIntent) -> Unit) {
    val trial = rememberTrial(voice, rows.trying.id, dispatch)
    val heard = trial.heard
    var repeated by rememberSaveable { mutableLongStateOf(NONE) }
    LaunchedEffect(heard?.id, heard?.final) {
        val words = heard?.sent ?: return@LaunchedEffect
        if (repeated == heard.id) return@LaunchedEffect
        repeated = heard.id
        dispatch(VoiceIntent.Read(TRIED, words))
    }
    when {
        !voice.microphone -> IcodeDock("Microphone", "Allow it to speak to iCode", last = true, lead = { KitIcon(Icons.Outlined.Mic, IcodeColors.Amber) }) {
            IcodeButton("Allow", { dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone)) }, mini = true)
        }
        voice.live.active -> IcodeDock("Try it", "Once live voice has ended", last = true, lead = { DockFace(PearState.Hello) }, end = {})
        heard == null -> IcodeDock("Try it", rows.until ?: "Say something, it says it back", last = true, lead = { DockFace(PearState.Hello) }) { IcodeButton("Speak", trial.start, mini = true) }
        !heard.final -> IcodeDock("Listening…", heard.text.ifBlank { "In ${languageName(voice.languageUsed(phone))}" }, last = true, lead = { DockFace(PearState.Listening) }) {
            IcodeButton("Done", { dispatch(VoiceIntent.FinishListening) }, mini = true)
        }
        heard.problem == null -> IcodeDock("“${heard.text}”", "That is what it heard", last = true, lead = { DockFace(if (voice.speaking) PearState.Speaking else PearState.Happy) }) { Again(trial.start) }
        heard.wordless -> IcodeDock("Nothing was heard", "Try it a little closer", last = true, lead = { DockFace(PearState.Confused) }) { Again(trial.start) }
        else -> IcodeDock("It could not listen", why(voice, rows.trying, heard), last = true, lead = { DockFace(PearState.Sad) }) { Again(trial.start) }
    }
}

/**
 * One cloud service tried out on its own page, also while another listens: what it hears shows here and goes nowhere.
 * It is tried as it is kept, so not while something is being [typing].
 */
@Composable
internal fun VoiceTryRow(voice: VoiceState, provider: SpeechProvider, typing: Boolean, dispatch: (ICodeIntent) -> Unit) {
    val trial = rememberTrial(voice, provider.id, dispatch)
    val heard = trial.heard
    val listens: @Composable (Boolean) -> Unit = { again -> IcodeIconKey(Icons.Outlined.Mic, if (again) "Listen again" else "Try listening", trial.start) }
    val row: @Composable (String, String, IcodeTone, @Composable () -> Unit) -> Unit = { title, words, tone, end -> IcodeChoice(Icons.Outlined.GraphicEq, title, words, tone = tone, titleLines = 2) { end() } }
    when {
        !voice.microphone -> row("Try it", "The microphone is off", IcodeTone.Neutral) { IcodeButton("Allow", { dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone)) }, mini = true) }
        voice.live.active -> row("Try it", "Once live voice has ended", IcodeTone.Neutral) {}
        // The microphone is open: whatever is typed meanwhile, it can be closed here.
        heard?.final == false -> row("Listening…", heard.text.ifBlank { "In ${languageName(voice.languageUsed(phoneLanguage()))}" }, IcodeTone.Neutral) { IcodeButton("Done", { dispatch(VoiceIntent.FinishListening) }, mini = true) }
        typing -> row("Try it", "Once it is saved", IcodeTone.Neutral) {}
        heard == null -> row("Try it", "What it hears shows here", IcodeTone.Neutral) { listens(false) }
        heard.problem == null -> row("“${heard.text}”", "That is what it heard", IcodeTone.Neutral) { listens(true) }
        heard.wordless -> row("Nothing was heard", "Try it a little closer", IcodeTone.Neutral) { listens(true) }
        else -> row("It could not listen", why(voice, provider, heard), IcodeTone.Error) { listens(true) }
    }
}

/** Listening tried on a page: what is [heard] there, none of another page's or of before. */
private class Trial(val heard: Heard?, val start: () -> Unit)

@Composable
private fun rememberTrial(voice: VoiceState, id: String, dispatch: (ICodeIntent) -> Unit): Trial {
    var tried by rememberSaveable(id) { mutableStateOf(false) }
    val heard = voice.heard?.takeIf { tried && it.from == VoiceFrom.Test }
    val listens by rememberUpdatedState(heard?.final == false)
    val gone by rememberUpdatedState(dispatch)
    DisposableEffect(Unit) { onDispose { if (listens) gone(VoiceIntent.CancelListening) } }
    return Trial(heard) {
        tried = true
        dispatch(SpeechIntent.Test(id))
    }
}

/** Why [provider] could not listen, in few words. */
private fun why(voice: VoiceState, provider: SpeechProvider, heard: Heard): String =
    voice.failures[provider.id]?.takeIf { it.concerns(SpeechWay.Listening) }?.let { SpeechRules.reason(it, provider) } ?: heard.problem.orEmpty()

@Composable
private fun Again(start: () -> Unit) = IcodeButton("Again", start, mini = true)

/** What is said back, by its key while it is read ([VoiceIntent.Read]). */
private const val TRIED = "voice-tried"
private const val NONE = -1L
