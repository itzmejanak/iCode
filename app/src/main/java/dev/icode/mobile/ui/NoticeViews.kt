package dev.icode.mobile.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.CodeSurface
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.RelativeTime
import dev.icode.mobile.domain.notices.Notice
import dev.icode.mobile.domain.notices.NoticeAction
import dev.icode.mobile.domain.notices.NoticeRules
import dev.icode.mobile.domain.notices.NoticeTone

/** What its row and its sheet lead with: how it went, or that something lies in Trash. */
private val Notice.icon: ImageVector
    get() = when (tone) {
        NoticeTone.Problem -> Icons.Outlined.WarningAmber
        NoticeTone.HeadsUp -> Icons.Outlined.Schedule
        NoticeTone.Info -> Icons.Outlined.Info
        NoticeTone.Done -> if (actions.any { it is NoticeAction.Undo }) Icons.Outlined.DeleteOutline else Icons.Outlined.Check
    }

/** Red and amber for what needs the user, the accent for what worked; the rest stays quiet. */
private val Notice.tint: Color
    @Composable get() = when {
        tone == NoticeTone.Problem || tone == NoticeTone.HeadsUp -> tone.tint
        tone == NoticeTone.Done && actions.none { it is NoticeAction.Undo } -> IcodeColors.Accent
        else -> IcodeColors.TextSecondary
    }

/** A tone's colour on a tool's icon. */
internal val NoticeTone.tint: Color
    @Composable get() = when (this) {
        NoticeTone.Problem -> IcodeColors.Error
        NoticeTone.HeadsUp -> IcodeColors.Amber
        NoticeTone.Info -> IcodeColors.Accent
        NoticeTone.Done -> IcodeColors.Green
    }

/** One notification on its page (design/v2/entry/Home Redesign.html, 6): what happened, where and when. A tap opens all of it. */
@Composable
internal fun NoticeRow(notice: Notice, onOpen: () -> Unit, modifier: Modifier = Modifier) =
    IcodeChoice(
        notice.icon,
        titleOf(notice),
        listOf(notice.place?.workspace ?: notice.source.label, noticeTime(LocalContext.current, notice.at)).joinToString(", "),
        modifier,
        titleLines = 2,
        onClick = onOpen,
        iconTint = notice.tint,
    ) { Chevron() }

/**
 * A notification in full: what happened, where and when; why; the tool's own words; what helps ([onAct]), and below it
 * another way, Copy and Delete. [onAll] goes to the page, unless it is open.
 */
@Composable
internal fun NoticeSheet(notice: Notice, onAct: (NoticeAction) -> Unit, onDelete: () -> Unit, onAll: (() -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    val gateway = LocalICodeGateway.current
    val actions = NoticeRules.available(notice, LocalICodeSnapshot.current)
    val where = notice.place?.parts.orEmpty().ifEmpty { listOf(notice.source.label) }
    IcodeAskSheet(titleOf(notice), (where + noticeTime(context, notice.at)).joinToString(", "), onClose, face = { KitIcon(notice.icon, notice.tint) }) {
        if (notice.detail != null || notice.output != null) IcodeAskList {
            notice.detail?.let { SelectionContainer { Text(it, style = IcodeType.Body.copy(color = IcodeColors.TextSecondary)) } }
            notice.output?.let { output ->
                SelectionContainer {
                    CodeSurface(Modifier.fillMaxWidth().clip(IcodeKit.Card).heightIn(max = OUTPUT_MOST).verticalScroll(rememberScrollState())) { Text(output, style = IcodeType.MonoSmall) }
                }
            }
        }
        actions.firstOrNull()?.let { IcodeButton(it.label, { onAct(it) }, Modifier.fillMaxWidth()) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeKit.RowGap)) {
            actions.getOrNull(1)?.let { IcodeButton(it.label, { onAct(it) }, Modifier.weight(1f), tone = ButtonTone.Other) }
            val text = listOfNotNull(notice.title, notice.place?.line, notice.detail, notice.output).joinToString("\n\n")
            IcodeButton("Copy", { copyText(context, "Notification", text, "Copied", gateway::dispatch) }, Modifier.weight(1f), tone = ButtonTone.Other)
            IcodeButton("Delete", onDelete, Modifier.weight(1f), tone = ButtonTone.Other)
        }
        onAll?.let { IcodeButton("All Notifications", it, Modifier.fillMaxWidth(), tone = ButtonTone.Quiet) }
    }
}

/** A long answer of a tool scrolls in its place, so what helps stays in sight. */
private val OUTPUT_MOST = 180.dp

/** "Saved notes.md · 3 times": a title, with how many times it was told. */
internal fun titleOf(notice: Notice): String = if (notice.repeats > 1) "${notice.title} · ${notice.repeats} times" else notice.title

/** "10:42" today, as the phone writes it; then "yesterday", "Monday", "28 Dec". */
internal fun noticeTime(context: Context, at: Long): String = RelativeTime.day(at) ?: DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_TIME)
