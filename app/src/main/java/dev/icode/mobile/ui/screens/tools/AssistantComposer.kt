package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSelect
import dev.icode.mobile.designsystem.IcodeSelectVariant
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.ui.AiIcon
import dev.icode.mobile.ui.CONTENT_URI
import dev.icode.mobile.ui.HeardLine
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.MicButton
import dev.icode.mobile.ui.OnHeard

/**
 * The composer, as VS Code's: the files going with the message, the message, and a toolbar — attach,
 * mode, model with its effort where it has one, how full the context is, send or stop. Under it,
 * where the assistant works and what it may do without asking.
 */
@Composable
internal fun AssistantComposer(
    state: AssistantState,
    draft: String,
    onDraft: (String) -> Unit,
    attached: List<DraftFile>,
    onDetach: (DraftFile) -> Unit,
    onAttach: () -> Unit,
    onModels: () -> Unit,
    onSend: () -> Unit,
    /** The workspace's files: where the assistant works, a tap away. */
    onWorkspace: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val voice = LocalICodeSnapshot.current.voice
    val settings = state.settings
    var pendingVoice by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(gateway) {
        gateway.effects.collect { effect ->
            if (effect !is ICodeEffect.SystemPermissionResolved || effect.permission != SystemPermission.Microphone) return@collect
            val next = pendingVoice ?: return@collect
            pendingVoice = null
            if (!effect.granted) return@collect
            when (next) {
                PENDING_LISTEN -> gateway.dispatch(VoiceIntent.Listen(VoiceFrom.Chat))
                PENDING_LIVE -> gateway.dispatch(LiveVoiceIntent.Start(VoiceFrom.Chat))
            }
        }
    }
    OnHeard(voice, VoiceFrom.Chat) { words ->
        if (voice.live.active) return@OnHeard
        onDraft(listOf(draft, words).filter { it.isNotBlank() }.joinToString(" "))
        if (!state.running || state.replying && attached.isEmpty()) onSend()
    }
    val unreadable = AssistantRules.attachmentProblem(attached.map { it.kind }, settings.model)
    val canSend = sendable(state, draft, attached)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Gutter, vertical = IcodeSpacing.Space2),
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
    ) {
        IcodeCard(Modifier.fillMaxWidth(), padding = PaddingValues(IcodeSpacing.Space2)) {
            if (attached.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                    attached.forEach { file -> AttachedFile(file) { onDetach(file) } }
                }
                unreadable?.let { Text(it, style = IcodeType.Caption.copy(color = IcodeColors.Amber), modifier = Modifier.padding(top = IcodeSpacing.Space1)) }
            }
            Box(Modifier.fillMaxWidth().padding(IcodeSpacing.Space1)) {
                if (draft.isEmpty()) {
                    Text(
                        when {
                            // The questions above it wait: what is sent now answers them.
                            state.replying -> "Or answer in your own words"
                            settings.mode == AssistantMode.Ask -> state.workspace?.let { "Ask about ${AssistantPlace.name(it)}" } ?: "Ask anything"
                            settings.mode == AssistantMode.Plan -> "Plan what to build"
                            settings.mode == AssistantMode.Code -> "Describe what to build"
                            else -> "What would you like to build?"
                        },
                        style = IcodeType.Body.copy(color = IcodeColors.TextMuted),
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = onDraft,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = IcodeType.Body,
                    maxLines = MAX_LINES,
                    cursorBrush = SolidColor(IcodeColors.Accent),
                )
            }
            HeardLine(voice, VoiceFrom.Chat, Modifier.padding(horizontal = IcodeSpacing.Space1))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The choices take what the meter and Send leave; a long model ID is cut short, never them.
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onAttach, enabled = attached.size < AssistantRules.MAX_ATTACHMENTS) {
                        Icon(Icons.Outlined.Add, contentDescription = "Attach files", tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                    }
                    IcodeSelect(
                        options = AssistantMode.entries,
                        selected = settings.mode,
                        optionLabel = { it.label },
                        onSelect = { gateway.dispatch(ICodeIntent.ChooseAssistantMode(it)) },
                        label = settings.mode.label,
                        variant = IcodeSelectVariant.Chip,
                        chipRole = "Mode",
                        optionDescription = { it.description },
                    )
                    // Model opens the model sheet (not a DropdownMenu) — chip visuals kept consistent with IcodeSelect.
                    val modelIcon = AiIconResolver.resolveModel(settings.model?.id, settings.provider)
                    Row(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(IcodeShapes.Small)
                            .clickable(onClickLabel = "Choose Model") { onModels() }
                            .padding(horizontal = IcodeSpacing.Space1, vertical = IcodeSpacing.Micro),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
                    ) {
                        if (settings.model != null) AiIcon(modelIcon, size = IcodeSizes.IconSm, tint = IcodeColors.TextSecondary)
                        Text(
                            modelLabel(state).ifEmpty { "Choose model" },
                            style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconSm))
                    }
                }
                IconButton(onClick = {
                    when {
                        voice.live.active -> gateway.dispatch(LiveVoiceIntent.Stop)
                        !voice.microphone -> {
                            pendingVoice = PENDING_LIVE
                            gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone))
                        }
                        else -> gateway.dispatch(LiveVoiceIntent.Start(VoiceFrom.Chat))
                    }
                }) {
                    Icon(Icons.Outlined.GraphicEq, if (voice.live.active) "End live voice" else "Live voice conversation", Modifier.size(IcodeSizes.IconMd), tint = if (voice.live.active) IcodeColors.Accent else IcodeColors.TextSecondary)
                }
                MicButton(voice, VoiceFrom.Chat, gateway::dispatch) {
                    pendingVoice = PENDING_LISTEN
                    gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone))
                }
                when {
                    state.runningHere && !(state.replying && draft.isNotBlank()) -> IconButton(onClick = { gateway.dispatch(ICodeIntent.StopAssistant) }) {
                        Icon(Icons.Outlined.StopCircle, contentDescription = "Stop", tint = IcodeColors.Error)
                    }
                    // An answer read aloud: Stop silences it; typing brings Send back.
                    voice.speaking && draft.isBlank() -> IconButton(onClick = { gateway.dispatch(VoiceIntent.Silence) }) {
                        Icon(Icons.Outlined.StopCircle, contentDescription = "Stop reading aloud", tint = IcodeColors.Accent)
                    }
                    else -> IconButton(onClick = onSend, enabled = canSend) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send", tint = if (canSend) IcodeColors.Accent else IcodeColors.TextMuted)
                    }
                }
            }
        }
        // Under the box, level with its edges: where it works and what it may do unasked at its left, how full
        // the context is at its right. Only the workspace's name gives way, cut short; the rest keep their width.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                Row(
                    Modifier.weight(1f, fill = false).minimumInteractiveComponentSize().clip(IcodeShapes.Small)
                        .clickable(onClickLabel = "Show the workspace's files", onClick = onWorkspace)
                        .padding(horizontal = IcodeSpacing.Space1),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
                ) {
                    val placeIcon = Icons.Outlined.FolderOpen
                    Icon(placeIcon, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconSm))
                    Text(
                        AssistantPlace.name(state.workspace),
                        style = IcodeType.Caption.copy(color = IcodeColors.TextMuted),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IcodeSelect(
                    options = AssistantPermission.entries, selected = state.permission, optionLabel = AssistantPermission::label,
                    onSelect = { gateway.dispatch(ICodeIntent.SetAssistantPermission(it)) }, label = state.permission.label,
                    variant = IcodeSelectVariant.Chip, chipIcon = Icons.Outlined.Shield, chipRole = "Permissions",
                    optionDescription = { permissionLine(it, state.workspace?.let(AssistantPlace::name)) },
                )
            }
            ContextMeter(state)
        }
    }
}

/**
 * Whether [draft] and [attached] can go now: words, files or both — a photo alone is a question too —
 * while no turn runs; while the turn asks its questions, words alone, which reply. A file the chosen
 * model cannot read waits for another model: nothing is sent to fail. The composer's and the floating
 * panel's rule alike.
 */
internal fun sendable(state: AssistantState, draft: String, attached: List<DraftFile>): Boolean =
    if (state.replying) draft.isNotBlank() && attached.isEmpty()
    else (draft.isNotBlank() || attached.isNotEmpty()) && !state.running && AssistantRules.attachmentProblem(attached.map { it.kind }, state.settings.model) == null

/**
 * What [permission] lets run in [workspace], by its name, said where it is chosen. In no workspace
 * (null) there is none to run in without asking: only Full access asks nothing (docs/design-and-navigation.md).
 */
internal fun permissionLine(permission: AssistantPermission, workspace: String?): String = when {
    workspace == null && permission == AssistantPermission.FullAccess -> "Changes and commands run without asking"
    workspace == null -> "Changes and commands wait for Allow: there is no workspace to run in without asking"
    permission == AssistantPermission.AskFirst -> "Changes, commands and anything outside $workspace wait for Allow"
    permission == AssistantPermission.AutoInWorkspace -> "Runs in $workspace without asking; anything outside it waits for Allow"
    else -> "Changes, commands and anything outside $workspace run without asking"
}

/** "o3 · High": the model, and its effort ("Auto" for the provider's own) where it offers one. */
internal fun modelLabel(state: AssistantState): String {
    val settings = state.settings
    val model = settings.model ?: return ""
    if (model.efforts.isEmpty()) return model.id
    return "${model.id} · ${AssistantRules.effortFor(settings.effort, model)?.label ?: AUTO}"
}

/** A file going with the message — a photo as its thumbnail — and × to take it off. */
@Composable
internal fun AttachedFile(file: DraftFile, onRemove: () -> Unit) {
    val open = attachmentOpener(file.name, file.kind, file.location, file.location.takeUnless { it.startsWith(CONTENT_URI) })
    Row(
        Modifier.background(IcodeColors.SurfaceElevated, IcodeShapes.Small).tappable(open),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
    ) {
        AssistantThumbnail(file.location, file.kind, Modifier.size(DRAFT_THUMBNAIL))
        Text(file.name, style = IcodeType.MonoSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = IcodeSizes.MenuWidth))
        IconButton(onClick = onRemove, modifier = Modifier.size(IcodeSizes.BadgeSm)) {
            Icon(Icons.Outlined.Close, contentDescription = "Remove ${file.name}", tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconSm))
        }
    }
}

internal const val AUTO = "Auto"
private const val PENDING_LISTEN = "listen"
private const val PENDING_LIVE = "live"
private const val MAX_LINES = 8
