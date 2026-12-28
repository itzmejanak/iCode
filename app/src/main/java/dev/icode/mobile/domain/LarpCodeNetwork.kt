package dev.icode.mobile.domain

/** App-scoped network route modes supported natively by LarpCode's `EgressService`. */
enum class LarpCodeEgressMode(
    val wireValue: String,
    val label: String,
    val description: String,
) {
    Direct(
        wireValue = "direct",
        label = "Direct",
        description = "Normal connection. No tunnel.",
    ),
    Warp(
        wireValue = "warp",
        label = "WARP",
        description = "Routes LarpCode through Cloudflare WARP. Other apps stay unaffected.",
    ),
    Tor(
        wireValue = "tor",
        label = "Tor",
        description = "Routes opencode.ai traffic through Tor. Other traffic stays direct.",
    );

    companion object {
        /** Primary routes exposed in iCode's mobile Network sheet; Tor remains parseable if enabled in browser. */
        val uiModes: List<LarpCodeEgressMode> = listOf(Direct, Warp)

        fun fromWire(value: String?): LarpCodeEgressMode =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) } ?: Direct
    }
}

/** Transport protocol options for LarpCode's app-scoped WARP tunnel. */
enum class LarpCodeWarpProtocol(
    val wireValue: String,
    val label: String,
    val description: String,
) {
    Masque(
        wireValue = "masque",
        label = "MASQUE",
        description = "HTTP/3 · default",
    ),
    WireGuard(
        wireValue = "wireguard",
        label = "WireGuard",
        description = "Userspace WireGuard",
    );

    companion object {
        fun fromWire(value: String?): LarpCodeWarpProtocol =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) } ?: Masque
    }
}

/** Installation status of one tunnel helper binary reported by LarpCode. */
data class LarpCodeDependency(
    val id: String,
    val name: String,
    val installed: Boolean,
    val source: String? = null,
    val reason: String? = null,
) {
    val stateLabel: String
        get() = when {
            installed && source == "path" -> "System"
            installed && source == "env" -> "Custom"
            installed && source == "bundled" -> "Bundled"
            installed -> "Installed"
            reason == "disabled" -> "Disabled"
            else -> "Missing"
        }
}

/** Live state snapshot returned by LarpCode's `/_larpcode/egress` endpoint. */
data class LarpCodeEgressState(
    val mode: LarpCodeEgressMode = LarpCodeEgressMode.Direct,
    val phase: String = "off",
    val step: String? = null,
    val error: String? = null,
    val exitIp: String? = null,
    val installingLabel: String? = null,
    val lastRotationSummary: String? = null,
) {
    val isReady: Boolean get() = phase == "ready" || phase == "active"
    val isTransitioning: Boolean get() = phase in TRANSITION_PHASES || !installingLabel.isNullOrBlank()
    val canStop: Boolean get() = phase == "ready" || phase == "active" || phase == "starting"

    private companion object {
        val TRANSITION_PHASES = setOf("starting", "rotating", "stopping")
    }
}

/** Persisted settings returned by LarpCode's `/_larpcode/settings` endpoint. */
data class LarpCodeNetworkSettings(
    val egress: LarpCodeEgressMode = LarpCodeEgressMode.Direct,
    val warpProtocol: LarpCodeWarpProtocol = LarpCodeWarpProtocol.Masque,
    val autoReset: Boolean = false,
    val autoRotate: Boolean = true,
    val autoRotateMaxPerHour: Int = 30,
    val resumeAfterRotation: Boolean = true,
    val egressIdentity: Boolean = false,
    val envLockedKeys: Set<String> = emptySet(),
) {
    /** Helper binary IDs required for the currently selected route and protocol. */
    fun requiredHelperIds(): Set<String> = when (egress) {
        LarpCodeEgressMode.Direct -> emptySet()
        LarpCodeEgressMode.Warp -> when (warpProtocol) {
            LarpCodeWarpProtocol.Masque -> setOf("usque")
            LarpCodeWarpProtocol.WireGuard -> setOf("wireproxy", "wgcf")
        }
        LarpCodeEgressMode.Tor -> setOf("tor")
    }
}

/** Aggregate UI state for LarpCode's Network & Routing settings sheet. */
data class LarpCodeNetworkState(
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val busyAction: String? = null,
    val settings: LarpCodeNetworkSettings = LarpCodeNetworkSettings(),
    val egressState: LarpCodeEgressState = LarpCodeEgressState(),
    val dependencies: List<LarpCodeDependency> = emptyList(),
    val missingDependencies: List<String> = emptyList(),
    val burnedCount: Int = 0,
    val statusMessage: String? = null,
    val error: String? = null,
) {
    val isTransitioning: Boolean get() = egressState.isTransitioning

    fun hasMissingRequiredHelpers(): Boolean {
        val required = settings.requiredHelperIds()
        if (required.isEmpty()) return false
        return required.any { id ->
            id in missingDependencies || dependencies.any { it.id == id && !it.installed }
        }
    }

    fun summaryLine(): String {
        if (!loaded) return if (loading) "Checking…" else "Direct or WARP"
        val mode = settings.egress
        if (mode == LarpCodeEgressMode.Direct) return "Direct"
        val phaseLabel = when {
            !egressState.installingLabel.isNullOrBlank() -> "Installing ${egressState.installingLabel}…"
            egressState.phase == "starting" -> "Connecting…"
            egressState.phase == "rotating" -> "Rotating…"
            egressState.phase == "stopping" -> "Stopping…"
            egressState.phase == "failed" -> "Failed"
            egressState.isReady -> "Connected"
            else -> "Off"
        }
        val ip = egressState.exitIp?.takeIf { it.isNotBlank() && egressState.isReady }
        return listOfNotNull(mode.label, phaseLabel, ip).joinToString(" · ")
    }

    /** Formats raw backend egress failures into concise, user-facing 1-line guidance. */
    fun humanError(): String? {
        val raw = error?.takeIf { it.isNotBlank() } ?: egressState.error?.takeIf { it.isNotBlank() } ?: return null
        val lower = raw.lowercase()
        return when {
            "trace probe timed out" in lower -> if (settings.warpProtocol == LarpCodeWarpProtocol.WireGuard) {
                "WireGuard timed out on this network. Try MASQUE or Direct."
            } else {
                "MASQUE timed out on this network. Try WireGuard or Direct."
            }
            "handshake did not complete" in lower -> "WireGuard UDP handshake timed out on this network. Try MASQUE or Direct."
            "error while loading shared libraries" in lower || "cannot open shared object" in lower ->
                "Tor is missing a required Linux library (libevent) in this runtime."
            else -> raw
                .substringBefore(": DEBUG:")
                .substringBefore(" DEBUG:")
                .replace(Regex("""/root/\S+"""), "")
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
                .trimEnd(':', ',')
                .take(MAX_ERROR_CHARS)
                .ifBlank { raw.take(MAX_ERROR_CHARS) }
        }
    }

    private companion object {
        const val MAX_ERROR_CHARS = 140
    }
}
