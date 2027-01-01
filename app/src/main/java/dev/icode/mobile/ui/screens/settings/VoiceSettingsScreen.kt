package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeRowsBody
import dev.icode.mobile.designsystem.IcodeRowsLabel
import dev.icode.mobile.designsystem.IcodeSegments
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.SpeakerVoices
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceRows
import dev.icode.mobile.domain.voice.VoiceRules
import dev.icode.mobile.domain.voice.VoiceStanding
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.VoiceWho
import dev.icode.mobile.domain.voice.phoneLanguage
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.setup.AddServiceSheet
import dev.icode.mobile.ui.setup.LanguageRow
import dev.icode.mobile.ui.setup.LanguageSheet
import dev.icode.mobile.ui.setup.PlayKey
import dev.icode.mobile.ui.setup.ReadAloudRow
import dev.icode.mobile.ui.setup.RemoveModelSheet
import dev.icode.mobile.ui.setup.VoiceWays
import dev.icode.mobile.ui.setup.VoicesSheet
import dev.icode.mobile.ui.setup.WhoRow
import dev.icode.mobile.ui.setup.WhoSheet
import dev.icode.mobile.ui.setup.of

private enum class VoiceSheet { Language, Listener, Speaker, Voices, AddListener, AddSpeaker }

/**
 * Settings › Assistant › Voice (docs/voice-and-phone-control.md; design/v2/settings/Voice Settings Redesign.html): the one
 * language, who listens and who speaks, each a row that says how it stands, and at the foot a place to try it.
 */
@Composable
fun VoiceSettingsScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    val voice = snapshot.voice
    val phone = phoneLanguage()
    val rows = VoiceRows(voice, phone, snapshot.setup.wishes.listening)
    val speaker = SpeakerVoices.of(voice, phone)
    var sheet by rememberSaveable { mutableStateOf<VoiceSheet?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val close = { sheet = null }
    val dispatch = gateway::dispatch
    RefreshOnResume { dispatch(VoiceIntent.Refresh) }
    // A service that lists its voices itself says how the one in use is called.
    if (speaker?.asked == true) LaunchedEffect(speaker.provider.id, voice.language) { dispatch(SpeechIntent.Choices(speaker.provider.id)) }

    fun account(provider: SpeechProvider, use: SpeechWay? = null) {
        sheet = null
        dispatch(SpeechIntent.Edit(provider, use))
        actions.navigate(Route.SpeechProvider)
    }

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar(title = "Voice", subtitle = "How you talk with iCode", onBack = actions.back)
        IcodeRowsBody(Modifier.weight(1f)) {
            IcodeRowsLabel("Listening", first = true)
            LanguageRow(voice, phone) { sheet = VoiceSheet.Language }
            WhoRow(SpeechWay.Listening, rows, dispatch, { sheet = VoiceSheet.Listener }, { account(it) })
            IcodeRowsLabel("Speaking")
            SpeakingRows(voice, phone, rows, speaker, dispatch, { account(it) }) { sheet = it }
            ReadAloudRow(voice, dispatch)
        }
        VoiceTryDock(voice, phone, rows, dispatch)
    }

    when (val open = sheet) {
        VoiceSheet.Language -> LanguageSheet(voice.languageUsed(phone), phone, rows, close) { tag ->
            rows.speak(tag).forEach(dispatch)
            close()
        }
        VoiceSheet.Listener, VoiceSheet.Speaker -> {
            val way = if (open == VoiceSheet.Listener) SpeechWay.Listening else SpeechWay.Speaking
            val ways = VoiceWays({ account(it) }, onAdd = { sheet = if (way == SpeechWay.Listening) VoiceSheet.AddListener else VoiceSheet.AddSpeaker }, onRemove = { removing = it.id })
            WhoSheet(way, voice, phone, rows, dispatch, ways, close) { who ->
                rows.choose(way, who).forEach(dispatch)
                close()
            }
        }
        VoiceSheet.AddListener, VoiceSheet.AddSpeaker -> {
            val way = if (open == VoiceSheet.AddListener) SpeechWay.Listening else SpeechWay.Speaking
            AddServiceSheet(way, voice, close) { kind -> account(SpeechProvider("", kind, kind.label), way) }
        }
        VoiceSheet.Voices -> if (speaker != null) VoicesSheet(
            speaker, speaker.of((rows.who(SpeechWay.Speaking) as? VoiceWho.Here)?.model?.label), voice.speaking,
            broken = rows.row(SpeechWay.Speaking).takeIf { it.standing == VoiceStanding.Broken }?.words, dispatch, { account(it) }, close,
        )
        null -> Unit
    }
    removing?.let(LocalModelCatalog::byId)?.let { model ->
        RemoveModelSheet(model, { removing = null }) {
            dispatch(LocalModelIntent.Remove(model.id))
            removing = null
        }
    }
}

/** Who speaks; and where there is something to choose, the voice and how fast it reads. The ▶ stands with the voice it plays. */
@Composable
private fun SpeakingRows(
    voice: VoiceState,
    phone: String,
    rows: VoiceRows,
    speaker: SpeakerVoices?,
    dispatch: (ICodeIntent) -> Unit,
    onFix: (SpeechProvider) -> Unit,
    onOpen: (VoiceSheet) -> Unit,
) {
    val playing = "Playing a sample…".takeIf { voice.speaking }
    WhoRow(SpeechWay.Speaking, rows, dispatch, { onOpen(VoiceSheet.Speaker) }, onFix, playing.takeIf { speaker == null }) {
        if (speaker == null) PlayKey(voice.speaking, "a sample", dispatch, VoiceIntent.Sample)
    }
    if (speaker != null) {
        IcodeChoice(Icons.Outlined.GraphicEq, speaker.chosen.name, playing ?: speaker.words, onClick = { onOpen(VoiceSheet.Voices) }) {
            PlayKey(voice.speaking, speaker.chosen.name, dispatch, VoiceIntent.Sample)
            Chevron()
        }
    }
    val speeds = SpeakerVoices.speeds(voice, phone)
    if (speeds.isNotEmpty()) {
        IcodeSegments(speeds, voice.chosen(SpeechWay.Speaking).speed ?: 1f, VoiceRules::speedLabel) { speed -> SpeakerVoices.pace(voice, phone, speed)?.let(dispatch) }
    }
}
