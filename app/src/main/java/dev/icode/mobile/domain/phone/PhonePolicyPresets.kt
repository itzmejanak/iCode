package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AgentPolicy

/** Domain groups for presenting all [PhonePolicyCategory] entries without per-row layer tags. */
enum class PhonePolicyGroup(
    val label: String,
    val categories: List<PhonePolicyCategory>,
) {
    Screen(
        label = "Screen",
        categories = listOf(
            PhonePolicyCategory.UiObservation,
            PhonePolicyCategory.UiInteraction,
        ),
    ),
    AppsAndSystem(
        label = "Apps & System",
        categories = listOf(
            PhonePolicyCategory.ForegroundQuery,
            PhonePolicyCategory.AppLaunch,
            PhonePolicyCategory.IntentLaunch,
            PhonePolicyCategory.DeviceSettings,
            PhonePolicyCategory.PackageCatalog,
            PhonePolicyCategory.PackageManagement,
        ),
    ),
    PrivacyAndData(
        label = "Privacy & Data",
        categories = listOf(
            PhonePolicyCategory.ClipboardRead,
            PhonePolicyCategory.ClipboardWrite,
            PhonePolicyCategory.Notifications,
            PhonePolicyCategory.MediaFiles,
        ),
    ),
}

/** One-tap policy presets covering every [PhonePolicyCategory] deterministically. */
enum class PhonePolicyPreset(
    val id: String,
    val label: String,
    val tiers: Map<PhonePolicyCategory, ControlTier>,
) {
    Strict(
        id = "strict",
        label = "Strict",
        tiers = mapOf(
            PhonePolicyCategory.ForegroundQuery to ControlTier.Notify,
            PhonePolicyCategory.UiObservation to ControlTier.Notify,
            PhonePolicyCategory.PackageManagement to ControlTier.Never,
            PhonePolicyCategory.UiInteraction to ControlTier.Confirm,
            PhonePolicyCategory.AppLaunch to ControlTier.Confirm,
            PhonePolicyCategory.IntentLaunch to ControlTier.Confirm,
            PhonePolicyCategory.DeviceSettings to ControlTier.Confirm,
            PhonePolicyCategory.PackageCatalog to ControlTier.Confirm,
            PhonePolicyCategory.ClipboardRead to ControlTier.Confirm,
            PhonePolicyCategory.ClipboardWrite to ControlTier.Confirm,
            PhonePolicyCategory.Notifications to ControlTier.Confirm,
            PhonePolicyCategory.MediaFiles to ControlTier.Confirm,
        ),
    ),
    Balanced(
        id = "balanced",
        label = "Balanced",
        tiers = PhonePolicyCategory.defaults(),
    ),
    Autonomous(
        id = "autonomous",
        label = "Autonomous",
        tiers = mapOf(
            PhonePolicyCategory.UiObservation to ControlTier.Free,
            PhonePolicyCategory.UiInteraction to ControlTier.Free,
            PhonePolicyCategory.ForegroundQuery to ControlTier.Free,
            PhonePolicyCategory.AppLaunch to ControlTier.Free,
            PhonePolicyCategory.DeviceSettings to ControlTier.Free,
            PhonePolicyCategory.PackageCatalog to ControlTier.Free,
            PhonePolicyCategory.ClipboardWrite to ControlTier.Free,
            PhonePolicyCategory.MediaFiles to ControlTier.Free,
            PhonePolicyCategory.IntentLaunch to ControlTier.Notify,
            PhonePolicyCategory.Notifications to ControlTier.Notify,
            PhonePolicyCategory.PackageManagement to ControlTier.Notify,
            PhonePolicyCategory.ClipboardRead to ControlTier.Confirm,
        ),
    ),
}

/** Shared preset matching, tier cycling, and live summary formatting for Control Policy UI. */
object PhonePolicyPresets {
    fun activePreset(policy: AgentPolicy): PhonePolicyPreset? = PhonePolicyPreset.entries.firstOrNull { preset ->
        PhonePolicyCategory.entries.all { category ->
            policy.tierFor(category) == (preset.tiers[category] ?: category.defaultTier)
        }
    }

    fun isDefault(policy: AgentPolicy): Boolean = activePreset(policy) == PhonePolicyPreset.Balanced

    fun nextTier(current: ControlTier): ControlTier = when (current) {
        ControlTier.Free -> ControlTier.Notify
        ControlTier.Notify -> ControlTier.Confirm
        ControlTier.Confirm -> ControlTier.Never
        ControlTier.Never -> ControlTier.Free
    }

    fun summary(policy: AgentPolicy): String {
        val prefix = activePreset(policy)?.label ?: "Custom"
        var confirm = 0
        var never = 0
        var free = 0
        PhonePolicyCategory.entries.forEach { category ->
            when (policy.tierFor(category)) {
                ControlTier.Confirm -> confirm++
                ControlTier.Never -> never++
                ControlTier.Free -> free++
                ControlTier.Notify -> Unit
            }
        }
        val parts = mutableListOf(prefix)
        if (confirm > 0) parts += "$confirm confirm"
        if (never > 0) parts += "$never blocked"
        if (confirm == 0 && never == 0) parts += "$free silent"
        return parts.joinToString(" · ")
    }
}
