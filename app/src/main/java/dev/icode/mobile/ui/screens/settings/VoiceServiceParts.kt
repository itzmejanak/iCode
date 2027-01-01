package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeRowsLabel
import dev.icode.mobile.designsystem.IcodeSkeletonRows
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.OptionEnd
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.voice.Regions
import dev.icode.mobile.domain.voice.ServiceAccount
import dev.icode.mobile.domain.voice.ServiceModels
import dev.icode.mobile.domain.voice.ServiceTyped
import dev.icode.mobile.domain.voice.SpeechField
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.setup.Face

// The rows and sheets of a cloud service's page (design/v2/settings/Voice Settings Redesign.html).

/** Its key: [saved] and never shown again, or [linked] to one of the assistant's, or a field for it. OpenAI can take the assistant's ([onLink]). */
@Composable
internal fun ServiceKey(account: ServiceAccount, saved: Boolean, linked: Boolean, key: String, onType: (String) -> Unit, onReplace: () -> Unit, onLink: (String) -> Unit) {
    val provider = account.provider
    val assistants = if (provider.kind != SpeechProviderKind.OpenAI) emptyList() else {
        LocalICodeSnapshot.current.assistant.settings.providers.filter { it.kind == AssistantProviderKind.OpenAI && it.hasKey }
    }
    val wrong = account.wrong(SpeechField.Key)
    val from = provider.keyFrom.takeIf { linked && key.isBlank() }
    if (from != null || (saved && wrong == null && key.isBlank())) {
        val name = if (from == null) "••••••••" else "The assistant's key"
        val kept = if (from == null) "Saved, never shown again" else "${assistants.firstOrNull { it.id == from }?.name ?: provider.kind.label} · linked, never copied"
        val bad = wrong ?: account.owes
        IcodeChoice(Icons.Outlined.Key, name, bad ?: kept, tone = if (bad == null) IcodeTone.Neutral else IcodeTone.Error) {
            IcodeButton("Replace", onReplace, tone = ButtonTone.Quiet, mini = true)
        }
        return
    }
    val needs = provider.kind.needsKey
    IcodeField(if (needs) "API key" else "API key, if it needs one", key, onType, placeholder = if (needs) "Paste the key" else "Optional", wrong = wrong, secret = true)
    assistants.forEach { assistant -> IcodeButton("Use the assistant's ${assistant.name} key", { onLink(assistant.id) }, tone = ButtonTone.Quiet, mini = true) }
}

/** Where its servers are. AssemblyAI has a choice of them only for its voices. */
@Composable
internal fun ServersRow(provider: SpeechProvider, regions: Regions.Fixed, onOpen: () -> Unit) {
    val chosen = regions.hosts.firstOrNull { it.second == provider.region } ?: regions.hosts.first()
    IcodeChoice(Icons.Outlined.Language, chosen.first, if (provider.kind.hears) "Its servers for speaking" else "Its servers", onClick = onOpen) { Chevron() }
}

/** The models and the voice of the user's own server, which cannot list them: typed. [only]: for that way alone, while it is added. */
@Composable
internal fun ColumnScope.ServerModels(provider: SpeechProvider, typed: ServiceTyped, only: SpeechWay?, onType: (ServiceTyped) -> Unit) {
    if (only != SpeechWay.Speaking) {
        IcodeRowsLabel("Listens")
        IcodeField("Model", provider.model.orEmpty(), { onType(typed.copy(model = it)) }, placeholder = ITS_OWN, literal = true)
    }
    if (only != SpeechWay.Listening) {
        IcodeRowsLabel("Speaks")
        IcodeField("Voice", provider.voice.orEmpty(), { onType(typed.copy(voice = it)) }, placeholder = ITS_OWN, literal = true)
        IcodeField("Model", provider.voiceModel.orEmpty(), { onType(typed.copy(voiceModel = it)) }, placeholder = ITS_OWN, literal = true)
    }
}

/** Where its servers are; the first is its own choice, said as none. */
@Composable
internal fun ServersSheet(provider: SpeechProvider, onClose: () -> Unit, onChoose: (String?) -> Unit) {
    val hosts = (provider.kind.speaking?.regions as? Regions.Fixed)?.hosts ?: return
    val chosen = provider.region ?: hosts.first().second
    IcodeAskSheet("Servers", provider.name, onClose, face = { Face(PearState.Asking) }) {
        IcodeAskList {
            hosts.forEach { (name, host) -> IcodeOption(name, host, host == chosen, { onChoose(host.takeIf { it != hosts.first().second }) }) }
        }
    }
}

/** The models it can use for [way]; those its API lists are asked for, or did not come. */
@Composable
internal fun ModelSheet(name: String, way: SpeechWay, models: ServiceModels, onRetry: () -> Unit, onClose: () -> Unit, onChoose: (String) -> Unit) {
    val listens = way == SpeechWay.Listening
    val face = if (models.missing) PearState.Sad else if (models.asked) PearState.Connecting else if (listens) PearState.Listening else PearState.Speaking
    IcodeAskSheet("Model", if (models.asked) "$name · asking for its models" else "$name · ${if (listens) "listens" else "speaks"}", onClose, face = { Face(face) }) {
        IcodeAskList {
            models.options.forEachIndexed { at, model ->
                IcodeOption(model.label, "", model.id == models.chosen.id, { onChoose(model.id) }) { if (at == 0 && model.id.isNotEmpty()) OptionEnd("Usual") }
            }
            if (models.asked) IcodeSkeletonRows(COMING, description = "Asking for its models", answers = true)
            if (models.missing) IcodeJob(Icons.Outlined.GraphicEq, "$name did not answer", "Its other models are missing", 1f, tone = IcodeTone.Error) { IcodeButton("Retry", onRetry, mini = true) }
        }
    }
}

/** What the user calls it: two accounts of one service are told apart by it. */
@Composable
internal fun NameSheet(provider: SpeechProvider, others: List<SpeechProvider>, onClose: () -> Unit, onUse: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(provider.name) }
    val wrong = SpeechRules.problem(provider.copy(name = name), others, keyGiven = true, keySaved = true)?.takeIf { it.field == SpeechField.Name }?.words
    IcodeAskSheet("Name", provider.kind.label, onClose, face = { Face(PearState.Asking) }) {
        IcodeField("What you call it", name, { name = it }, wrong = wrong.takeIf { name.isNotBlank() })
        IcodeButton("Use This", { onUse(name.trim()) }, Modifier.fillMaxWidth(), enabled = wrong == null)
    }
}

/** What stands in an empty field that may stay empty. */
private const val ITS_OWN = "The server's own"

/** The rows that stand for the models still to come. */
private const val COMING = 3
