package dev.icode.mobile.ui.setup

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeAskHead
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.setup.ListenAsk
import dev.icode.mobile.domain.setup.ListenRules
import dev.icode.mobile.domain.setup.PartState
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import java.util.Locale

/** The way to the microphone: what a tap was for waits here while the user is asked who listens, then it happens. */
@Stable
internal class ListenGate {
    var waiting by mutableStateOf<(() -> Unit)?>(null)
        private set

    fun pass(snapshot: ICodeSnapshot, then: () -> Unit) {
        if (ListenRules.ask(snapshot, phoneLanguage()) == null) then() else waiting = then
    }

    fun close() { waiting = null }

    fun open() = waiting?.also { waiting = null }?.invoke()
}

/** The gate of a page, with its sheet. */
@Composable
internal fun rememberListenGate(): ListenGate {
    val gate = remember { ListenGate() }
    if (gate.waiting == null) return gate
    val snapshot = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val ask = ListenRules.ask(snapshot, phoneLanguage())
    LaunchedEffect(ask == null) { if (ask == null) gate.open() }
    if (ask != null) {
        IcodeAskSheet(ask.title, ask.words(snapshot), gate::close, face = { ListenFace() }) { ListenWays(ask, gateway::dispatch) }
    }
    return gate
}

/** The same question in the floating panel. */
@Composable
internal fun ListenQuestion(ask: ListenAsk, snapshot: ICodeSnapshot, dispatch: (ICodeIntent) -> Unit) {
    IcodeAskHead(ask.title, ask.words(snapshot)) { ListenFace() }
    ListenWays(ask, dispatch)
}

internal fun phoneLanguage(): String = Locale.getDefault().toLanguageTag()

/** A language as its speakers write it. */
internal fun languageName(tag: String): String = Locale.forLanguageTag(tag).let { locale -> locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) } }

@Composable
private fun ListenFace() = Pear(PearState.Listening, Modifier.size(IcodeKit.PearHead))

private val ListenAsk.title: String
    get() = when (this) {
        is ListenAsk.Offer -> if (works) "Keep your voice on the phone?" else "Listen on this phone"
        is ListenAsk.Wait -> "Listen on this phone"
    }

private fun ListenAsk.words(snapshot: ICodeSnapshot): String {
    val language = languageName(LocalModelCatalog.languageHeard(snapshot.voice.chosen(SpeechWay.Listening).language, phoneLanguage()))
    return when (this) {
        is ListenAsk.Offer -> "$language · $size · offline"
        is ListenAsk.Wait -> if (state is PartState.Failed) "$language · offline" else "It listens once this is here"
    }
}

@Composable
private fun ListenWays(ask: ListenAsk, dispatch: (ICodeIntent) -> Unit) {
    val android = { dispatch(SetupIntent.ListenWithAndroid) }
    when (ask) {
        is ListenAsk.Offer -> {
            IcodeButton("Download", { dispatch(SetupIntent.ListenHere(ask.model.id)) }, Modifier.fillMaxWidth())
            IcodeButton(if (ask.works) "Not Now" else "Use Android Instead", android, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
        }
        is ListenAsk.Wait -> {
            val name = ListenRules.shortName(ask.model)
            when (val state = ask.state) {
                is PartState.Failed -> {
                    IcodeJob(Icons.Outlined.Download, name, state.words, state.fraction, tone = IcodeTone.Error)
                    IcodeButton("Retry", { dispatch(SetupIntent.Retry(SetupPart.Listening)) }, Modifier.fillMaxWidth())
                }
                is PartState.Coming -> IcodeJob(Icons.Outlined.Download, name, state.words, state.fraction ?: 0f)
                else -> IcodeJob(Icons.Outlined.Download, name, "Starting…", 1f)
            }
            IcodeButton("Use Android Instead", android, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
        }
    }
}
