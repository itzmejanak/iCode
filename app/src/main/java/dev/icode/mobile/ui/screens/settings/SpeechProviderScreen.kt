package dev.icode.mobile.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.BottomBarItem
import dev.icode.mobile.designsystem.IcodeBottomBar
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeConfirmSheet
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceRules
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

private enum class ProviderTab(val label: String) { General("General"), Listening("Listening"), Speaking("Speaking") }

/** A provider editor divided by responsibility: account, listening, and speaking. */
@Composable
fun SpeechProviderScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    val voice = snapshot.voice
    val editing = voice.editing
    if (editing == null) {
        LaunchedEffect(Unit) { actions.back() }
        return
    }
    val saved = voice.providers.firstOrNull { it.id == editing.id }
    val kind = editing.kind
    val speaking = kind.speaking
    val availableTabs = buildList {
        add(ProviderTab.General)
        if (kind.hears) add(ProviderTab.Listening)
        if (speaking != null) add(ProviderTab.Speaking)
    }
    var tabName by rememberSaveable(editing.id) { mutableStateOf(ProviderTab.General.name) }
    val tab = availableTabs.firstOrNull { it.name == tabName } ?: ProviderTab.General
    var name by rememberSaveable(editing.id) { mutableStateOf(saved?.uiName ?: kind.uiLabel) }
    var address by rememberSaveable(editing.id) { mutableStateOf(saved?.address.orEmpty()) }
    var model by rememberSaveable(editing.id) { mutableStateOf(saved?.modelUsed ?: kind.models.firstOrNull().orEmpty()) }
    var language by rememberSaveable(editing.id) { mutableStateOf(saved?.language.orEmpty()) }
    var voiceName by rememberSaveable(editing.id) { mutableStateOf(saved?.voice.orEmpty()) }
    val localTtsDefault = voice.localModels.activeTtsId
    var voiceModel by rememberSaveable(editing.id) {
        mutableStateOf(saved?.voiceModel ?: if (kind == SpeechProviderKind.Local) localTtsDefault else saved?.voiceModelUsed ?: speaking?.models?.firstOrNull().orEmpty())
    }
    var speed by rememberSaveable(editing.id) { mutableStateOf(saved?.speed) }
    var region by rememberSaveable(editing.id) { mutableStateOf(saved?.region.orEmpty()) }
    var keyFrom by rememberSaveable(editing.id) { mutableStateOf(saved?.keyFrom) }
    var key by remember(editing.id) { mutableStateOf("") }
    var replacingKey by remember(editing.id) { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val assistantKeys = snapshot.assistant.settings.providers
        .filter { kind == SpeechProviderKind.OpenAI && it.kind == AssistantProviderKind.OpenAI && it.hasKey }
        .map { it.id to "The assistant's ${it.name}" }
    val savedSpeed = speed?.takeIf { it != 1f }
    val persistedSpeed = saved?.speed?.takeIf { it != 1f }
    val expectedVoiceModel = saved?.voiceModel ?: if (kind == SpeechProviderKind.Local) localTtsDefault else saved?.voiceModelUsed ?: speaking?.models?.firstOrNull().orEmpty()
    val effectiveVoiceModel = voiceModel.ifBlank { expectedVoiceModel }
    val draft = SpeechProvider(
        id = editing.id,
        kind = kind,
        name = name,
        address = address,
        model = model.takeIf { kind != SpeechProviderKind.Local && it != kind.models.firstOrNull() },
        language = language,
        keyFrom = keyFrom,
        voice = voiceName.ifBlank { null },
        voiceModel = if (kind == SpeechProviderKind.Local) voiceModel.ifBlank { null } else voiceModel.takeIf { it != speaking?.models?.firstOrNull() }?.ifBlank { null },
        speed = savedSpeed,
        region = region.ifBlank { null },
    )
    val keyChanged = key.isNotBlank() && (saved?.hasKey != true || replacingKey)
    val typed = keyChanged || name != (saved?.uiName ?: kind.uiLabel) || address != saved?.address.orEmpty() ||
        model != (saved?.modelUsed ?: kind.models.firstOrNull().orEmpty()) || language != saved?.language.orEmpty() || keyFrom != saved?.keyFrom ||
        voiceName != saved?.voice.orEmpty() || effectiveVoiceModel != expectedVoiceModel ||
        region != saved?.region.orEmpty() || savedSpeed != persistedSpeed
    val changed = saved == null || typed
    val problem = SpeechRules.problem(draft, voice.providers, keyGiven = key.isNotBlank(), keySaved = saved?.hasKey == true)
    val voiceProblem = VoiceRules.problem(draft, name)
    val problemTab = when {
        problem == null -> null
        voiceProblem != null && problem == voiceProblem -> ProviderTab.Speaking
        else -> ProviderTab.General
    }
    fun saveDraft() {
        val submittedKey = key.takeIf { it.isNotBlank() }
        gateway.dispatch(SpeechIntent.Save(draft, submittedKey))
        draft.voiceModel?.takeIf { kind == SpeechProviderKind.Local && it in voice.localModels.installedIds }?.let { gateway.dispatch(LocalModelIntent.SelectTts(it)) }
        if (saved != null) key = ""
        replacingKey = false
    }
    BackHandler(enabled = typed) { leaving = true }
    LaunchedEffect(saved?.id, saved?.hasKey) {
        if (saved?.hasKey == true && !replacingKey) key = ""
    }

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar(
            title = saved?.uiName ?: "Add ${kind.uiLabel}",
            subtitle = tab.label,
            onBack = { if (typed) leaving = true else actions.back() },
            actions = {
                if (changed) {
                    IconButton(enabled = problem == null, onClick = ::saveDraft) {
                        Icon(Icons.Outlined.Check, contentDescription = if (saved == null) "Add provider" else "Save provider", tint = if (problem == null) IcodeColors.Accent else IcodeColors.TextMuted)
                    }
                }
            },
        )
        IcodePageColumn(Modifier.weight(1f)) {
            when (tab) {
                ProviderTab.General -> ProviderGeneralTab(
                    kind, saved, name, { name = it }, address, { address = it }, language, { language = it },
                    keyFrom, { keyFrom = it }, assistantKeys, key, { key = it }, replacingKey, { replacingKey = it },
                    onRemove = saved?.takeIf { it.kind != SpeechProviderKind.Android }?.let { { removing = true } },
                )
                ProviderTab.Listening -> ProviderListeningTab(
                    kind, draft, saved, voice, model, { model = it }, language, changed,
                    onDownload = { gateway.dispatch(LocalModelIntent.Download(it)) },
                    onCancelDownload = { gateway.dispatch(LocalModelIntent.CancelDownload) },
                )
                ProviderTab.Speaking -> ProviderSpeakingTab(
                    kind, draft, saved, voice, region, { region = it }, voiceName, { voiceName = it }, voiceModel,
                    { picked -> voiceModel = picked },
                    speed, { speed = it }, !changed,
                    onDownload = { gateway.dispatch(LocalModelIntent.Download(it)) },
                    onCancelDownload = { gateway.dispatch(LocalModelIntent.CancelDownload) },
                )
            }
            problem?.takeIf { changed && problemTab == tab }?.let { Text(it, style = IcodeType.Caption.copy(color = IcodeColors.Error)) }
        }
        IcodeBottomBar(
            items = availableTabs.map { item ->
                BottomBarItem(
                    label = item.label,
                    onClick = { tabName = item.name },
                    active = tab == item,
                    count = 1.takeIf { problemTab == item },
                    countTone = IcodeTone.Error,
                    alert = problemTab == item,
                )
            },
        )
    }

    if (leaving) {
        IcodeConfirmSheet(
            title = "Leave without saving?",
            message = if (saved == null) "This provider is not added yet." else "The changes to ${saved.uiName} are not saved.",
            confirmLabel = "Discard",
            onConfirm = { leaving = false; actions.back() },
            onDismiss = { leaving = false },
        )
    }
    if (removing && saved != null) {
        val givenBack = listOfNotNull(
            "Android's recognizer hears".takeIf { voice.inUse == saved.id },
            "Android's voice reads aloud".takeIf { voice.speaker == saved.id },
        )
        IcodeConfirmSheet(
            title = "Remove ${saved.uiName}?",
            message = "Its API key is forgotten on this phone." + if (givenBack.isEmpty()) "" else " ${givenBack.joinToString(" and ")} from now on.",
            confirmLabel = "Remove",
            onConfirm = {
                gateway.dispatch(SpeechIntent.Remove(saved.id))
                removing = false
                actions.back()
            },
            onDismiss = { removing = false },
        )
    }
}
