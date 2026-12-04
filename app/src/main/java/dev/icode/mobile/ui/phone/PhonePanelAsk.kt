package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.domain.AssistantAnswer
import dev.icode.mobile.domain.AssistantApproval
import dev.icode.mobile.domain.AssistantClarification
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantQuestion
import dev.icode.mobile.domain.AssistantQuestionRules
import dev.icode.mobile.domain.AssistantReply
import dev.icode.mobile.domain.ICodeIntent

/**
 * State 9: Inline clarification with amber "Waiting for you" badge and wrapping option pills.
 * Single-question, single-select submits in one tap; multi-select or multi-question lets the user
 * step through every question before submitting.
 */
@Composable
internal fun FloatingClarificationBlock(clarification: AssistantClarification, actions: PanelActions) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AssistantHeader(waiting = true)
        ClarificationChoicesBody(clarification, actions, titleSizeSp = 17f)
    }
}

/** Shared interactive clarification body used in both State 9 (inline) and State 11 (card). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClarificationChoicesBody(
    clarification: AssistantClarification,
    actions: PanelActions,
    titleSizeSp: Float,
) {
    val questions = clarification.questions
    if (questions.isEmpty()) return
    val callId = clarification.call.id
    var at by remember(callId) { mutableIntStateOf(0) }
    var answers by remember(callId) { mutableStateOf(List(questions.size) { AssistantQuestion.Answer() }) }
    val index = at.coerceIn(questions.indices)
    val question = questions[index]
    val answer = answers[index]
    val instantSubmit = questions.size == 1 && !question.multiple

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (questions.size > 1) {
            Text(
                text = "${question.header} · ${index + 1} of ${questions.size}",
                style = floatingText(12f, FontWeight.Medium, color = IcodeColors.TextSecondary),
            )
        }
        Text(
            text = question.text,
            style = floatingText(titleSizeSp, if (titleSizeSp >= 18f) FontWeight.SemiBold else FontWeight.Normal, lineHeightRatio = 1.5f),
        )
        if (question.options.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                question.options.forEach { option ->
                    val chosen = option.label in answer.chosen
                    Box(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(IcodeShapes.Pill)
                            .background(if (chosen) IcodeColors.Accent.copy(alpha = 0.18f) else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
                            .border(1.dp, if (chosen) IcodeColors.Accent else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_CHIP), IcodeShapes.Pill)
                            .clickable(role = Role.Button) {
                                if (instantSubmit) {
                                    val one = listOf(AssistantQuestion.Answer(chosen = listOf(option.label)))
                                    actions.dispatch(ICodeIntent.ReplyAssistant(callId, AssistantReply.Answered(one)))
                                } else {
                                    val nextChosen = when {
                                        !question.multiple -> listOf(option.label)
                                        chosen -> answer.chosen - option.label
                                        else -> answer.chosen + option.label
                                    }
                                    answers = answers.toMutableList().also { it[index] = AssistantQuestion.Answer(chosen = nextChosen) }
                                    if (!question.multiple && index < questions.lastIndex) at = index + 1
                                }
                            }
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = option.label,
                            style = floatingText(15f, FontWeight.Medium, color = if (chosen) IcodeColors.Accent else IcodeColors.TextPrimary),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (!instantSubmit) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (index > 0) OutlinedPillButton("Back", Modifier.weight(1f), onClick = { at = index - 1 })
                val isLast = index == questions.lastIndex
                val canProceed = if (isLast) AssistantQuestionRules.complete(questions, answers) else answer.given
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(IcodeShapes.Pill)
                        .background(if (canProceed) IcodeColors.Accent else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL))
                        .clickable(enabled = canProceed, role = Role.Button) {
                            if (isLast) actions.dispatch(ICodeIntent.ReplyAssistant(callId, AssistantReply.Answered(answers)))
                            else at = index + 1
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (isLast) "Send" else "Next",
                        style = floatingText(14f, FontWeight.SemiBold, color = if (canProceed) IcodeColors.OnAccent else IcodeColors.TextMuted),
                    )
                }
            }
        }
    }
}

/** Shared approval body for both State 11 (floating card) and inline open-panel approvals. */
@Composable
internal fun ApprovalActionsContent(approval: AssistantApproval, workspace: String?, actions: PanelActions) {
    val workspaceName = workspace?.let(AssistantPlace::name)
    val title = AssistantPermissions.question(approval, AssistantPlace.name(workspace))
    val detailLine = humanizePhoneText(approval.detail.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim())
    val allowInLabel = AssistantPermissions.allowIn(approval, workspaceName)
    val allowOnceLabel = if (approval.reach == null) "Allow" else "Allow once"
    val answer = { it: AssistantAnswer -> actions.dispatch(ICodeIntent.AnswerAssistant(approval.call.id, it)) }

    AmberStatusBadge("Needs your OK")
    Text(text = title, style = floatingText(18f, FontWeight.SemiBold))
    if (detailLine.isNotEmpty()) {
        Text(
            text = detailLine,
            style = floatingText(15f, color = IcodeColors.TextSecondary),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedPillButton("Deny", Modifier.weight(1f)) { answer(AssistantAnswer.Deny) }
        if (allowInLabel != null) {
            OutlinedPillButton(allowInLabel, Modifier.weight(1f)) { answer(AssistantAnswer.AllowInChat) }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(IcodeColors.Accent)
            .clickable(role = Role.Button) { answer(AssistantAnswer.Allow) },
        contentAlignment = Alignment.Center,
    ) {
        Text(text = allowOnceLabel, style = floatingText(15f, FontWeight.SemiBold, color = IcodeColors.OnAccent), maxLines = 1)
    }
}

/** Shared pause / hand-over body for both State 11 and inline open-panel pauses. */
@Composable
internal fun PauseActionsContent(pause: AssistantPause, actions: PanelActions) {
    AmberStatusBadge("Needs your OK")
    Text(text = pause.kind.question, style = floatingText(18f, FontWeight.SemiBold))
    if (pause.detail.isNotBlank()) {
        Text(
            text = humanizePhoneText(pause.detail),
            style = floatingText(15f, color = IcodeColors.TextSecondary),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedPillButton("Stop", Modifier.weight(1f), onClick = actions.stop)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(44.dp)
                .clip(IcodeShapes.Pill)
                .background(IcodeColors.Accent)
                .clickable(role = Role.Button) { actions.dispatch(ICodeIntent.ContinueAssistant) },
            contentAlignment = Alignment.Center,
        ) {
            Text(text = pause.kind.proceed, style = floatingText(14f, FontWeight.SemiBold, color = IcodeColors.OnAccent))
        }
    }
}
