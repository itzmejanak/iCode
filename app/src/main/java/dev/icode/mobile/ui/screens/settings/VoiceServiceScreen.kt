package dev.icode.mobile.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskOnce
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeFoot
import dev.icode.mobile.designsystem.IcodeRowsBody
import dev.icode.mobile.designsystem.IcodeRowsLabel
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.phoneLanguage
import dev.icode.mobile.domain.voice.Regions
import dev.icode.mobile.domain.voice.ServiceAccount
import dev.icode.mobile.domain.voice.ServiceTyped
import dev.icode.mobile.domain.voice.SpeechField
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceRows
import dev.icode.mobile.domain.voice.VoiceWho
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.setup.Face

private enum class ServiceSheet { Servers, Hears, Speaks, Name, Remove, Leave }

/**
 * A cloud service's account (docs/voice-and-phone-control.md; design/v2/Voice Settings Redesign.html): its key or
 * address, and once it is added, its models, its name and a place to try it. A new one is added and used with one
 * button, for the way the user came from. What the page says is worked out in [ServiceAccount].
 */
@Composable
fun VoiceServiceScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    val voice = snapshot.voice
    val editing = voice.editing
    if (editing == null) {
        LaunchedEffect(Unit) { actions.back() }
        return
    }
    val phone = phoneLanguage()
    val dispatch = gateway::dispatch
    // Once it is added it has an ID, and this page has done its work.
    val adds = rememberSaveable { editing.id.isEmpty() }
    val kept = voice.providers.firstOrNull { it.id == editing.id }
    val way = voice.editingFor ?: if (editing.kind.hears) SpeechWay.Listening else SpeechWay.Speaking
    var typed by rememberSaveable(stateSaver = TYPED) { mutableStateOf(ServiceTyped()) }
    // Never saveable: saved state leaves the process in a Bundle, and a key must not.
    var key by remember { mutableStateOf("") }
    var replacing by remember { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf<ServiceSheet?>(null) }
    val account = ServiceAccount(voice, if (adds) null else kept ?: editing, editing, typed, keyTyped = key.isNotBlank())
    val provider = account.provider
    val close = { sheet = null }
    val leave = { if (account.changed) sheet = ServiceSheet.Leave else actions.back() }

    LaunchedEffect(kept?.id) {
        if (adds && kept != null) VoiceRows(voice, phone, snapshot.setup.wishes.listening).choose(way, VoiceWho.Service(kept)).forEach(dispatch)
        // Added just now, or removed, here or by the assistant.
        if (adds == (kept != null)) actions.back()
    }
    val asks = !adds && kept != null && account.models(SpeechWay.Speaking)?.asked == true
    LaunchedEffect(asks) { if (asks) dispatch(SpeechIntent.Choices(editing.id)) }
    BackHandler(enabled = account.changed) { sheet = ServiceSheet.Leave }

    fun save() {
        dispatch(SpeechIntent.Save(provider.tidy(), key.ifBlank { null }))
        if (!adds) actions.back()
    }

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar(title = provider.name, subtitle = account.words, onBack = leave)
        IcodeRowsBody(Modifier.weight(1f)) {
            IcodeRowsLabel("Account")
            if (provider.kind.asksAddress) {
                IcodeField("Server address", provider.address.orEmpty(), { typed = typed.copy(address = it) }, placeholder = "https://…", wrong = account.wrong(SpeechField.Address), literal = true)
            }
            ServiceKey(account, saved = kept?.hasKey == true && !replacing, linked = !replacing, key, onType = { key = it }, onReplace = { replacing = true }) { from ->
                typed = typed.copy(keyFrom = from)
                key = ""
                replacing = false
            }
            when (val regions = provider.kind.speaking?.regions) {
                is Regions.Typed -> IcodeField("Region", provider.region.orEmpty(), { typed = typed.copy(region = it) }, placeholder = regions.example, wrong = account.wrong(SpeechField.Region), literal = true)
                is Regions.Fixed -> ServersRow(provider, regions) { sheet = ServiceSheet.Servers }
                null -> Unit
            }
            if (provider.kind.asksAddress) ServerModels(provider, typed, if (adds) way else null) { typed = it }
            if (!adds) {
                val hears = account.models(SpeechWay.Listening)
                val speaks = account.models(SpeechWay.Speaking)
                if (hears != null || speaks != null) IcodeRowsLabel("Model")
                if (hears != null) IcodeChoice(Icons.Outlined.Mic, hears.chosen.label, "Listens", onClick = { sheet = ServiceSheet.Hears }) { Chevron() }
                if (speaks != null) IcodeChoice(Icons.AutoMirrored.Outlined.VolumeUp, speaks.chosen.label, provider.kind.speaking?.note ?: "Speaks", onClick = { sheet = ServiceSheet.Speaks }) { Chevron() }
                IcodeRowsLabel("More")
                IcodeChoice(Icons.Outlined.Shield, "Name", provider.name, onClick = { sheet = ServiceSheet.Name }) { Chevron() }
                if (provider.kind.hears) VoiceTryRow(voice, provider, typing = account.changed, dispatch)
                IcodeButton("Remove", { sheet = ServiceSheet.Remove }, tone = ButtonTone.Remove, mini = true)
            }
        }
        when {
            adds -> IcodeFoot(account.goes(way)) { IcodeButton("Add and Use", ::save, enabled = account.savable) }
            account.changed || account.keyless -> IcodeFoot("") { IcodeButton("Save", ::save, enabled = account.savable) }
        }
    }

    when (val open = sheet) {
        ServiceSheet.Servers -> ServersSheet(provider, close) { region ->
            if (adds) typed = typed.copy(region = region.orEmpty()) else kept?.let { dispatch(SpeechIntent.Save(it.copy(region = region), key = null)) }
            close()
        }
        ServiceSheet.Hears, ServiceSheet.Speaks -> {
            val of = if (open == ServiceSheet.Hears) SpeechWay.Listening else SpeechWay.Speaking
            account.models(of)?.let { models ->
                ModelSheet(provider.name, of, models, onRetry = { dispatch(SpeechIntent.Choices(provider.id)) }, close) { model ->
                    dispatch(account.use(of, model))
                    close()
                }
            }
        }
        ServiceSheet.Name -> NameSheet(kept ?: editing, voice.providers, close) { name ->
            kept?.let { dispatch(SpeechIntent.Save(it.copy(name = name), key = null)) }
            close()
        }
        ServiceSheet.Remove -> IcodeAskOnce("Remove ${provider.name}?", account.removed(phone), "Remove", "Keep", { close(); dispatch(SpeechIntent.Remove(provider.id)) }, close) { Face(PearState.Asking) }
        ServiceSheet.Leave -> IcodeAskOnce(if (adds) "Leave without adding it?" else "Leave without saving?", "What you typed is lost.", "Leave", "Stay", { close(); actions.back() }, close) { Face(PearState.Asking) }
        null -> Unit
    }
}

/** What is typed, kept over a rotation. */
private val TYPED = listSaver<ServiceTyped, String?>(
    save = { with(it) { listOf(address, region, model, voice, voiceModel, keyFrom) } },
    restore = { ServiceTyped(it[0], it[1], it[2], it[3], it[4], it[5]) },
)
