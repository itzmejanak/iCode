package dev.icode.mobile.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.runtime.Composable
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeDock
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.setup.ListenRules
import dev.icode.mobile.domain.setup.PartState
import dev.icode.mobile.domain.setup.Readiness
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.ui.setup.phoneLanguage

/** Who listens, in a few words: on this phone, its recognizer. */
internal fun listenerWords(snapshot: ICodeSnapshot, listener: SpeechProvider): String {
    if (listener.kind != SpeechProviderKind.Local) return SpeechRules.where(listener)
    val models = snapshot.voice.localModels
    val model = models.hearingModel(listener.model, listener.language, phoneLanguage()) ?: return "It does not know this language"
    return "${ListenRules.shortName(model)} · ${if (models.ready(model)) "offline" else "not downloaded"}"
}

/** Beside a larger recognizer, the small one: tried first, then one tap keeps it and frees the other's room. */
@Composable
internal fun SmallerRecognizer(snapshot: ICodeSnapshot, dispatch: (ICodeIntent) -> Unit) {
    val offer = ListenRules.smaller(snapshot, phoneLanguage()) ?: return
    val small = ListenRules.shortName(offer.small)
    val language = offer.language
    if (offer.inUse) {
        IcodeJob(Icons.Outlined.Check, "$small is in use", "Keep it and free ${ByteSize.fromMegabytes(offer.large.sizeMb)}", null, tone = IcodeTone.Success) {
            IcodeButton("Go Back", { dispatch(SetupIntent.ListenHere(offer.large.id, language)) }, tone = ButtonTone.Quiet, mini = true)
            IcodeButton("Keep", { dispatch(LocalModelIntent.Remove(offer.large.id)) }, mini = true)
        }
        return
    }
    val coming = Readiness.of(snapshot).listening.takeIf { snapshot.setup.wishes.listening == offer.small.id }
    when (coming) {
        is PartState.Coming -> IcodeJob(Icons.Outlined.Download, small, coming.words, coming.fraction ?: 0f)
        is PartState.Failed -> IcodeJob(Icons.Outlined.Download, small, coming.words, coming.fraction, tone = IcodeTone.Error) {
            IcodeButton("Retry", { dispatch(SetupIntent.Retry(SetupPart.Listening)) }, mini = true)
        }
        else -> IcodeJob(Icons.Outlined.Download, "A smaller one: $small", "${ByteSize.fromMegabytes(offer.small.sizeMb)} instead of ${offer.large.sizeMb}", null) {
            IcodeButton("Try It", { dispatch(SetupIntent.ListenHere(offer.small.id, language)) }, mini = true)
        }
    }
}

/** The microphone is not allowed: said on the bottom bar, so the page keeps its place. */
@Composable
internal fun MicrophoneDock(onAllow: () -> Unit) =
    IcodeDock("Microphone", "Allow it to speak to iCode", lead = { KitIcon(Icons.Outlined.Mic, IcodeColors.Amber) }) { IcodeButton("Allow", onAllow, mini = true) }
