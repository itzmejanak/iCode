package dev.icode.mobile.domain

/**
 * A permission iCode asks Android for. None is needed for a workspace: they live in iCode's own
 * storage (docs/workspaces-and-files.md).
 */
enum class SystemPermission(val label: String) {
    /** Running terminal sessions are listed in the notification drawer. Onboarding offers it once. */
    Notifications("Notifications"),

    /** Battery optimisation leaves running sessions alone. Onboarding offers it once. */
    Battery("Background runs"),

    /**
     * All Files Access: phone storage, the file explorer's Shared place (docs/workspaces-and-files.md).
     * The first start offers it once. Each feature also asks when it is needed and missing.
     */
    Storage("All Files Access"),

    /**
     * Install unknown apps: Build & Run installs the app it built (docs/runtime-and-terminal.md).
     * Asked where it is needed, each time it is needed and missing; never in onboarding.
     */
    InstallApps("Install apps"),

    /**
     * Microphone: voice input, Live Voice, and speech tests (docs/voice-and-phone-control.md).
     * Asked at the point of need from any surface, never in onboarding.
     */
    Microphone("Microphone"),
}

/**
 * What Android allows iCode right now.
 *
 * Read from the system each time it may have changed, never stored: the user
 * can change any of it in Android's settings while iCode is away.
 */
data class SystemAccess(
    val notifications: Boolean,
    val unrestrictedBattery: Boolean,
    val storage: Boolean = false,
    val installApps: Boolean = false,
    val microphone: Boolean = false,
    /** Onboarding's permissions it has already offered; each is offered once. */
    val offered: Set<SystemPermission> = emptySet(),
) {
    fun granted(permission: SystemPermission): Boolean = when (permission) {
        SystemPermission.Notifications -> notifications
        SystemPermission.Battery -> unrestrictedBattery
        SystemPermission.Storage -> storage
        SystemPermission.InstallApps -> installApps
        SystemPermission.Microphone -> microphone
    }

    /**
     * What onboarding still has to ask, in order. Every permission is
     * optional, so a refusal is final: each is asked once, and Terminal
     * Settings is the way back.
     */
    val onboardingSteps: List<SystemPermission>
        get() = ONBOARDING.filter { permission -> !granted(permission) && permission !in offered }

    private companion object {
        /** InstallApps and Microphone are asked where needed, never in onboarding. */
        val ONBOARDING = listOf(SystemPermission.Storage, SystemPermission.Notifications, SystemPermission.Battery)
    }
}
