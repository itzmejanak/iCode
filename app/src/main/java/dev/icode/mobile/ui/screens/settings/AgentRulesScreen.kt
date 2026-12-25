package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AvTimer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.SettingRow
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentPolicyIntent
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

/**
 * Settings › Assistant › Rules (#69, #71): shared assistant rules and autonomy budget owned once
 * by `AgentPolicyCoordinator` and visible identically to both user and assistant.
 */
@Composable
fun AgentRulesScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val policy = LocalICodeSnapshot.current.agentPolicy
    val focusManager = LocalFocusManager.current
    var stepsDraft by remember { mutableStateOf(policy.checkInSteps.toString()) }
    var stepsFocused by remember { mutableStateOf(false) }

    LaunchedEffect(policy.checkInSteps) {
        if (!stepsFocused) stepsDraft = policy.checkInSteps.toString()
    }

    fun commitSteps() {
        val parsed = stepsDraft.toIntOrNull()
        val next = if (parsed == null) AgentPolicy.DEFAULT_CHECK_IN_STEPS else AgentPolicy.clampCheckInSteps(parsed)
        stepsDraft = next.toString()
        if (next != policy.checkInSteps) gateway.dispatch(AgentPolicyIntent.SetCheckInSteps(next))
    }

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar("Rules", subtitle = "Shared with the assistant", onBack = {
            if (stepsFocused) commitSteps()
            actions.back()
        })
        IcodePageColumn(Modifier.weight(1f)) {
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
