package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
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
import kotlinx.coroutines.launch

/** State 9: Inline clarification with amber "Waiting for you" badge, swipeable questions, Skip, and Back. */
@Composable
internal fun FloatingClarificationBlock(
    clarification: AssistantClarification,
    actions: PanelActions,
    onBackToChat: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AssistantHeader(waiting = true)
        ClarificationChoicesBody(clarification, actions, titleSizeSp = 17f, onBackToChat = onBackToChat)
    }
}

/**
 * Shared interactive clarification body used in both State 9 (inline) and State 11 (card).
 * Supports horizontal swiping between questions, step chips, `Other…` custom answers,
 * always-available `Skip`, and `Back` (including on Question 1 to step back to chat/composer).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClarificationChoicesBody(
    clarification: AssistantClarification,
    actions: PanelActions,
    titleSizeSp: Float,
    onBackToChat: () -> Unit = {},
) {
    val questions = clarification.questions
    if (questions.isEmpty()) return
    val callId = clarification.call.id
    val pagerState = rememberPagerState(initialPage = 0) { questions.size }
    val scope = rememberCoroutineScope()
    var answers by remember(callId) { mutableStateOf(List(questions.size) { AssistantQuestion.Answer() }) }
    val index = pagerState.currentPage.coerceIn(questions.indices)
    val currentAnswer = answers[index]
    val instantSingle = questions.size == 1 && !questions[0].multiple && currentAnswer.own == null

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (questions.size > 1) {
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    questions.forEachIndexed { i, q ->
                        val active = i == index
                        val done = answers[i].given
                        val label = if (done) "${i + 1} · ${q.header} ✓" else "${i + 1} · ${q.header}"
                        Box(
                            modifier = Modifier.height(28.dp).clip(IcodeShapes.Pill)
                                .background(if (active) IcodeColors.AccentFill.copy(alpha = 0.16f) else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
                                .border(1.dp, if (active) IcodeColors.Accent else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), IcodeShapes.Pill)
                                .clickable(role = Role.Button) { scope.launch { pagerState.animateScrollToPage(i) } }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, style = floatingText(12f, FontWeight.Medium, color = if (active) IcodeColors.Accent else IcodeColors.TextSecondary), maxLines = 1)
                        }
                    }
                }
            } else {
                Text(
                    text = questions[0].header,
                    style = floatingText(12f, FontWeight.Medium, color = IcodeColors.TextSecondary),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier.height(28.dp).clip(IcodeShapes.Pill)
                    .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_CHIP), IcodeShapes.Pill)
                    .clickable(role = Role.Button, onClickLabel = "Skip questions") {
                        actions.dispatch(ICodeIntent.ReplyAssistant(callId, AssistantReply.Skipped))
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Skip", style = floatingText(12f, FontWeight.Medium, color = IcodeColors.TextSecondary))
            }
        }

        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
            val question = questions[page]
            val answer = answers[page]
            val update = { next: AssistantQuestion.Answer -> answers = answers.toMutableList().also { it[page] = next } }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = question.text,
                    style = floatingText(titleSizeSp, if (titleSizeSp >= 18f) FontWeight.SemiBold else FontWeight.Normal, lineHeightRatio = 1.5f),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    question.options.forEach { option ->
                        val chosen = option.label in answer.chosen
                        ChoicePill(option.label, chosen) {
                            if (questions.size == 1 && !question.multiple) {
                                val one = listOf(AssistantQuestion.Answer(chosen = listOf(option.label)))
                                actions.dispatch(ICodeIntent.ReplyAssistant(callId, AssistantReply.Answered(one)))
                            } else {
                                val nextChosen = when {
                                    !question.multiple -> listOf(option.label)
                                    chosen -> answer.chosen - option.label
                                    else -> answer.chosen + option.label
                                }
                                update(if (question.multiple) answer.copy(chosen = nextChosen) else AssistantQuestion.Answer(chosen = nextChosen))
                                if (!question.multiple && page < questions.lastIndex) scope.launch { pagerState.animateScrollToPage(page + 1) }
                            }
                        }
                    }
                    val ownActive = answer.own != null
                    ChoicePill("Other…", ownActive) {
                        update(
                            when {
                                !question.multiple -> AssistantQuestion.Answer(own = answer.own.orEmpty())
                                ownActive -> answer.copy(own = null)
                                else -> answer.copy(own = "")
                            },
                        )
                    }
                }
                if (answer.own != null) {
                    Box(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
                            .border(1.dp, IcodeColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        if (answer.own.isEmpty()) Text("Type your answer…", style = floatingText(14.5f, color = IcodeColors.TextMuted))
                        BasicTextField(
                            value = answer.own,
                            onValueChange = { update(answer.copy(own = it)) },
                            textStyle = floatingText(14.5f),
                            cursorBrush = SolidColor(IcodeColors.Accent),
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        if (questions.size > 1) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                repeat(questions.size) { i ->
                    val active = i == index
                    Box(
                        Modifier.height(5.dp).width(if (active) 16.dp else 5.dp).clip(CircleShape)
                            .background(if (active) IcodeColors.Accent else IcodeColors.TextMuted.copy(alpha = 0.45f)),
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedPillButton(
                label = "Back",
                modifier = if (instantSingle) Modifier.fillMaxWidth() else Modifier.weight(1f),
                onClick = {
                    if (index > 0) scope.launch { pagerState.animateScrollToPage(index - 1) }
                    else onBackToChat()
                },
            )
            if (!instantSingle) {
                val isLast = index == questions.lastIndex
                val canProceed = if (isLast) AssistantQuestionRules.complete(questions, answers) else currentAnswer.given
                Box(
                    modifier = Modifier.weight(1f).height(44.dp).clip(IcodeShapes.Pill)
                        .background(if (canProceed) IcodeColors.AccentFill else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL))
                        .clickable(enabled = canProceed, role = Role.Button) {
                            if (isLast) actions.dispatch(ICodeIntent.ReplyAssistant(callId, AssistantReply.Answered(answers)))
                            else scope.launch { pagerState.animateScrollToPage(index + 1) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (isLast) "Send" else "Next", style = floatingText(14f, FontWeight.SemiBold, color = if (canProceed) IcodeColors.OnAccent else IcodeColors.TextMuted))
                }
            }
        }
    }
}

@Composable
private fun ChoicePill(label: String, chosen: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier.height(42.dp).clip(IcodeShapes.Pill)
            .background(if (chosen) IcodeColors.AccentFill.copy(alpha = 0.18f) else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
            .border(1.dp, if (chosen) IcodeColors.Accent else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_CHIP), IcodeShapes.Pill)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = floatingText(14.5f, FontWeight.Medium, color = if (chosen) IcodeColors.Accent else IcodeColors.TextPrimary), maxLines = 1)
    }
}

/** Shared approval body for both State 11 (floating card) and inline open-panel approvals. */
@Composable
internal fun ApprovalActionsContent(approval: AssistantApproval, workspace: String?, actions: PanelActions, showBadge: Boolean = true) {
    val workspaceName = workspace?.let(AssistantPlace::name)
    val title = AssistantPermissions.question(approval, AssistantPlace.name(workspace))
    val detailLine = humanizePhoneText(approval.detail.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim())
    val allowInLabel = AssistantPermissions.allowIn(approval, workspaceName)
    val allowOnceLabel = if (approval.reach == null) "Allow" else "Allow once"
    val answer = { it: AssistantAnswer -> actions.dispatch(ICodeIntent.AnswerAssistant(approval.call.id, it)) }

    if (showBadge) AmberStatusBadge("Needs your OK")
    Text(text = title, style = floatingText(18f, FontWeight.SemiBold))
    if (detailLine.isNotEmpty()) {
        Text(detailLine, style = floatingText(15f, color = IcodeColors.TextSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedPillButton("Deny", Modifier.weight(1f)) { answer(AssistantAnswer.Deny) }
        if (allowInLabel != null) OutlinedPillButton(allowInLabel, Modifier.weight(1f)) { answer(AssistantAnswer.AllowInChat) }
    }
    Box(
        modifier = Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(IcodeColors.AccentFill)
            .clickable(role = Role.Button) { answer(AssistantAnswer.Allow) },
        contentAlignment = Alignment.Center,
    ) {
        Text(text = allowOnceLabel, style = floatingText(15f, FontWeight.SemiBold, color = IcodeColors.OnAccent), maxLines = 1)
    }
}

/** Shared pause / hand-over / permission body for both State 11 and inline open-panel pauses (#73). */
@Composable
internal fun PauseActionsContent(pause: AssistantPause, actions: PanelActions, showBadge: Boolean = true) {
    pause.permission?.let { p ->
        return FloatingPermissionCard(p, pause.detail, framed = showBadge,
            onAllow = { actions.allow(p) },
            onNotNow = { actions.dispatch(ICodeIntent.DeclineAssistantPause) })
    }
    if (pause.kind == AssistantPause.Kind.PhoneControl) {
        return PhoneControlCard(pause.detail, framed = showBadge, onTurnOn = actions.turnOnPhone) { actions.dispatch(ICodeIntent.DeclineAssistantPause) }
    }
    if (showBadge) AmberStatusBadge("Needs your OK")
    Text(text = pause.kind.question, style = floatingText(18f, FontWeight.SemiBold))
    if (pause.detail.isNotBlank()) Text(humanizePhoneText(pause.detail), style = floatingText(15f, color = IcodeColors.TextSecondary), maxLines = 3, overflow = TextOverflow.Ellipsis)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedPillButton("Stop", Modifier.weight(1f), onClick = actions.stop)
        Box(
            modifier = Modifier.weight(1f).height(44.dp).clip(IcodeShapes.Pill).background(IcodeColors.AccentFill)
                .clickable(role = Role.Button) { actions.dispatch(ICodeIntent.ContinueAssistant) },
            contentAlignment = Alignment.Center,
        ) {
            Text(text = pause.kind.proceed, style = floatingText(14f, FontWeight.SemiBold, color = IcodeColors.OnAccent))
        }
    }
}
