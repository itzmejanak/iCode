package dev.icode.mobile.ui.screens.settings

import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSelect
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LabeledTextField
import dev.icode.mobile.designsystem.SettingRow
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechField
import dev.icode.mobile.domain.voice.SpeechProblem
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceRules
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.Voices
import dev.icode.mobile.ui.LocalICodeGateway

// The tabs of a speech provider's page (docs/voice-and-phone-control.md): each edits the same draft, and
// holds only what its kind has.

/** Its key as the page holds it: typed here, saved already, or linked to one of the [assistants]'s. */
internal class KeyField(val typed: String, val saved: Boolean, val assistants: List<Pair<String, String>>, val onType: (String) -> Unit, val onReplace: () -> Unit)

@Composable
internal fun GeneralTab(draft: SpeechProvider, key: KeyField, problem: SpeechProblem?, onRemove: (() -> Unit)?, onChange: (SpeechProvider) -> Unit) {
    val kind = draft.kind
    fun wrong(field: SpeechField) = problem?.takeIf { it.field == field }?.words
    IcodeSection("General") {
        if (kind != SpeechProviderKind.Android) {
            LabeledTextField("Name", draft.name, { onChange(draft.copy(name = it)) }, placeholder = kind.label, problem = wrong(SpeechField.Name))
        }
        if (kind.needsKey || kind.asksAddress) KeyFields(draft, key, wrong(SpeechField.Key), onChange)
        kind.speaking?.regions?.let { regions -> RegionField(regions, draft.region, wrong(SpeechField.Region)) { onChange(draft.copy(region = it)) } }
        if (kind.asksAddress) {
            LabeledTextField(
                "Server address", draft.address.orEmpty(), { onChange(draft.copy(address = it)) },
                placeholder = "https://… or http://127.0.0.1:…", literal = true, problem = wrong(SpeechField.Address),
            )
        }
        LabeledTextField(
            "Language", draft.language.orEmpty(), { onChange(draft.copy(language = it)) },
            placeholder = "Automatic: the phone's", literal = true, problem = wrong(SpeechField.Language),
        )
    }
    onRemove?.let { IcodeTextButton("Remove provider", it, tint = IcodeColors.Error) }
}

@Composable
private fun KeyFields(draft: SpeechProvider, key: KeyField, problem: String?, onChange: (SpeechProvider) -> Unit) {
    if (key.assistants.isNotEmpty() || draft.keyFrom != null) {
        IcodeSelect(
            options = listOf(null) + (key.assistants.map { it.first } + listOfNotNull(draft.keyFrom)).distinct(),
            selected = draft.keyFrom,
            optionLabel = { id -> if (id == null) "A key of its own" else key.assistants.firstOrNull { it.first == id }?.second ?: "The assistant's key" },
            optionDescription = { id -> "Linked, never copied".takeIf { id != null } },
            onSelect = { onChange(draft.copy(keyFrom = it)) },
            label = "Key from",
        )
    }
    if (draft.keyFrom != null) return
    if (key.saved) {
        IcodeSection("API key") {
            IcodeCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("••••••••", style = IcodeType.Mono)
                        Text("Saved, never shown again", style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary))
                    }
                    IcodeTextButton("Replace", key.onReplace, compact = true)
                }
            }
        }
    } else {
        LabeledTextField("API key", key.typed, key.onType, placeholder = if (draft.kind.needsKey) "Paste the key" else "Optional", secret = true, problem = problem)
    }
}

/** [live]: the provider as saved, while nothing typed differs from it: only then can it be tested or used. */
@Composable
internal fun ListeningTab(draft: SpeechProvider, live: SpeechProvider?, voice: VoiceState, onChange: (SpeechProvider) -> Unit) {
    val kind = draft.kind
    IcodeSection("Listening") {
        RouteLine("Audio", SpeechRules.where(draft))
        val test = live?.let { rememberSpeechTest(voice, it) }
        val buttons: RowAction? = test?.let { { SpeechTestButtons(it) } }
        val words: @Composable () -> Unit = { test?.let { SpeechTestWords(it) } }
        when {
            kind == SpeechProviderKind.Android -> AndroidSettings("Voice input", "Android's speech recognition", Icons.Outlined.GraphicEq, Settings.ACTION_VOICE_INPUT_SETTINGS)
            kind == SpeechProviderKind.Local -> SpeechModel(draft, voice, words, buttons, onChange)
            kind.models.isNotEmpty() -> IcodeSelect(
                options = kind.models,
                selected = draft.modelUsed ?: kind.models.first(),
                optionLabel = { it },
                onSelect = { onChange(draft.copy(model = it.takeIf { model -> model != kind.models.first() })) },
                label = "Model",
                trailing = buttons,
                supporting = words,
            )
            else -> {
                LabeledTextField("Model", draft.model.orEmpty(), { onChange(draft.copy(model = it)) }, placeholder = "The server's model", literal = true)
                buttons?.let {
                    SettingRow("Test listening", Modifier.fillMaxWidth(), subtitle = "What it hears shows here and goes nowhere", leadingIcon = Icons.Outlined.Mic, trailing = it)
                    words()
                }
            }
        }
    }
    live?.let { UseFor(SpeechWay.Listening, voice, it) }
}

/** The recognizer on this phone: the language says which know it, and where several do, one is chosen. */
@Composable
private fun SpeechModel(draft: SpeechProvider, voice: VoiceState, words: @Composable () -> Unit, buttons: RowAction?, onChange: (SpeechProvider) -> Unit) {
    val phone = LocalLocale.current.platformLocale.toLanguageTag()
    val knowing = LocalModelCatalog.knowing(LocalModelCatalog.languageHeard(draft.language, phone))
    val model = knowing.firstOrNull { it.id == draft.model } ?: voice.localModels.hearingModel(null, draft.language, phone)
        ?: return Note("No model on this phone hears this language yet.")
    if (knowing.size > 1) {
        IcodeSelect(
            options = knowing,
            selected = model,
            optionLabel = LocalModelSpec::name,
            optionDescription = { ByteSize.fromMegabytes(it.sizeMb) },
            onSelect = { onChange(draft.copy(model = it.id)) },
            label = "Model",
        )
    }
    val note = when {
        !draft.language.isNullOrBlank() -> "For ${draft.language}"
        SpeechRules.languageCode(phone) in model.languages -> "For this phone's language"
        else -> "For English"
    }
    LocalModelCard("Speech model", model, voice.localModels, note, result = words, action = buttons ?: {})
}

@Composable
internal fun SpeakingTab(draft: SpeechProvider, live: SpeechProvider?, saved: SpeechProvider?, voice: VoiceState, onChange: (SpeechProvider) -> Unit) {
    val speaking = draft.kind.speaking ?: return
    val gateway = LocalICodeGateway.current
    val hear: RowAction? = live?.let { { HearButton(voice, it) } }
    val choices = saved?.let { voice.choices[it.id] }
    if (saved != null && speaking.voices == Voices.Listed) LaunchedEffect(saved) { gateway.dispatch(SpeechIntent.Choices(saved.id)) }
    IcodeSection("Speaking") {
        RouteLine("Text", SpeechRules.where(draft, SpeechWay.Speaking))
        when (val voices = speaking.voices) {
            Voices.Android -> AndroidSettings("Voice and language", "Android's text-to-speech", Icons.Outlined.RecordVoiceOver, TTS_SETTINGS)
            Voices.Listed -> ListedVoice(saved, choices, draft.voice, hear) { onChange(draft.copy(voice = it)) }
            is Voices.Typed -> LabeledTextField("Voice", draft.voice.orEmpty(), { onChange(draft.copy(voice = it)) }, placeholder = "${voices.example}, or the server's own", literal = true)
            is Voices.Fixed -> FixedVoice(draft, hear) { onChange(draft.copy(voice = it)) }
            Voices.OfModel -> VoiceModel(draft, voice, hear, onChange)
        }
        if (live != null && (speaking.voices == Voices.Android || speaking.voices is Voices.Typed)) HearRow(voice, live)
        when {
            speaking.voices == Voices.OfModel -> Unit
            speaking.models.isNotEmpty() -> IcodeSelect(
                options = speaking.models,
                selected = draft.voiceModelUsed ?: speaking.models.first(),
                optionLabel = { it },
                onSelect = { onChange(draft.copy(voiceModel = it.takeIf { model -> model != speaking.models.first() })) },
                label = "Model",
            )
            speaking.listsModels -> choices?.takeIf { it.problem == null }?.let { listed -> ListedSelect("Model", listed.models, draft.voiceModel) { onChange(draft.copy(voiceModel = it)) } }
            draft.kind.asksAddress -> LabeledTextField("Model", draft.voiceModel.orEmpty(), { onChange(draft.copy(voiceModel = it)) }, placeholder = "The server's model", literal = true)
        }
        if (speaking.speeds.isNotEmpty()) {
            IcodeSelect(speaking.speeds, draft.speed ?: 1f, VoiceRules::speedLabel, { onChange(draft.copy(speed = it)) }, label = "Speed")
        }
        speaking.note?.let { Note(it) }
    }
    live?.let { UseFor(SpeechWay.Speaking, voice, it) }
}

/** The voice on this phone: a model, and one of the voices it has. */
@Composable
private fun VoiceModel(draft: SpeechProvider, voice: VoiceState, hear: RowAction?, onChange: (SpeechProvider) -> Unit) {
    val model = voice.localModels.voiceModel(draft.voiceModel)
    val several = model.speakers.size > 1
    IcodeSelect(
        options = LocalModelCatalog.ttsModels(),
        selected = model,
        optionLabel = LocalModelSpec::name,
        optionDescription = { ByteSize.fromMegabytes(it.sizeMb) },
        // Another model has voices of its own.
        onSelect = { if (it != model) onChange(draft.copy(voiceModel = it.id, voice = null)) },
        label = "Model",
    )
    LocalModelCard("Voice model", model, voice.localModels, "Speaks offline", action = hear?.takeIf { !several } ?: {})
    if (several) {
        FixedVoice(draft.copy(voiceModel = model.id), hear?.takeIf { voice.localModels.ready(model) }) { onChange(draft.copy(voiceModel = model.id, voice = it)) }
    }
}
