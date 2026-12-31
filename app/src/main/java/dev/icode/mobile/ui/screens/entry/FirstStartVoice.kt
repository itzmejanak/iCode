package dev.icode.mobile.ui.screens.entry

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeFoot
import dev.icode.mobile.designsystem.IcodeIconKey
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeStateHead
import dev.icode.mobile.designsystem.IcodeStepPage
import dev.icode.mobile.designsystem.IcodeSwitch
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.setup.ListenRules
import dev.icode.mobile.domain.setup.SetupDefaults
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpokenReplies
import dev.icode.mobile.ui.screens.settings.TTS_SETTINGS
import dev.icode.mobile.ui.screens.settings.openFirst
import dev.icode.mobile.ui.setup.languageName
import dev.icode.mobile.ui.setup.phoneLanguage

private enum class VoiceSheet { Language, Listener }

/** The language, who listens and who speaks: chosen already, and small, offline and private where the language allows it. */
@Composable
internal fun VoicePage(snapshot: ICodeSnapshot, dispatch: (ICodeIntent) -> Unit) {
    val phone = phoneLanguage()
    val voice = snapshot.voice
    // Null: the phone's own.
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    var android by rememberSaveable { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf<VoiceSheet?>(null) }
    val tag = language ?: phone
    val model = SetupDefaults.listening(tag)
    val here = model?.takeUnless { android }
    val size = here?.let(voice.localModels::missingMb) ?: 0
    IcodeStepPage(
        SetupPage.Voice.step, SETUP_STEPS,
        foot = {
            IcodeFoot(if (size > 0) ByteSize.fromMegabytes(size) else "No download") {
                IcodeButton("Later", { dispatch(SetupIntent.Answered(SetupPage.Voice)) }, tone = ButtonTone.Other)
                IcodeButton("Use This", {
                    if (here != null) {
                        dispatch(SetupIntent.ListenHere(here.id, language))
                    } else {
                        voice.providers.firstOrNull { it.id == SpeechProvider.ANDROID }?.let { dispatch(SpeechIntent.Save(it.copy(language = language), key = null)) }
                        dispatch(SetupIntent.ListenWithAndroid)
                    }
                    dispatch(SetupIntent.Answered(SetupPage.Voice))
                })
            }
        },
    ) {
        IcodeStateHead("Talk to it", if (here != null) "Your voice stays on this phone." else "Android may send your voice to Google.") {
            Pear(PearState.Listening, Modifier.size(IcodeKit.PearAsk))
        }
        IcodeChoice(Icons.Outlined.Language, languageName(tag), if (language == null) "Your phone's language" else "Tap for another", onClick = { sheet = VoiceSheet.Language }) { Chevron() }
        // Only where there is a choice to make.
        val choose = { sheet = VoiceSheet.Listener }.takeIf { model != null }
        IcodeChoice(Icons.Outlined.Mic, listenerName(here), listenerWords(here, model, tag, size), onClick = choose) { if (choose != null) Chevron() }
        PhoneVoiceRow(snapshot, dispatch)
        val aloud = voice.spoken != SpokenReplies.Off
        val setAloud = { on: Boolean -> dispatch(VoiceIntent.ChooseSpokenReplies(if (on) SpokenReplies.InBubble else SpokenReplies.Off)) }
        Row(Modifier.fillMaxWidth().clickable { setAloud(!aloud) }.heightIn(min = IcodeSizes.TouchTarget).padding(horizontal = IcodeKit.Gap), verticalAlignment = Alignment.CenterVertically) {
            Text("Read answers aloud", Modifier.weight(1f), style = IcodeType.Body)
            IcodeSwitch(aloud, onChange = setAloud)
        }
    }
    when (sheet) {
        VoiceSheet.Language -> LanguageSheet(tag, phone, onClose = { sheet = null }) { chosen ->
            language = chosen
            sheet = null
        }
        VoiceSheet.Listener -> if (model != null) {
            IcodeAskSheet("Who listens", languageName(tag), onClose = { sheet = null }, face = { Pear(PearState.Listening, Modifier.size(IcodeKit.PearHead)) }) {
                val sizeHere = voice.localModels.missingMb(model)
                IcodeOption(listenerName(model), listenerWords(model, model, tag, sizeHere), chosen = !android, onClick = { android = false; sheet = null })
                IcodeOption(listenerName(null), "May send your voice to Google", chosen = android, onClick = { android = true; sheet = null })
            }
        }
        null -> Unit
    }
}

private fun listenerName(here: LocalModelSpec?) = if (here != null) "On this phone" else "Android"

private fun listenerWords(here: LocalModelSpec?, offered: LocalModelSpec?, tag: String, mb: Int): String = when {
    here != null -> listOfNotNull(ListenRules.shortName(here), ByteSize.fromMegabytes(mb).takeIf { mb > 0 }, "offline").joinToString(" · ")
    offered != null -> "No download"
    else -> "TinyASR has not got ${languageName(tag)} yet"
}

/** The phone's own voice, to hear before it is chosen; Android's page has the others. */
@Composable
private fun PhoneVoiceRow(snapshot: ICodeSnapshot, dispatch: (ICodeIntent) -> Unit) {
    val context = LocalContext.current
    val voice = snapshot.voice
    IcodeChoice(
        Icons.AutoMirrored.Outlined.VolumeUp, "Phone's voice",
        if (voice.speaking) "Playing a sample…" else voice.failures[SpeechProvider.ANDROID] ?: "Ready, no download",
        onClick = { context.openFirst(Intent(TTS_SETTINGS), Intent(Settings.ACTION_SETTINGS)) },
    ) {
        if (voice.speaking) {
            IcodeIconKey(Icons.Outlined.Stop, "Stop the sample", { dispatch(VoiceIntent.Silence) })
        } else {
            IcodeIconKey(Icons.Outlined.PlayArrow, "Play a sample", { dispatch(VoiceIntent.Sample) })
        }
        Chevron()
    }
}

/** The phone's language first, then every other one that can be heard on the phone. */
@Composable
private fun LanguageSheet(tag: String, phone: String, onClose: () -> Unit, onChoose: (String?) -> Unit) {
    val others = remember(phone) {
        val own = SpeechRules.languageCode(phone)
        LocalModelCatalog.sttModels().flatMapTo(sortedSetOf()) { it.languages }.filter { it != own }.map { it to languageName(it) }.sortedBy { it.second }
    }
    IcodeAskSheet("Your language", "What you speak to iCode", onClose, face = { Pear(PearState.Listening, Modifier.size(IcodeKit.PearHead)) }) {
        LazyColumn(Modifier.heightIn(max = IcodeSizes.LicenceText), verticalArrangement = Arrangement.spacedBy(IcodeKit.Gap)) {
            item { IcodeOption(languageName(phone), "Your phone's language", SpeechRules.languageCode(tag) == SpeechRules.languageCode(phone), { onChoose(null) }) }
            items(others, key = { it.first }) { (code, name) ->
                IcodeOption(name, ListenRules.shortName(LocalModelCatalog.knowing(code).first()), code == SpeechRules.languageCode(tag), { onChoose(code) })
            }
        }
    }
}
