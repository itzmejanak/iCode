package dev.icode.mobile.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.BottomBarItem
import dev.icode.mobile.designsystem.IcodeBottomBar
import dev.icode.mobile.designsystem.IcodeConfirmSheet
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.SpeechField
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

private enum class ProviderTab { General, Listening, Speaking }

/** A speech provider's page (docs/voice-and-phone-control.md): one draft, edited in a tab for each job it has. */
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
    val start = saved ?: editing
    val kind = start.kind
    val tabs = listOfNotNull(
        ProviderTab.General,
        ProviderTab.Listening.takeIf { kind.hears },
        ProviderTab.Speaking.takeIf { kind.speaking != null },
    )
    var tab by rememberSaveable { mutableStateOf(ProviderTab.General) }
    var draft by rememberSaveable(editing.id, stateSaver = draftSaver(start)) { mutableStateOf(start) }
    // Never saveable: saved state leaves the process in a Bundle, and a key must not.
    var key by remember(editing.id) { mutableStateOf("") }
    var replacingKey by remember(editing.id) { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }

    val typed = key.isNotBlank() || draft.tidy() != start.tidy().copy(hasKey = draft.hasKey)
    val changed = saved == null || typed
    val live = saved?.takeIf { !typed }
    val problem = SpeechRules.problem(draft, voice.providers, keyGiven = key.isNotBlank(), keySaved = saved?.hasKey == true)?.takeIf { changed }
    val problemTab = problem?.let { if (it.field == SpeechField.Speaking) ProviderTab.Speaking else ProviderTab.General }
    fun save() {
        gateway.dispatch(SpeechIntent.Save(draft.tidy(), key.ifBlank { null }))
        // A new one that is refused keeps the key typed; once added it is another page's.
        if (saved != null) key = ""
        replacingKey = false
    }
    BackHandler(enabled = typed) { leaving = true }

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar(
            title = saved?.name ?: "Add ${kind.label}",
            subtitle = when {
                kind == SpeechProviderKind.Android -> "Built in"
                kind.hears && kind.speaking != null -> "Hears · Speaks"
                kind.hears -> "Hears"
                else -> "Speaks"
            },
            onBack = { if (typed) leaving = true else actions.back() },
        )
        IcodePageColumn(Modifier.weight(1f)) {
            when (tab) {
                ProviderTab.General -> GeneralTab(
                    draft = draft,
                    key = KeyField(
                        typed = key,
                        saved = saved?.hasKey == true && !replacingKey,
                        assistants = if (kind == SpeechProviderKind.OpenAI) {
                            snapshot.assistant.settings.providers.filter { it.kind == AssistantProviderKind.OpenAI && it.hasKey }.map { it.id to "The assistant's ${it.name}" }
                        } else {
                            emptyList()
                        },
                        onType = { key = it },
                        onReplace = { replacingKey = true },
                    ),
                    problem = problem,
                    onRemove = { removing = true }.takeIf { saved != null && kind != SpeechProviderKind.Android },
                    onChange = { draft = it },
                )
                ProviderTab.Listening -> ListeningTab(draft, live, voice) { draft = it }
                ProviderTab.Speaking -> SpeakingTab(draft, live, saved, voice) { draft = it }
            }
        }
        IcodeBottomBar(
            items = tabs.map { item ->
                BottomBarItem(
                    label = item.name,
                    onClick = { tab = item },
                    active = tab == item,
                    count = 1.takeIf { problemTab == item },
                    countTone = IcodeTone.Error,
                    alert = problemTab == item,
                )
            },
            trailing = { if (changed) PrimaryButton(if (saved == null) "Add" else "Save", ::save, enabled = problem == null, compact = true) },
        )
    }

    if (leaving) {
        IcodeConfirmSheet(
            title = "Discard changes?",
            message = if (saved == null) "This provider is not added yet." else "Your edits to ${saved.name} are not saved.",
            confirmLabel = "Discard",
            onConfirm = { leaving = false; actions.back() },
            onDismiss = { leaving = false },
        )
    }
    if (removing && saved != null) {
        IcodeConfirmSheet(
            title = "Remove ${saved.name}?",
            message = afterRemoving(saved, voice),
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

/** What removing [provider] does: its key goes, and Android takes over what it did. */
private fun afterRemoving(provider: SpeechProvider, voice: VoiceState): String {
    val given = SpeechWay.entries.filter { voice.chosenId(it) == provider.id }.map { if (it == SpeechWay.Listening) "listen" else "read aloud" }
    return listOfNotNull(
        "Its API key is forgotten on this phone.".takeIf { provider.hasKey },
        "Android will ${given.joinToString(" and ")} again.".takeIf { given.isNotEmpty() },
    ).ifEmpty { listOf("Its settings are forgotten on this phone.") }.joinToString(" ")
}

/** What is typed, kept over a rotation: laid back on [start], which it began as. */
private fun draftSaver(start: SpeechProvider): Saver<SpeechProvider, Any> = listSaver(
    save = { with(it) { listOf(name, address, model, language, keyFrom, voice, voiceModel, speed?.toString(), region) } },
    restore = { saved ->
        start.copy(
            name = saved[0].orEmpty(), address = saved[1], model = saved[2], language = saved[3], keyFrom = saved[4],
            voice = saved[5], voiceModel = saved[6], speed = saved[7]?.toFloat(), region = saved[8],
        )
    },
)
