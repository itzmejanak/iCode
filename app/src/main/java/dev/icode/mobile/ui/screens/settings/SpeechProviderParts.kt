package dev.icode.mobile.ui.screens.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLoadingLine
import dev.icode.mobile.designsystem.IcodeSelect
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LabeledTextField
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.SettingRow
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.Regions
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceChoices
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceOption
import dev.icode.mobile.domain.voice.VoiceRules
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.Voices
import dev.icode.mobile.ui.LocalICodeGateway

// The parts of a speech provider's page (docs/voice-and-phone-control.md).

/** An action on what a select shows: its button stands where the caret does. */
internal typealias RowAction = @Composable RowScope.() -> Unit

/** Where a way's audio or text goes: the first line of its tab. */
@Composable
internal fun RouteLine(what: String, destination: String) {
    Text("$what → $destination", style = IcodeType.MonoSmall.copy(color = IcodeColors.TextMuted), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Note(words: String) {
    Text(words, style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary))
}

/** Where [regions] are: Azure's typed, as Azure names it; the others' chosen from their servers, the first by default. */
@Composable
internal fun RegionField(regions: Regions, region: String?, problem: String?, onChange: (String?) -> Unit) {
    when (regions) {
        is Regions.Typed -> LabeledTextField("Region", region.orEmpty(), onChange, placeholder = regions.example, literal = true, problem = problem)
        is Regions.Fixed -> IcodeSelect(
            options = regions.hosts.map { it.second },
            selected = region ?: regions.hosts.first().second,
            optionLabel = { host -> regions.hosts.firstOrNull { it.second == host }?.first ?: host },
            onSelect = { host -> onChange(host.takeIf { it != regions.hosts.first().second }) },
            label = "Servers",
        )
    }
}

/** A voice [saved]'s API listed ([choices]), or why it could not be asked, or that it is being asked. */
@Composable
internal fun ListedVoice(saved: SpeechProvider?, choices: VoiceChoices?, chosen: String?, hear: RowAction?, onChoose: (String?) -> Unit) {
    val gateway = LocalICodeGateway.current
    when {
        saved == null -> Note("Once it is added, its voices are listed here.")
        choices == null -> IcodeLoadingLine("Asking ${saved.name} for its voices…")
        choices.problem != null -> {
            Text(choices.problem, style = IcodeType.Caption.copy(color = IcodeColors.Error))
            SecondaryButton("Try again", { gateway.dispatch(SpeechIntent.Choices(saved.id)) }, compact = true)
        }
        else -> ListedSelect("Voice", choices.voices, chosen, hear, onChoose)
    }
}

/** One of [listed], or Default — the provider's own choice. One it no longer lists stays shown, so saving again does not change it unseen. */
@Composable
internal fun ListedSelect(label: String, listed: List<VoiceOption>, chosen: String?, action: RowAction? = null, onChoose: (String?) -> Unit) {
    IcodeSelect(
        options = listOf(null) + listed.map { it.id } + listOfNotNull(chosen.takeIf { listed.none { option -> option.id == it } }),
        selected = chosen,
        optionLabel = { id -> if (id == null) "Default" else listed.firstOrNull { it.id == id }?.label ?: id },
        onSelect = onChoose,
        label = label,
        trailing = action,
    )
}

/**
 * One of the voices [provider]'s kind or its on-device model has for its language, the first by default;
 * where an account's own voices are named too, Its own voice takes one by its name.
 */
@Composable
internal fun FixedVoice(provider: SpeechProvider, hear: RowAction?, onChoose: (String?) -> Unit) {
    val offered = VoiceRules.voices(provider, LocalLocale.current.platformLocale.toLanguageTag())
    val named = (provider.kind.speaking?.voices as? Voices.Fixed)?.own == true
    val chosen = provider.voice
    var own by rememberSaveable(provider.id) { mutableStateOf(named && chosen != null && chosen !in offered) }
    if (offered.isEmpty()) return Note("${provider.name} has no voice for this language.")
    IcodeSelect(
        options = offered + listOfNotNull(OWN.takeIf { named }),
        selected = if (own) OWN else chosen?.takeIf { it in offered } ?: offered.first(),
        optionLabel = { if (it == OWN) "Its own voice" else it },
        onSelect = { picked ->
            own = picked == OWN
            onChoose(picked.takeIf { !own && it != offered.first() })
        },
        label = "Voice",
        trailing = hear,
    )
    if (own) LabeledTextField("Its own voice", chosen.orEmpty(), onChoose, placeholder = "Its name, as the dashboard shows it", literal = true)
}

/** The choice that takes an account's own voice by its name. */
private const val OWN = "\u0000own"

/** One of Android's own settings pages, which iCode opens: Android keeps them. */
@Composable
internal fun AndroidSettings(title: String, subtitle: String, icon: ImageVector, page: String) {
    val context = LocalContext.current
    SettingRow(
        title,
        Modifier.fillMaxWidth(),
        subtitle = subtitle,
        leadingIcon = icon,
        onClick = { context.openFirst(Intent(page), Intent(Settings.ACTION_SETTINGS)) },
    ) { Chevron() }
}

/** Settings' text-to-speech page: its action, which Android names nowhere public. */
internal const val TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"

/** Use [provider] for [way], or that it serves it now. */
@Composable
internal fun UseFor(way: SpeechWay, voice: VoiceState, provider: SpeechProvider) {
    val gateway = LocalICodeGateway.current
    val inUse = voice.chosenId(way) == provider.id
    SecondaryButton(
        if (inUse) "In use" else "Use for ${way.name.lowercase()}",
        { if (!inUse) gateway.dispatch(SpeechIntent.Use(provider.id, way)) },
        Modifier.fillMaxWidth(),
        color = if (inUse) IcodeColors.Green else IcodeColors.TextPrimary,
    )
}

/** Plays a sample of [provider]'s voice, as saved; stops whatever is read aloud. */
@Composable
internal fun HearButton(voice: VoiceState, provider: SpeechProvider) {
    val gateway = LocalICodeGateway.current
    IconButton(onClick = { gateway.dispatch(if (voice.speaking) VoiceIntent.Silence else SpeechIntent.Hear(provider.id)) }) {
        Icon(
            if (voice.speaking) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
            contentDescription = if (voice.speaking) "Stop the sample" else "Play a sample",
            tint = IcodeColors.Accent,
        )
    }
}

/** [HearButton] in a row of its own, where no voice is chosen above it. */
@Composable
internal fun HearRow(voice: VoiceState, provider: SpeechProvider) {
    SettingRow("Sample", Modifier.fillMaxWidth(), subtitle = if (voice.speaking) "Playing a sample…" else "How it reads your answers", leadingIcon = Icons.Outlined.PlayArrow) {
        HearButton(voice, provider)
    }
}

/** One test of [provider] as saved: it hears the user once, and what it heard — or why not — shows here and goes nowhere. */
internal class SpeechTest(val listening: Boolean, val words: String?, val failed: Boolean, val start: () -> Unit)

@Composable
internal fun rememberSpeechTest(voice: VoiceState, provider: SpeechProvider): SpeechTest {
    val gateway = LocalICodeGateway.current
    // What another provider's test heard is not this one's.
    var begun by rememberSaveable(provider.id) { mutableStateOf(false) }
    var waiting by rememberSaveable(provider.id) { mutableStateOf(false) }
    fun begin() {
        waiting = false
        begun = true
        gateway.dispatch(SpeechIntent.Test(provider.id))
    }
    LaunchedEffect(gateway, provider.id) {
        gateway.effects.collect { effect ->
            if (!waiting || effect !is ICodeEffect.SystemPermissionResolved || effect.permission != SystemPermission.Microphone) return@collect
            if (effect.granted) begin() else waiting = false
        }
    }
    val heard = voice.heard?.takeIf { begun && it.from == VoiceFrom.Test }
    val failure = if (heard == null) voice.failures[provider.id] else heard.problem
    return SpeechTest(
        listening = heard?.final == false,
        words = when {
            failure != null -> failure
            heard == null -> null
            heard.final -> "Heard: “${heard.text}”"
            else -> "Listening… ${heard.text}"
        },
        failed = failure != null,
        start = {
            if (voice.microphone) {
                begin()
            } else {
                waiting = true
                gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone))
            }
        },
    )
}

@Composable
internal fun SpeechTestButtons(test: SpeechTest) {
    val gateway = LocalICodeGateway.current
    if (test.listening) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton("Done", { gateway.dispatch(VoiceIntent.FinishListening) }, compact = true)
            IconButton(onClick = { gateway.dispatch(VoiceIntent.CancelListening) }) {
                Icon(Icons.Outlined.Stop, contentDescription = "Stop the test", tint = IcodeColors.TextSecondary)
            }
        }
        return
    }
    IconButton(onClick = test.start) {
        Icon(
            if (test.words == null) Icons.Outlined.Mic else Icons.Outlined.Refresh,
            contentDescription = if (test.words == null) "Test listening" else "Test again",
            tint = if (test.failed) IcodeColors.Error else IcodeColors.Accent,
        )
    }
}

@Composable
internal fun SpeechTestWords(test: SpeechTest) {
    test.words?.let { Text(it, style = IcodeType.Caption.copy(color = if (test.failed) IcodeColors.Error else IcodeColors.TextSecondary)) }
}
