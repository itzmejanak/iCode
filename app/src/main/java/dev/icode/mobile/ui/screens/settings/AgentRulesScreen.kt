package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AvTimer
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTag
import dev.icode.mobile.designsystem.IcodeTextField
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KeyChip
import dev.icode.mobile.designsystem.SettingRow
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentPolicyIntent
import dev.icode.mobile.domain.HandOverBoundary
import dev.icode.mobile.domain.phone.PhonePolicyPresets
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

private val INSTRUCTION_STARTERS = listOf(
    "Run tests after edits",
    "Keep replies brief",
    "Explain before changing",
)

/**
 * Settings › Assistant › Rules (#69, #71): shared operating instructions, hand-over boundaries,
 * and autonomy budget owned once by `AgentPolicyCoordinator` and visible identically to both user
 * and assistant.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentRulesScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val policy = LocalICodeSnapshot.current.agentPolicy
    val focusManager = LocalFocusManager.current
    var notesDraft by remember { mutableStateOf(policy.customInstructions) }
    var notesFocused by remember { mutableStateOf(false) }
    var stepsDraft by remember { mutableStateOf(policy.checkInSteps.toString()) }
    var stepsFocused by remember { mutableStateOf(false) }

    LaunchedEffect(policy.customInstructions) {
        if (!notesFocused) notesDraft = policy.customInstructions
    }
    LaunchedEffect(policy.checkInSteps) {
        if (!stepsFocused) stepsDraft = policy.checkInSteps.toString()
    }

    fun commitNotes() {
        val cleaned = AgentPolicy.cleanInstructions(notesDraft)
        notesDraft = cleaned
        if (cleaned != policy.customInstructions) gateway.dispatch(AgentPolicyIntent.SetCustomInstructions(cleaned))
    }

    fun commitSteps() {
        val parsed = stepsDraft.toIntOrNull()
        val next = if (parsed == null) AgentPolicy.DEFAULT_CHECK_IN_STEPS else AgentPolicy.clampCheckInSteps(parsed)
        stepsDraft = next.toString()
        if (next != policy.checkInSteps) gateway.dispatch(AgentPolicyIntent.SetCheckInSteps(next))
    }

    val latestCommit by rememberUpdatedState {
        if (notesFocused) commitNotes()
        if (stepsFocused) commitSteps()
    }
    DisposableEffect(Unit) { onDispose { latestCommit() } }

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar("Rules", subtitle = "Shared with the assistant", onBack = {
            latestCommit()
            actions.back()
        })
        IcodePageColumn(Modifier.weight(1f)) {
            IcodeSection("Instructions") {
                IcodeTextField(
                    value = notesDraft,
                    onValueChange = { raw ->
                        val clamped = raw.take(AgentPolicy.MAX_CUSTOM_INSTRUCTIONS)
                        notesDraft = clamped
                        val cleaned = AgentPolicy.cleanInstructions(clamped)
                        if (cleaned != policy.customInstructions) {
                            gateway.dispatch(AgentPolicyIntent.SetCustomInstructions(cleaned))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "How should iCode work for you? (e.g. run tests after edits, ask before pushing)",
                    textStyle = IcodeType.Body,
                    singleLine = false,
                    borderColor = if (notesFocused) IcodeColors.Accent else IcodeColors.Outline,
                    inputModifier = Modifier
                        .heightIn(min = IcodeSizes.MarkLg)
                        .onFocusChanged { state ->
                            if (notesFocused && !state.isFocused) commitNotes()
                            notesFocused = state.isFocused
                        },
                )
                if (notesDraft.isBlank()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                    ) {
                        INSTRUCTION_STARTERS.forEach { starter ->
                            KeyChip(
                                text = "+ $starter",
                                onClick = {
                                    notesDraft = starter
                                    gateway.dispatch(AgentPolicyIntent.SetCustomInstructions(starter))
                                },
                            )
                        }
                    }
                }
            }

            IcodeSection("Hand-Over Boundaries") {
                SettingRow(
                    title = "Security hand-over",
                    modifier = Modifier.fillMaxWidth(),
                    subtitle = "Passwords, payments, CAPTCHAs, permissions",
                    leadingIcon = Icons.Outlined.Lock,
                ) {
                    IcodeTag("ALWAYS", IcodeColors.TextSecondary)
                }
                IcodeCard(Modifier.fillMaxWidth()) {
                    Text(
                        "Also pause before",
                        style = IcodeType.Caption.copy(fontWeight = FontWeight.Medium),
                    )
                    Spacer(Modifier.height(IcodeSpacing.Space2))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                    ) {
                        HandOverBoundary.entries.forEach { boundary ->
                            val active = boundary in policy.extraHandOvers
                            KeyChip(
                                text = if (active) "✓ ${boundary.label}" else boundary.label,
                                active = active,
                                onClick = { gateway.dispatch(AgentPolicyIntent.ToggleHandOverBoundary(boundary)) },
                            )
                        }
                    }
                }
                SettingRow(
                    title = "Phone Control Policy",
                    modifier = Modifier.fillMaxWidth(),
                    subtitle = PhonePolicyPresets.summary(policy),
                    leadingIcon = Icons.Outlined.Tune,
                    onClick = { actions.navigate(Route.PhoneControlPolicy) },
                ) { Chevron() }
            }

            IcodeSection("Autonomy") {
                SettingRow(
                    title = "Check-in pace",
                    modifier = Modifier.fillMaxWidth(),
                    subtitle = "Pauses after ${policy.checkInSteps} steps (${AgentPolicy.MIN_CHECK_IN_STEPS}–${AgentPolicy.MAX_CHECK_IN_STEPS})",
                    leadingIcon = Icons.Outlined.AvTimer,
                ) {
                    IcodeCard(
                        elevated = true,
                        borderColor = if (stepsFocused) IcodeColors.Accent else IcodeColors.Outline,
                        padding = PaddingValues(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space1 + IcodeSpacing.Micro),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
                        ) {
                            BasicTextField(
                                value = stepsDraft,
                                onValueChange = { raw ->
                                    val digits = raw.filter(Char::isDigit).take(3)
                                    stepsDraft = digits
                                    digits.toIntOrNull()
                                        ?.takeIf { it in AgentPolicy.MIN_CHECK_IN_STEPS..AgentPolicy.MAX_CHECK_IN_STEPS }
                                        ?.let { if (it != policy.checkInSteps) gateway.dispatch(AgentPolicyIntent.SetCheckInSteps(it)) }
                                },
                                modifier = Modifier
                                    .width(IcodeSizes.BadgeMd)
                                    .onFocusChanged { state ->
                                        if (stepsFocused && !state.isFocused) commitSteps()
                                        stepsFocused = state.isFocused
                                    },
                                singleLine = true,
                                textStyle = IcodeType.Mono.copy(
                                    color = IcodeColors.Accent,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.End,
                                ),
                                cursorBrush = SolidColor(IcodeColors.Accent),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = {
                                    commitSteps()
                                    focusManager.clearFocus()
                                }),
                            )
                            Text("steps", style = IcodeType.MonoSmall.copy(color = IcodeColors.TextMuted))
                        }
                    }
                }
                Text(
                    "Long chats auto-compact at ${policy.autoCompactPercent}% automatically.",
                    style = IcodeType.Caption.copy(color = IcodeColors.TextMuted),
                )
            }
        }
    }
}
