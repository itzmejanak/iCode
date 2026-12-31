package dev.icode.mobile.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeSkeletonRows
import dev.icode.mobile.designsystem.IcodeTextField
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.SpeakerVoices
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.VoiceName

/**
 * The voices of who speaks, each to be heard before it is chosen. The one in use stands first while the others are
 * asked for, or did not come. [broken]: its account is why, in a few words, and [onFix] opens that.
 */
@Composable
internal fun VoicesSheet(speaker: SpeakerVoices, on: String, playing: Boolean, broken: String?, dispatch: (ICodeIntent) -> Unit, onFix: (SpeechProvider) -> Unit, onClose: () -> Unit) {
    val provider = speaker.provider
    // Which one plays is known here alone: voice says only that something sounds.
    var heard by rememberSaveable { mutableStateOf<String?>(null) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val face = if (speaker.missing) PearState.Sad else if (speaker.asked) PearState.Connecting else PearState.Speaking
    IcodeAskSheet(if (naming) "A voice of your own" else "Voice", if (speaker.asked) "$on · asking for its voices" else on, onClose, face = { Face(face) }, tall = true) {
        if (naming) {
            OwnVoice(speaker) { dispatch(speaker.use(it)); onClose() }
            return@IcodeAskSheet
        }
        val waits = speaker.asked || speaker.missing
        if (speaker.voices.size > MANY && !waits) {
            IcodeTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = "Search voices", leadingIcon = Icons.Outlined.Search, textStyle = IcodeType.Body)
        }
        val shown = remember(speaker, query) { if (waits) listOf(speaker.chosen) else speaker.voices.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) } }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeKit.RowGap)) {
            items(shown, key = { it.id }) { voice ->
                val words = if (waits) "In use" else voice.words
                IcodeOption(voice.name, words, voice.id == speaker.chosen.id, { dispatch(speaker.use(voice.id)); onClose() }) {
                    PlayKey(playing && heard == voice.id, voice.name, { heard = voice.id; dispatch(it) }, SpeechIntent.Hear(provider.id, voice.id.ifEmpty { null }))
                }
            }
            if (speaker.asked) item { IcodeSkeletonRows(COMING, description = "Asking for its voices", answers = true) }
            if (speaker.missing) item {
                IcodeJob(Icons.Outlined.GraphicEq, if (broken == null) "${provider.name} did not answer" else provider.name, broken ?: "Its other voices are missing", 1f, tone = IcodeTone.Error) {
                    if (broken != null) IcodeButton("Fix", { onFix(provider) }, mini = true) else IcodeButton("Retry", { dispatch(SpeechIntent.Choices(provider.id)) }, mini = true)
                }
            }
            if (speaker.own && query.isBlank()) item { IcodeOption("A voice of your own", "By its name", speaker.chosen !in speaker.voices, { naming = true }) { Chevron() } }
        }
    }
}

/** An account's own voice, by the name its maker's page shows. */
@Composable
private fun ColumnScope.OwnVoice(speaker: SpeakerVoices, onUse: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(speaker.chosen.takeIf { it !in speaker.voices }?.id.orEmpty()) }
    IcodeField("Its name", name, { name = it }, placeholder = "As its dashboard shows it", literal = true)
    IcodeButton("Use This", { onUse(name.trim()) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
}

/** Whose voices they are: "Kokoro · on this phone", or the service's name. */
internal fun SpeakerVoices.of(model: String?): String = if (provider.kind == SpeechProviderKind.Local && model != null) "$model · on this phone" else provider.name

/** From here on, a list is searched. */
private const val MANY = 12

/** The rows that stand for the voices still to come. */
private const val COMING = 5
