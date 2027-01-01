package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeFoot
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeStateHead
import dev.icode.mobile.designsystem.IcodeStepPage
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.setup.SetupDefaults
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceRows
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.VoiceWho
import dev.icode.mobile.domain.voice.phoneLanguage
import dev.icode.mobile.domain.voice.with
import dev.icode.mobile.ui.setup.LanguageRow
import dev.icode.mobile.ui.setup.LanguageSheet
import dev.icode.mobile.ui.setup.PlayKey
import dev.icode.mobile.ui.setup.ReadAloudRow
import dev.icode.mobile.ui.setup.WhoRow
import dev.icode.mobile.ui.setup.WhoSheet

private enum class VoiceSheet { Language, Listener, Speaker }

/**
 * The language, who listens and who speaks: chosen already, and small, offline and private where the language allows
 * it. The rows and sheets are those of Settings, over a draft: until Use This, nothing changes and nothing is brought.
 */
@Composable
internal fun VoicePage(snapshot: ICodeSnapshot, dispatch: (ICodeIntent) -> Unit) {
    val phone = phoneLanguage()
    val voice = snapshot.voice
    // Null: the phone's own.
    var language by rememberSaveable { mutableStateOf(voice.language) }
    // Who listens and who speaks, a model or a provider by its id; null: what iCode begins the language with, and who speaks now.
    var listener by rememberSaveable { mutableStateOf<String?>(null) }
    var speaker by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf<VoiceSheet?>(null) }
    val listens = voice.whoIs(listener) ?: SetupDefaults.listening(language ?: phone)?.let(VoiceWho::Here) ?: VoiceWho.Service(SpeechProvider.Android)
    val speaks = voice.whoIs(speaker)
    val draft = voice.copy(language = language).with(SpeechWay.Listening, listens).let { if (speaks == null) it else it.with(SpeechWay.Speaking, speaks) }
    val rows = VoiceRows(draft, phone)
    val models = listOfNotNull(listens, speaks).filterIsInstance<VoiceWho.Here>().map { it.model }
    val size = models.sumOf(voice.localModels::missingMb)
    IcodeStepPage(
        SetupPage.Voice.step, SETUP_STEPS,
        foot = {
            IcodeFoot(if (size > 0) ByteSize.fromMegabytes(size) else "No download") {
                IcodeButton("Later", { dispatch(SetupIntent.Answered(SetupPage.Voice)) }, tone = ButtonTone.Other)
                IcodeButton("Use This", {
                    dispatch(SpeechIntent.ChooseLanguage(language))
                    val now = VoiceRows(voice, phone)
                    if (listens is VoiceWho.Here) dispatch(now.bring(listens.model)) else dispatch(SpeechIntent.Use((listens as VoiceWho.Service).provider.id, SpeechWay.Listening))
                    if (speaks != null) {
                        now.choose(SpeechWay.Speaking, speaks).forEach(dispatch)
                        if (speaks is VoiceWho.Here && !voice.localModels.ready(speaks.model)) dispatch(now.bring(speaks.model))
                    }
                    dispatch(SetupIntent.Answered(SetupPage.Voice))
                })
            }
        },
    ) {
        val goes = when {
            listens !is VoiceWho.Service -> "Your voice stays on this phone."
            listens.provider.kind == SpeechProviderKind.Android -> "Android may send your voice to Google."
            else -> "Your voice goes to ${listens.provider.name}."
        }
        IcodeStateHead("Talk to it", goes) {
            Pear(PearState.Listening, Modifier.size(IcodeKit.PearRows))
        }
        LanguageRow(draft, phone) { sheet = VoiceSheet.Language }
        WhoRow(SpeechWay.Listening, rows, dispatch, { sheet = VoiceSheet.Listener }, onFix = null)
        WhoRow(SpeechWay.Speaking, rows, dispatch, { sheet = VoiceSheet.Speaker }, onFix = null, words = "Playing a sample…".takeIf { voice.speaking }) {
            // Only who speaks already can be heard: a choice made here is still a draft.
            if (speaks == null || speaks == VoiceRows(voice, phone).who(SpeechWay.Speaking)) PlayKey(voice.speaking, "a sample", dispatch, VoiceIntent.Sample)
        }
        ReadAloudRow(voice, dispatch)
    }
    when (sheet) {
        VoiceSheet.Language -> LanguageSheet(draft.languageUsed(phone), phone, rows, { sheet = null }) { chosen ->
            language = chosen
            // Android, once chosen, stays; a recognizer goes with its language.
            if (listens is VoiceWho.Here) listener = null
            sheet = null
        }
        VoiceSheet.Listener -> WhoSheet(SpeechWay.Listening, draft, phone, rows, dispatch, ways = null, { sheet = null }) { who ->
            listener = who.id
            sheet = null
        }
        VoiceSheet.Speaker -> WhoSheet(SpeechWay.Speaking, draft, phone, rows, dispatch, ways = null, { sheet = null }) { who ->
            speaker = who.id
            sheet = null
        }
        null -> Unit
    }
}

private val VoiceWho.id: String
    get() = when (this) {
        is VoiceWho.Here -> model.id
        is VoiceWho.Service -> provider.id
    }

private fun VoiceState.whoIs(id: String?): VoiceWho? =
    id?.let(LocalModelCatalog::byId)?.let(VoiceWho::Here) ?: providers.firstOrNull { it.id == id }?.let(VoiceWho::Service)
