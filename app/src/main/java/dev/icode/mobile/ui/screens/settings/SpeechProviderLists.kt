package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeListRow
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTag
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.ui.AiIconBadge
import dev.icode.mobile.ui.LocalICodeGateway

// The lists of speech providers on Settings › Assistant › Voice (docs/voice-and-phone-control.md): the
// Providers tab, the sheet that chooses who listens or speaks, and the sheet a new provider starts from.

/** The Providers tab: each with where it sends things, or why it failed, and the ways it serves; green, the ways in use. */
@Composable
internal fun SpeechProvidersTab(voice: VoiceState, onOpen: (SpeechProvider) -> Unit) {
    IcodeSection("Providers") {
        voice.providers.forEach { provider ->
            val failure = voice.failures[provider.id]
            val using = SpeechWay.entries.filter { voice.chosenId(it) == provider.id }
            IcodeListRow(
                card = true,
                title = provider.name,
                subtitle = failure ?: SpeechRules.where(provider, if (provider.kind.hears) SpeechWay.Listening else SpeechWay.Speaking),
                subtitleStyle = IcodeType.MonoSmall.copy(color = if (failure == null) IcodeColors.TextSecondary else IcodeColors.Error),
                onClick = { onOpen(provider) },
                leading = { KindBadge(provider, highlighted = using.isNotEmpty()) },
                trailing = {
                    WayTags(provider.kind, using)
                    Chevron()
                },
            )
        }
    }
}

/** Who serves [way]: the providers that can, the one chosen checked, and the way to add or change one. */
@Composable
internal fun SpeechChooserSheet(way: SpeechWay, voice: VoiceState, modifier: Modifier, onClose: () -> Unit, onProviders: () -> Unit) {
    val gateway = LocalICodeGateway.current
    IcodeBottomSheet(
        title = way.name,
        subtitle = if (way == SpeechWay.Listening) "Who hears you" else "Who reads answers aloud",
        onClose = onClose,
        modifier = modifier,
        footer = { IcodeTextButton("Add or change providers", onProviders, Modifier.align(Alignment.CenterHorizontally)) },
    ) {
        voice.providers.filter { it.kind.serves(way) }.forEach { provider ->
            val chosen = provider.id == voice.chosenId(way)
            IcodeListRow(
                card = true,
                selected = chosen,
                title = provider.name,
                titleColor = if (chosen) IcodeColors.Accent else IcodeColors.TextPrimary,
                subtitle = SpeechRules.where(provider, way),
                onClick = {
                    gateway.dispatch(SpeechIntent.Use(provider.id, way))
                    onClose()
                },
                leading = { KindBadge(provider, highlighted = chosen) },
                trailing = { if (chosen) Icon(Icons.Outlined.Check, contentDescription = "Chosen", tint = IcodeColors.Accent) },
            )
        }
    }
}

/** The kinds a provider can be, where + starts. Android's is always there, so it is not offered. */
@Composable
internal fun SpeechKindSheet(modifier: Modifier, onClose: () -> Unit, onPick: (SpeechProviderKind) -> Unit) {
    IcodeBottomSheet(title = "Add provider", subtitle = "Choose a kind", onClose = onClose, modifier = modifier) {
        KindSection("On this phone", listOf(SpeechProviderKind.Local), onPick)
        KindSection("Cloud", CLOUD, onPick)
    }
}

@Composable
private fun KindSection(title: String, kinds: List<SpeechProviderKind>, onPick: (SpeechProviderKind) -> Unit) = IcodeSection(title) {
    kinds.forEach { kind ->
        IcodeListRow(
            card = true,
            title = kind.label,
            onClick = { onPick(kind) },
            leading = { AiIconBadge(AiIconResolver.resolveSpeechKind(kind)) },
            trailing = {
                WayTags(kind, using = emptyList())
                if (kind.needsKey) Need(Icons.Outlined.Key, "Needs an API key")
                if (kind.asksAddress) Need(Icons.Outlined.Dns, "You name the server")
                Chevron()
            },
        )
    }
}

@Composable
private fun WayTags(kind: SpeechProviderKind, using: List<SpeechWay>) = Row(horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
    SpeechWay.entries.filter(kind::serves).forEach { way ->
        IcodeTag(if (way == SpeechWay.Listening) "Hears" else "Speaks", if (way in using) IcodeColors.Green else IcodeColors.TextSecondary)
    }
}

@Composable
private fun Need(icon: ImageVector, words: String) =
    Icon(icon, contentDescription = words, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconSm))

@Composable
internal fun KindBadge(provider: SpeechProvider, highlighted: Boolean) {
    AiIconBadge(AiIconResolver.resolveSpeechProvider(provider), highlighted = highlighted)
}

private val CLOUD = listOf(
    SpeechProviderKind.OpenAI,
    SpeechProviderKind.Deepgram,
    SpeechProviderKind.Google,
    SpeechProviderKind.AssemblyAI,
    SpeechProviderKind.OpenAICompatible,
    SpeechProviderKind.ElevenLabs,
    SpeechProviderKind.Azure,
)
