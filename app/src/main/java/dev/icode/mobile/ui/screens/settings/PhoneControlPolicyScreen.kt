package dev.icode.mobile.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.RestartAlt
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import dev.icode.mobile.designsystem.BottomBarItem
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeBottomBar
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeConfirmSheet
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.ThreeColumnActions
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentPolicyIntent
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.PhonePolicyCategory
import dev.icode.mobile.domain.phone.PhonePolicyGroup
import dev.icode.mobile.domain.phone.PhonePolicyPreset
import dev.icode.mobile.domain.phone.PhonePolicyPresets
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

private enum class PolicyBottomTab { Policy, Activity }

/**
 * Dedicated Settings › Assistant › Phone Control › Control Policy screen (Variant 1A):
 * presets + compact tap-to-cycle rows with inline 4-way expand, and redacted Activity on [IcodeBottomBar].
 */
@Composable
fun PhoneControlPolicyScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    val policy = snapshot.agentPolicy
    val audit = snapshot.phone.recentAudit
    var tab by rememberSaveable { mutableStateOf(PolicyBottomTab.Policy) }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    var clearing by rememberSaveable { mutableStateOf(false) }
    if (clearing) {
        IcodeConfirmSheet(
            title = "Clear the activity log?",
            message = "The list of what was done on the phone is deleted.",
            confirmLabel = "Clear",
            onConfirm = { clearing = false; gateway.dispatch(PhoneIntent.ClearAuditLog) },
            onDismiss = { clearing = false },
        )
    }

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar(
            title = "Control Policy",
            subtitle = if (tab == PolicyBottomTab.Policy) "Shared with assistant & coding agents" else "Redacted execution and verification log",
            onBack = actions.back,
            actions = {
                if (tab == PolicyBottomTab.Policy && !PhonePolicyPresets.isDefault(policy)) {
                    IconButton(onClick = { gateway.dispatch(AgentPolicyIntent.ResetPhoneCapabilityTiers) }) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = "Reset defaults", tint = IcodeColors.Accent)
                    }
                } else if (tab == PolicyBottomTab.Activity && audit.isNotEmpty()) {
                    IconButton(onClick = { clearing = true }) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear log", tint = IcodeColors.TextSecondary)
                    }
                }
            },
        )
        IcodePageColumn(Modifier.weight(1f)) {
            when (tab) {
                PolicyBottomTab.Policy -> PolicyTabContent(
                    policy = policy,
                    expandedId = expandedId,
                    onToggleExpand = { id -> expandedId = if (expandedId == id) null else id },
                    onPreset = { preset -> gateway.dispatch(AgentPolicyIntent.ApplyPhonePolicyPreset(preset)) },
                    onTier = { category, tier -> gateway.dispatch(AgentPolicyIntent.SetPhoneCapabilityTier(category, tier)) },
                )
                PolicyBottomTab.Activity -> ActivityTabContent(audit)
            }
        }
        IcodeBottomBar(
            items = listOf(
                BottomBarItem(
                    label = "Policy",
                    onClick = { tab = PolicyBottomTab.Policy },
                    active = tab == PolicyBottomTab.Policy,
                ),
                BottomBarItem(
                    label = "Activity",
                    onClick = { tab = PolicyBottomTab.Activity },
                    active = tab == PolicyBottomTab.Activity,
                    count = audit.size.takeIf { it > 0 },
                    countTone = IcodeTone.Neutral,
                ),
            ),
        )
    }
}

@Composable
private fun PolicyTabContent(
    policy: AgentPolicy,
    expandedId: String?,
    onToggleExpand: (String) -> Unit,
    onPreset: (PhonePolicyPreset) -> Unit,
    onTier: (PhonePolicyCategory, ControlTier) -> Unit,
) {
    val activePreset = PhonePolicyPresets.activePreset(policy)
    Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
        ThreeColumnActions(
            first = { PresetChip(PhonePolicyPreset.Strict, activePreset == PhonePolicyPreset.Strict, onPreset) },
            second = { PresetChip(PhonePolicyPreset.Balanced, activePreset == PhonePolicyPreset.Balanced, onPreset) },
            third = { PresetChip(PhonePolicyPreset.Autonomous, activePreset == PhonePolicyPreset.Autonomous, onPreset) },
        )
        TierLegend()
    }
    PhonePolicyGroup.entries.forEach { group ->
        IcodeSection(group.label) {
            IcodeCard(Modifier.fillMaxWidth(), padding = PaddingValues(IcodeSpacing.None)) {
                group.categories.forEachIndexed { index, category ->
                    if (index > 0) Divider()
                    PolicyCategoryRow(
                        category = category,
                        tier = policy.tierFor(category),
                        expanded = expandedId == category.id,
                        onToggleExpand = { onToggleExpand(category.id) },
                        onTier = { next -> onTier(category, next) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetChip(preset: PhonePolicyPreset, isSelected: Boolean, onPreset: (PhonePolicyPreset) -> Unit) {
    IcodeCard(
        modifier = Modifier.fillMaxWidth().semantics { selected = isSelected },
        elevated = isSelected,
        borderColor = if (isSelected) IcodeColors.Accent else IcodeColors.Outline,
        padding = PaddingValues(vertical = IcodeSpacing.Space2, horizontal = IcodeSpacing.Space1),
        onClick = { onPreset(preset) },
    ) {
        Text(
            preset.label,
            style = IcodeType.Caption.copy(
                color = if (isSelected) IcodeColors.Accent else IcodeColors.TextSecondary,
                fontWeight = FontWeight.SemiBold,
            ),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun TierLegend() {
    val legend = buildAnnotatedString {
        withStyle(SpanStyle(color = IcodeColors.TextSecondary, fontWeight = FontWeight.SemiBold)) { append("Free") }
        append(" silent · ")
        withStyle(SpanStyle(color = IcodeColors.Green, fontWeight = FontWeight.SemiBold)) { append("Notify") }
        append(" narrated · ")
        withStyle(SpanStyle(color = IcodeColors.Amber, fontWeight = FontWeight.SemiBold)) { append("Confirm") }
        append(" asks · ")
        withStyle(SpanStyle(color = IcodeColors.Error, fontWeight = FontWeight.SemiBold)) { append("Never") }
        append(" blocked")
    }
    Text(legend, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted))
}

@Composable
private fun PolicyCategoryRow(
    category: PhonePolicyCategory,
    tier: ControlTier,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onTier: (ControlTier) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpand)
                .padding(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space2),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
        ) {
            Box(
                Modifier.size(IcodeSizes.BadgeSm).background(IcodeColors.SurfaceElevated, IcodeShapes.Small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(categoryIcon(category), contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
            }
            Column(Modifier.weight(1f)) {
                Text(category.label, style = IcodeType.Body.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(category.description, style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IcodeCard(
                shape = IcodeShapes.Small,
                elevated = true,
                borderColor = tierBorder(tier),
                padding = PaddingValues(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space1),
                onClick = { onTier(PhonePolicyPresets.nextTier(tier)) },
            ) {
                Text(tier.label, style = IcodeType.MonoSmall.copy(color = tierColor(tier), fontWeight = FontWeight.SemiBold), maxLines = 1)
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                Modifier.fillMaxWidth().padding(start = IcodeSpacing.Space3, end = IcodeSpacing.Space3, bottom = IcodeSpacing.Space3),
                verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                    ControlTier.entries.forEach { option ->
                        val active = option == tier
                        IcodeCard(
                            modifier = Modifier.weight(1f).semantics { selected = active },
                            shape = IcodeShapes.Chip,
                            elevated = active,
                            borderColor = if (active) tierBorder(option) else IcodeColors.Outline,
                            padding = PaddingValues(vertical = IcodeSpacing.Space1),
                            onClick = { onTier(option) },
                        ) {
                            Text(
                                option.label,
                                style = IcodeType.Caption.copy(
                                    color = if (active) tierColor(option) else IcodeColors.TextSecondary,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                Text(tier.summary, style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary))
            }
        }
    }
}
