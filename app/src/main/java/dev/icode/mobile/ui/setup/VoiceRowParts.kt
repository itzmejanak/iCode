package dev.icode.mobile.ui.setup

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeIconKey
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeSwitchRow
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.HeardRegions
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.SpokenReplies
import dev.icode.mobile.domain.voice.VoiceRow
import dev.icode.mobile.domain.voice.VoiceRows
import dev.icode.mobile.domain.voice.VoiceStanding
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.VoiceWho
import dev.icode.mobile.domain.voice.languageName
import java.util.Locale

// The rows of voice (design/v2/Voice Settings Redesign.html), the same on its page in Settings and on the first
// start. What each says is worked out in VoiceRows; a tap on one opens its sheet (VoiceSheets.kt).

/** The one language, by its own name, and as the phone's user reads it. */
@Composable
internal fun LanguageRow(voice: VoiceState, phone: String, onOpen: () -> Unit) {
    val tag = voice.languageUsed(phone)
    val title = if (voice.language != null && tag != phone && '-' in tag) HeardRegions.of(tag, phone).name else languageName(tag)
    IcodeChoice(Icons.Outlined.Language, title, if (voice.language == null || tag == phone) "Your phone's language" else languageName(tag, Locale.forLanguageTag(phone)), onClick = onOpen) { Chevron() }
}

/**
 * Who serves [way]: a tap opens the sheet of all who can. Its [end] is for one that is ready. Where [onFix] is
 * null, on the first start, nothing is brought or mended yet, so the row only says what it would take.
 */
@Composable
internal fun WhoRow(way: SpeechWay, rows: VoiceRows, dispatch: (ICodeIntent) -> Unit, onOpen: () -> Unit, onFix: ((SpeechProvider) -> Unit)?, words: String? = null, end: @Composable RowScope.() -> Unit = {}) {
    val row = rows.row(way)
    val icon = iconOf(way, row.who)
    val model = (row.who as? VoiceWho.Here)?.model
    when (val standing = row.standing) {
        is VoiceStanding.Coming -> IcodeJob(icon, row.title, row.words, standing.fraction ?: 0f, onClick = onOpen, opens = false) {
            IcodeIconKey(Icons.Outlined.Close, "Cancel the download", { model?.let { dispatch(LocalModelIntent.CancelDownload(it.id)) } }, tint = IcodeColors.TextSecondary)
        }
        is VoiceStanding.Failed -> IcodeJob(icon, row.title, row.words, standing.fraction ?: 1f, tone = IcodeTone.Error, onClick = onOpen) {
            IcodeButton("Retry", { model?.let { dispatch(rows.bring(it)) } }, mini = true)
        }
        VoiceStanding.Broken -> IcodeJob(icon, row.title, row.words, 1f, tone = IcodeTone.Error, onClick = onOpen) {
            val provider = (row.who as? VoiceWho.Service)?.provider?.takeIf { it.kind != SpeechProviderKind.Android }
            if (provider != null && onFix != null) IcodeButton("Fix", { onFix(provider) }, mini = true)
        }
        VoiceStanding.ToGet -> IcodeChoice(icon, row.title, if (onFix == null) "${row.words} · offline" else row.words, onClick = onOpen) {
            if (onFix != null) IcodeButton("Download", { model?.let { dispatch(rows.bring(it)) } }, mini = true)
            Chevron()
        }
        VoiceStanding.Ready, VoiceStanding.Unfit -> IcodeChoice(icon, row.title, words ?: row.words, tone = if (standing == VoiceStanding.Unfit) IcodeTone.Warning else IcodeTone.Neutral, onClick = onOpen) {
            end()
            Chevron()
        }
    }
}

/** Plays a voice, and while it [plays], stops it. */
@Composable
internal fun PlayKey(plays: Boolean, name: String, dispatch: (ICodeIntent) -> Unit, sample: VoiceIntent) {
    if (plays) {
        IcodeIconKey(Icons.Outlined.Stop, "Stop the sample", { dispatch(VoiceIntent.Silence) })
    } else {
        IcodeIconKey(Icons.Outlined.PlayArrow, "Play $name", { dispatch(sample) })
    }
}

/** Whether the floating assistant reads its answers aloud. */
@Composable
internal fun ReadAloudRow(voice: VoiceState, dispatch: (ICodeIntent) -> Unit) =
    IcodeSwitchRow("Read answers aloud", voice.spoken != SpokenReplies.Off) { on -> dispatch(VoiceIntent.ChooseSpokenReplies(if (on) SpokenReplies.InBubble else SpokenReplies.Off)) }

private fun iconOf(way: SpeechWay, who: VoiceWho): ImageVector = when {
    way == SpeechWay.Speaking -> Icons.AutoMirrored.Outlined.VolumeUp
    who is VoiceWho.Here -> Icons.Outlined.Mic
    (who as VoiceWho.Service).provider.kind == SpeechProviderKind.Android -> Icons.Outlined.Android
    else -> Icons.Outlined.GraphicEq
}
