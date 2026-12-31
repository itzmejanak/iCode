package dev.icode.mobile.ui.setup

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskOnce
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeIconKey
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeRowsLabel
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceAnswer
import dev.icode.mobile.domain.voice.VoiceRows
import dev.icode.mobile.domain.voice.VoiceStanding
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.VoiceWho
import dev.icode.mobile.domain.voice.known
import dev.icode.mobile.domain.voice.languageName
import dev.icode.mobile.ui.AiIconBadge
import dev.icode.mobile.ui.screens.settings.openFirst

/** What the sheets of who listens and who speaks lead to beyond a choice; Settings has them, the first start does not. */
internal class VoiceWays(
    /** The page of a cloud service's account. */
    val onAccount: (SpeechProvider) -> Unit,
    val onAdd: () -> Unit,
    /** Asks first whether a downloaded model is to go. */
    val onRemove: (LocalModelSpec) -> Unit,
)

/** Everyone who can listen, or speak: this phone's models by size, Android, and the user's cloud services. Choosing brings nothing. */
@Composable
internal fun WhoSheet(way: SpeechWay, voice: VoiceState, phone: String, rows: VoiceRows, dispatch: (ICodeIntent) -> Unit, ways: VoiceWays?, onClose: () -> Unit, onChoose: (VoiceWho) -> Unit) {
    val listens = way == SpeechWay.Listening
    IcodeAskSheet(
        if (listens) "Who listens" else "Who speaks", languageName(voice.languageUsed(phone)), onClose,
        face = { Face(if (listens) PearState.Listening else PearState.Speaking) }, tall = ways != null,
    ) {
        IcodeAskList(if (ways != null) Modifier.weight(1f) else Modifier.weight(1f, fill = false)) {
            if (ways != null) IcodeRowsLabel("On this phone")
            rows.here(way).forEach { answer ->
                WhoOption(answer, onChoose) {
                    when (val who = answer.row.who) {
                        is VoiceWho.Here -> if (answer.spare && ways != null) Bin(who.model, ways.onRemove)
                        is VoiceWho.Service -> AndroidKeys(way, voice, dispatch)
                    }
                }
            }
            val services = rows.services(way)
            if (ways != null || services.isNotEmpty()) IcodeRowsLabel("Cloud")
            services.forEach { answer ->
                WhoOption(answer, onChoose) {
                    if (ways != null) IcodeIconKey(Icons.Outlined.Settings, "${answer.row.title}'s account", { ways.onAccount((answer.row.who as VoiceWho.Service).provider) }, tint = IcodeColors.TextSecondary)
                }
            }
            if (ways != null) {
                IcodeChoice(Icons.Outlined.Add, "Add a cloud service", if (listens) "Deepgram, OpenAI, Google Cloud…" else "ElevenLabs, OpenAI, Azure…", onClick = ways.onAdd) { Chevron() }
                if (listens) Others(rows, phone, ways.onRemove)
            }
        }
    }
}

@Composable
private fun WhoOption(answer: VoiceAnswer, onChoose: (VoiceWho) -> Unit, end: @Composable () -> Unit) {
    val row = answer.row
    val bad = row.standing == VoiceStanding.Broken || row.standing is VoiceStanding.Failed
    IcodeOption(row.title, row.words, answer.chosen, { onChoose(row.who) }, tone = if (bad) IcodeTone.Error else if (row.standing == VoiceStanding.Unfit) IcodeTone.Warning else IcodeTone.Neutral) { end() }
}

/** Android's own settings for it, and for its voice, how that sounds. */
@Composable
private fun AndroidKeys(way: SpeechWay, voice: VoiceState, dispatch: (ICodeIntent) -> Unit) {
    val context = LocalContext.current
    val listens = way == SpeechWay.Listening
    IcodeIconKey(
        Icons.Outlined.Settings, if (listens) "Android's voice input settings" else "Android's voice settings",
        { context.openFirst(Intent(if (listens) Settings.ACTION_VOICE_INPUT_SETTINGS else TTS_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }, tint = IcodeColors.TextSecondary,
    )
    if (!listens) PlayKey(voice.speaking, "the phone's voice", dispatch, SpeechIntent.Hear(SpeechProvider.ANDROID))
}

/** Recognizers left from another language: nobody listens with them now, and their room can be freed. */
@Composable
private fun ColumnScope.Others(rows: VoiceRows, phone: String, onRemove: (LocalModelSpec) -> Unit) {
    val others = rows.others().ifEmpty { return }
    IcodeRowsLabel("For other languages")
    others.forEach { model ->
        IcodeChoice(Icons.Outlined.Memory, model.label, "${ByteSize.fromMegabytes(model.sizeMb)} · ${model.known(phone)}") { Bin(model, onRemove) }
    }
}

@Composable
private fun Bin(model: LocalModelSpec, onRemove: (LocalModelSpec) -> Unit) =
    IcodeIconKey(Icons.Outlined.DeleteOutline, "Remove ${model.label}", { onRemove(model) }, tint = IcodeColors.TextSecondary)

/** Asked once, with the room it frees. */
@Composable
internal fun RemoveModelSheet(model: LocalModelSpec, onClose: () -> Unit, onRemove: () -> Unit) =
    IcodeAskOnce("Remove ${model.label}?", "It frees ${ByteSize.fromMegabytes(model.sizeMb)}. You can get it again.", "Remove", "Keep", onRemove, onClose) { Face(PearState.Asking) }

/** The cloud services that can serve [way]; one that is there already can be added again, with another account. */
@Composable
internal fun AddServiceSheet(way: SpeechWay, voice: VoiceState, onClose: () -> Unit, onPick: (SpeechProviderKind) -> Unit) =
    IcodeAskSheet("Add a cloud service", if (way == SpeechWay.Listening) "To listen" else "To speak", onClose, face = { Face(PearState.Hello) }) {
        IcodeAskList {
            CLOUD.filter { it.serves(way) }.forEach { kind ->
                val another = voice.providers.any { it.kind == kind }
                val needs = when {
                    kind.asksAddress -> if (another) "Another server" else "OpenAI-compatible, by its address"
                    another -> "Another account"
                    kind == SpeechProviderKind.Azure -> "Needs a key and region"
                    else -> "Needs an API key"
                }
                IcodeOption(kind.label, needs, false, { onPick(kind) }, lead = { AiIconBadge(AiIconResolver.resolveSpeechKind(kind)) }) { Chevron() }
            }
        }
    }

/** Settings' text-to-speech page: its action, which Android names nowhere public. */
private const val TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"

private val CLOUD = listOf(
    SpeechProviderKind.OpenAI,
    SpeechProviderKind.Deepgram,
    SpeechProviderKind.Google,
    SpeechProviderKind.AssemblyAI,
    SpeechProviderKind.ElevenLabs,
    SpeechProviderKind.Azure,
    SpeechProviderKind.OpenAICompatible,
)
