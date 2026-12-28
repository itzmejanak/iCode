package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeListRow
import dev.icode.mobile.designsystem.IcodeTag
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSheetOverlay
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.SettingRow
import dev.icode.mobile.designsystem.StatusLabel
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.ui.AiIconBadge
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

/**
 * Settings › Assistant › Voice › Speech Providers (docs/voice-and-phone-control.md): the
 * providers that hear the user or read the answers aloud, Android's first, the one that listens and the
 * one that speaks marked; + adds one, by its kind.
 */
/** The provider list shown inside Voice's Providers tab. */
@Composable
internal fun SpeechProvidersTabContent(voice: VoiceState, onOpen: (SpeechProvider) -> Unit) {
    IcodeSection("Providers") {
        voice.providers.forEach { provider ->
            val ways = SpeechWay.entries.filter { voice.chosenId(it) == provider.id }
            SpeechProviderRow(provider, ways, failure = voice.failures[provider.id]) { onOpen(provider) }
        }
    }
}

/** A provider, and each way it serves now. */
@Composable
private fun SpeechProviderRow(provider: SpeechProvider, ways: List<SpeechWay>, failure: String?, onClick: () -> Unit) {
    val inUse = ways.isNotEmpty()
    IcodeListRow(
        card = true,
        selected = inUse,
        onClick = onClick,
        leading = { KindBadge(provider, highlighted = inUse) },
        content = {
            Column(Modifier.weight(1f)) {
                Text(provider.uiName, style = IcodeType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(dev.icode.mobile.designsystem.IcodeSpacing.Space1)) {
                    if (provider.kind.hears) IcodeTag("Hears", if (SpeechWay.Listening in ways) IcodeColors.Green else IcodeColors.TextSecondary, filled = SpeechWay.Listening in ways)
                    if (provider.kind.speaking != null) IcodeTag("Speaks", if (SpeechWay.Speaking in ways) IcodeColors.Green else IcodeColors.TextSecondary, filled = SpeechWay.Speaking in ways)
                    if (provider.kind.needsKey) IcodeTag("Key", IcodeColors.TextSecondary)
                    if (provider.kind.asksAddress) IcodeTag("Server", IcodeColors.TextSecondary)
                }
                if (failure != null) StatusLabel(failure, IcodeColors.Error)
                else if (!inUse) Text(provider.kind.uiLabel, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        trailing = { Chevron() },
    )
}

/** What a provider does in [this] way, as its row says it. */
internal val SpeechWay.doing: String
    get() = when (this) {
        SpeechWay.Listening -> "Listens"
        SpeechWay.Speaking -> "Speaks"
    }

/**
 * Who serves [way], as a sheet from the bottom of the Voice page (docs/voice-and-phone-control.md): the providers that
 * can, the one chosen checked, and Providers › at its foot, where one is added or changed.
 */
@Composable
internal fun SpeechChooserSheet(way: SpeechWay, voice: VoiceState, modifier: Modifier, onClose: () -> Unit, onProviders: () -> Unit) {
    val gateway = LocalICodeGateway.current
    val (title, subtitle) = when (way) {
        SpeechWay.Listening -> "Speech Recognition" to "Who hears you"
        SpeechWay.Speaking -> "Voice" to "Who reads the answers aloud"
    }
    IcodeBottomSheet(
        title = title,
        subtitle = subtitle,
        onClose = onClose,
        modifier = modifier,
        footer = {
            SettingRow("Providers", Modifier.fillMaxWidth(), subtitle = "Add one, or change one", leadingIcon = Icons.Outlined.Tune, onClick = onProviders) { Chevron() }
        },
    ) {
        voice.providers.filter { it.kind.serves(way) }.forEach { provider ->
            val chosen = provider.id == voice.chosenId(way)
            IcodeListRow(
                card = true,
                selected = chosen,
                title = provider.uiName,
                subtitle = SpeechRules.where(provider, way).ifEmpty { provider.kind.label },
                subtitleStyle = IcodeType.Caption,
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

/** The kinds a provider can be, as a sheet: where + starts. Android's is always there, so it is not offered. */
@Composable
internal fun SpeechKindSheet(modifier: Modifier, onClose: () -> Unit, onPick: (SpeechProviderKind) -> Unit) {
    IcodeBottomSheet(title = "Add Provider", subtitle = "Choose its kind", onClose = onClose, modifier = modifier) {
        SpeechProviderKind.entries.filter { it != SpeechProviderKind.Android }.forEach { kind ->
            IcodeListRow(
                card = true,
                title = kind.uiLabel,
                subtitle = kind.description,
                subtitleStyle = IcodeType.Caption,
                onClick = { onPick(kind) },
                leading = { KindBadge(kind, highlighted = false) },
                trailing = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = IcodeColors.TextSecondary) },
            )
        }
    }
}

@Composable
internal fun KindBadge(provider: SpeechProvider, highlighted: Boolean) {
    AiIconBadge(AiIconResolver.resolveSpeechProvider(provider), highlighted = highlighted)
}

@Composable
internal fun KindBadge(kind: SpeechProviderKind, highlighted: Boolean) {
    AiIconBadge(AiIconResolver.resolveSpeechKind(kind), highlighted = highlighted)
}

/** What a kind is, in a few words: whether words come as the user speaks, whether it reads aloud, and what it needs. */
internal val SpeechProviderKind.description: String
    get() = listOfNotNull(
        when {
            !hears -> "Reads aloud"
            live -> "Words as you speak"
            else -> "Words once you stop"
        },
        "reads aloud".takeIf { hears && speaking != null },
        "needs an API key".takeIf { needsKey },
        "a server you name".takeIf { asksAddress },
    ).joinToString(" · ")

internal val SpeechProviderKind.uiLabel: String get() = if (this == SpeechProviderKind.Local) "On-device" else label

internal val SpeechProvider.uiName: String get() = if (kind == SpeechProviderKind.Local && name == kind.label) kind.uiLabel else name
