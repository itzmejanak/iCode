package dev.icode.mobile.domain.phone

/** Execution layer for an assistant phone-control operation (#81, #82). */
enum class ControlLayer(val id: String, val label: String) {
    Internal("internal", "Internal"),
    Ui("ui", "UI"),
    Cooperative("cooperative", "Cooperative"),
}

/** How an operation identifies its target entity. */
enum class AddressingClass(val id: String) {
    CanonicalId("canonical_id"),
    IntentSpec("intent_spec"),
    SystemState("system_state"),
    ScreenElement("screen_element"),
    VisualPoint("visual_point"),
    Hybrid("hybrid"),
}

/** Closed-loop proof required before an operation may report success. */
enum class VerificationClass(val id: String, val label: String) {
    ReadBack("read_back", "Read-back check"),
    ForegroundMatch("foreground_match", "Foreground match"),
    ScreenDelta("screen_delta", "Resulting screen"),
    DualLayer("dual_layer", "Internal + UI verified"),
    None("none", "Read-only"),
}

/** User-visible permission tier enforced uniformly for native assistant and all coding agents (#82). */
enum class ControlTier(val id: String, val label: String, val summary: String) {
    Free("free", "Free", "Runs silently without prompting"),
    Notify("notify", "Notify", "Runs with live narration and audit"),
    Confirm("confirm", "Confirm", "Asks you before running"),
    Never("never", "Never", "Blocked for the assistant"),
    ;

    companion object {
        fun fromId(id: String): ControlTier? = entries.firstOrNull { it.id == id.trim().lowercase() }
    }
}

/** Honest availability state declared in [PhoneCapabilityMatrix]. */
enum class CapabilityStatus(val id: String, val label: String) {
    Ready("ready", "Ready"),
    RequiresService("requires_service", "Requires Phone Control"),
    RequiresGrant("requires_grant", "Requires Android grant"),
    DeferredP1("deferred_p1", "Deferred (P1)"),
    DeferredP2("deferred_p2", "Deferred (P2)"),
}

/** Shared policy categories persisted in [dev.icode.mobile.domain.AgentPolicy.phoneTiers]. */
enum class PhonePolicyCategory(
    val id: String,
    val label: String,
    val description: String,
    val layer: ControlLayer,
    val defaultTier: ControlTier,
    val sensitiveRead: Boolean = false,
) {
    ForegroundQuery("foreground_query", "Foreground & snapshot state", "Which app and window are currently in front", ControlLayer.Internal, ControlTier.Free),
    PackageCatalog("package_catalog", "Installed app catalog", "List, search, and inspect installed apps", ControlLayer.Internal, ControlTier.Notify, sensitiveRead = true),
    AppLaunch("app_launch", "App & component launch", "Open apps by package, component, or label", ControlLayer.Internal, ControlTier.Notify),
    IntentLaunch("intent_launch", "Intent & share launch", "Deep links, share intents, calendar, map, and SMS intents", ControlLayer.Internal, ControlTier.Confirm),
    ClipboardRead("clipboard_read", "Clipboard read", "Read text or data copied to the clipboard", ControlLayer.Internal, ControlTier.Confirm, sensitiveRead = true),
    ClipboardWrite("clipboard_write", "Clipboard write & clear", "Write, clear, or restore clipboard content", ControlLayer.Internal, ControlTier.Notify),
    DeviceSettings("device_settings", "Device state & settings", "Read battery, display, audio; adjust volume, brightness, rotation", ControlLayer.Internal, ControlTier.Notify),
    Notifications("notifications", "Notifications", "List, dismiss, or reply to active notifications (requires access)", ControlLayer.Internal, ControlTier.Confirm, sensitiveRead = true),
    MediaFiles("media_files", "Media & documents", "Query scoped MediaStore media and SAF documents", ControlLayer.Internal, ControlTier.Notify, sensitiveRead = true),
    PackageManagement("package_management", "Package management", "Inspect, open App info, install, uninstall, or force-stop apps", ControlLayer.Internal, ControlTier.Confirm),
    UiObservation("ui_observation", "Screen reading", "Read visible screen elements and snapshots", ControlLayer.Ui, ControlTier.Free),
    UiInteraction("ui_interaction", "Screen interaction", "Tap, type, fill forms, scroll, drag, and press keys", ControlLayer.Ui, ControlTier.Notify),
    ;

    companion object {
        fun fromId(id: String): PhonePolicyCategory? = entries.firstOrNull { it.id == id.trim().lowercase() }

        fun defaults(): Map<PhonePolicyCategory, ControlTier> = entries.associateWith { it.defaultTier }

        fun parseTiers(raw: String): Map<PhonePolicyCategory, ControlTier> {
            val out = defaults().toMutableMap()
            raw.split(',').forEach { entry ->
                val idx = entry.indexOf('=')
                if (idx <= 0) return@forEach
                val category = fromId(entry.substring(0, idx)) ?: return@forEach
                val tier = ControlTier.fromId(entry.substring(idx + 1)) ?: return@forEach
                out[category] = tier
            }
            return out
        }

        fun encodeTiers(tiers: Map<PhonePolicyCategory, ControlTier>): String =
            entries.joinToString(",") { category -> "${category.id}=${(tiers[category] ?: category.defaultTier).id}" }
    }
}

/** Expected execution cost recorded in the capability matrix so routing is measurable. */
data class OperationCost(val agentObservations: Int, val roundTrips: Int)

/** Authoritative metadata entry for one phone-control capability or deferred primitive (#81, #82). */
data class PhoneCapabilitySpec(
    val id: String,
    val toolName: String?,
    val title: String,
    val layer: ControlLayer,
    val addressing: AddressingClass,
    val cost: OperationCost,
    val verification: VerificationClass,
    val policyCategory: PhonePolicyCategory,
    val preconditions: List<String>,
    val status: CapabilityStatus,
) {
    val implemented: Boolean get() = status == CapabilityStatus.Ready || status == CapabilityStatus.RequiresService
}

/** Single authoritative registry of Internal, UI, Cooperative, and deferred phone-control capabilities. */
object PhoneCapabilityMatrix {
    val entries: List<PhoneCapabilitySpec> = listOf(
        // Internal P0-F / P0
        spec("phone_capabilities", "phone_capabilities", "Capability matrix & audit", ControlLayer.Internal, AddressingClass.SystemState, 0, 1, VerificationClass.None, PhonePolicyCategory.ForegroundQuery, emptyList(), CapabilityStatus.Ready),
        spec("phone_foreground", "phone_foreground", "Foreground & snapshot observer", ControlLayer.Internal, AddressingClass.SystemState, 0, 1, VerificationClass.None, PhonePolicyCategory.ForegroundQuery, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_packages", "phone_packages", "Installed package catalog", ControlLayer.Internal, AddressingClass.CanonicalId, 0, 1, VerificationClass.None, PhonePolicyCategory.PackageCatalog, listOf("Android 11+ <queries> visibility"), CapabilityStatus.Ready),
        spec("phone_launch", "phone_launch", "Typed launch & intent resolve", ControlLayer.Internal, AddressingClass.IntentSpec, 0, 1, VerificationClass.ForegroundMatch, PhonePolicyCategory.AppLaunch, listOf("Exported component or allowed intent"), CapabilityStatus.Ready),
        spec("phone_launch_intent", "phone_launch", "Launch typed intent or share", ControlLayer.Internal, AddressingClass.IntentSpec, 0, 1, VerificationClass.ForegroundMatch, PhonePolicyCategory.IntentLaunch, listOf("Exported intent handler"), CapabilityStatus.Ready),
        spec("phone_launch_resolve", "phone_launch", "Resolve intent handlers (read-only)", ControlLayer.Internal, AddressingClass.IntentSpec, 0, 1, VerificationClass.None, PhonePolicyCategory.ForegroundQuery, emptyList(), CapabilityStatus.Ready),
        spec("phone_open_app", "phone_open_app", "Open app (alias)", ControlLayer.Internal, AddressingClass.CanonicalId, 0, 1, VerificationClass.ForegroundMatch, PhonePolicyCategory.AppLaunch, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_open", "phone_open", "Open link (alias)", ControlLayer.Internal, AddressingClass.IntentSpec, 0, 1, VerificationClass.ForegroundMatch, PhonePolicyCategory.IntentLaunch, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_open_settings", "phone_open", "Open Settings page (alias)", ControlLayer.Internal, AddressingClass.CanonicalId, 0, 1, VerificationClass.ForegroundMatch, PhonePolicyCategory.AppLaunch, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_clipboard_get", "phone_clipboard", "Clipboard read", ControlLayer.Internal, AddressingClass.SystemState, 0, 1, VerificationClass.ReadBack, PhonePolicyCategory.ClipboardRead, listOf("Foreground focus (Android 10+)"), CapabilityStatus.Ready),
        spec("phone_clipboard_set", "phone_clipboard", "Clipboard write", ControlLayer.Internal, AddressingClass.SystemState, 0, 1, VerificationClass.ReadBack, PhonePolicyCategory.ClipboardWrite, emptyList(), CapabilityStatus.Ready),
        spec("phone_clipboard_clear", "phone_clipboard", "Clipboard clear / undo", ControlLayer.Internal, AddressingClass.SystemState, 0, 1, VerificationClass.ReadBack, PhonePolicyCategory.ClipboardWrite, emptyList(), CapabilityStatus.Ready),
        // UI P0
        spec("phone_screen", "phone_screen", "Read screen tree", ControlLayer.Ui, AddressingClass.ScreenElement, 1, 1, VerificationClass.None, PhonePolicyCategory.UiObservation, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_look", "phone_look", "Visual screenshot (Set-of-Mark)", ControlLayer.Ui, AddressingClass.VisualPoint, 1, 1, VerificationClass.None, PhonePolicyCategory.UiObservation, listOf("Phone Control service", "Vision model"), CapabilityStatus.RequiresService),
        spec("phone_tap", "phone_tap", "Tap / hold / double-tap", ControlLayer.Ui, AddressingClass.ScreenElement, 1, 1, VerificationClass.ScreenDelta, PhonePolicyCategory.UiInteraction, listOf("Phone Control service", "Fresh snapshot"), CapabilityStatus.RequiresService),
        spec("phone_type", "phone_type", "Type into field or terminal", ControlLayer.Ui, AddressingClass.ScreenElement, 1, 1, VerificationClass.ScreenDelta, PhonePolicyCategory.UiInteraction, listOf("Phone Control service", "Fresh snapshot"), CapabilityStatus.RequiresService),
        spec("phone_fill", "phone_fill", "Batch form fill", ControlLayer.Ui, AddressingClass.ScreenElement, 1, 1, VerificationClass.ScreenDelta, PhonePolicyCategory.UiInteraction, listOf("Phone Control service", "Fresh snapshot"), CapabilityStatus.RequiresService),
        spec("phone_actions", "phone_actions", "Guarded action sequence", ControlLayer.Ui, AddressingClass.ScreenElement, 1, 1, VerificationClass.ScreenDelta, PhonePolicyCategory.UiInteraction, listOf("Phone Control service", "Fresh snapshot"), CapabilityStatus.RequiresService),
        spec("phone_scroll", "phone_scroll", "Scroll element or screen", ControlLayer.Ui, AddressingClass.ScreenElement, 1, 1, VerificationClass.ScreenDelta, PhonePolicyCategory.UiInteraction, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_drag", "phone_drag", "Drag or adjust slider", ControlLayer.Ui, AddressingClass.VisualPoint, 1, 1, VerificationClass.ScreenDelta, PhonePolicyCategory.UiInteraction, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_pinch", "phone_pinch", "Pinch zoom", ControlLayer.Ui, AddressingClass.VisualPoint, 1, 1, VerificationClass.ScreenDelta, PhonePolicyCategory.UiInteraction, listOf("Phone Control service", "Vision model"), CapabilityStatus.RequiresService),
        spec("phone_key", "phone_key", "Press system or editor key", ControlLayer.Ui, AddressingClass.SystemState, 1, 1, VerificationClass.ScreenDelta, PhonePolicyCategory.UiInteraction, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_wait", "phone_wait", "Wait for settle", ControlLayer.Ui, AddressingClass.SystemState, 1, 1, VerificationClass.None, PhonePolicyCategory.UiObservation, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_hand_over", "phone_hand_over", "Hand sensitive step to user", ControlLayer.Ui, AddressingClass.SystemState, 0, 1, VerificationClass.None, PhonePolicyCategory.UiObservation, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        spec("phone_done", "phone_done", "Finish phone turn", ControlLayer.Ui, AddressingClass.SystemState, 0, 1, VerificationClass.None, PhonePolicyCategory.UiObservation, listOf("Phone Control service"), CapabilityStatus.RequiresService),
        // Cooperative P0
        spec("duplicate_identity_probe", "phone_launch", "Read-only duplicate app probe", ControlLayer.Cooperative, AddressingClass.Hybrid, 1, 2, VerificationClass.DualLayer, PhonePolicyCategory.AppLaunch, listOf("Package catalog", "Foreground observer"), CapabilityStatus.RequiresService),
        spec("cross_app_clipboard_transfer", "phone_clipboard", "Cross-app copy & paste flow", ControlLayer.Cooperative, AddressingClass.Hybrid, 1, 3, VerificationClass.DualLayer, PhonePolicyCategory.ClipboardWrite, listOf("Phone Control service", "Clipboard policy"), CapabilityStatus.RequiresService),
        spec("build_install_launch_verify", "phone_launch", "Build, install, launch & verify", ControlLayer.Cooperative, AddressingClass.Hybrid, 1, 3, VerificationClass.DualLayer, PhonePolicyCategory.AppLaunch, listOf("Terminal", "System installer confirmation"), CapabilityStatus.RequiresService),
        spec("file_share_transfer", "phone_launch", "Share generated file via content URI", ControlLayer.Cooperative, AddressingClass.Hybrid, 0, 2, VerificationClass.DualLayer, PhonePolicyCategory.IntentLaunch, listOf("FileProvider URI grant"), CapabilityStatus.Ready),
        // System P1 / P2 capabilities implemented with explicit Android permissions & confirmation (#81)
        spec("settings_device_state", "phone_settings", "Settings & device state read/write", ControlLayer.Internal, AddressingClass.SystemState, 0, 1, VerificationClass.ReadBack, PhonePolicyCategory.DeviceSettings, listOf("WRITE_SETTINGS for brightness/rotation"), CapabilityStatus.Ready),
        spec("notifications_access", "phone_notifications", "Active notifications list, dismiss & action", ControlLayer.Internal, AddressingClass.SystemState, 0, 1, VerificationClass.ReadBack, PhonePolicyCategory.Notifications, listOf("Notification access grant"), CapabilityStatus.Ready),
        spec("media_file_query", "phone_media", "Scoped media & SAF document query", ControlLayer.Internal, AddressingClass.CanonicalId, 0, 1, VerificationClass.None, PhonePolicyCategory.MediaFiles, listOf("Scoped media permission or SAF grant"), CapabilityStatus.Ready),
        spec("package_management_ops", "phone_package_ops", "Inspect, App info, install, uninstall & force-stop", ControlLayer.Internal, AddressingClass.CanonicalId, 0, 1, VerificationClass.ReadBack, PhonePolicyCategory.PackageManagement, listOf("System confirmation / Shizuku for force-stop"), CapabilityStatus.Ready),
    )

    private val byIdMap = entries.associateBy { it.id }

    fun byId(id: String): PhoneCapabilitySpec? = byIdMap[id]

    fun forTool(toolName: String, action: String? = null, hasIntent: Boolean = false, resolveOnly: Boolean = false): PhoneCapabilitySpec? = when (toolName) {
        "phone_clipboard" -> when (action?.trim()?.lowercase()) {
            "get", "read" -> byIdMap["phone_clipboard_get"]
            "clear", "undo", "restore" -> byIdMap["phone_clipboard_clear"]
            else -> byIdMap["phone_clipboard_set"]
        }
        "phone_launch" -> if (resolveOnly) byIdMap["phone_launch_resolve"] else if (hasIntent) byIdMap["phone_launch_intent"] else byIdMap["phone_launch"]
        "phone_open" -> if (hasIntent && !resolveOnly) byIdMap["phone_open"] else byIdMap["phone_open_settings"]
        "phone_settings" -> byIdMap["settings_device_state"]
        "phone_notifications" -> byIdMap["notifications_access"]
        "phone_media" -> byIdMap["media_file_query"]
        "phone_package_ops" -> byIdMap["package_management_ops"]
        else -> byIdMap[toolName] ?: entries.firstOrNull { it.toolName == toolName }
    }

    fun policyCategoryForTool(
        toolName: String,
        action: String? = null,
        hasIntent: Boolean = false,
        resolveOnly: Boolean = false,
    ): PhonePolicyCategory? = forTool(toolName, action, hasIntent, resolveOnly)?.policyCategory

    fun formatMatrix(
        tiers: Map<PhonePolicyCategory, ControlTier>,
        serviceOn: Boolean,
        shizukuReady: Boolean,
        categoryFilter: String? = null,
        ownPackage: String = "",
    ): String = buildString {
        val ownSuffix = if (ownPackage.isNotBlank()) ", own_package=$ownPackage" else ""
        appendLine("Phone control status: service=${if (serviceOn) "on" else "off"}, shizuku=${if (shizukuReady) "ready" else "unavailable"}$ownSuffix")
        appendLine("Policy tiers:")
        PhonePolicyCategory.entries.forEach { cat ->
            val tier = tiers[cat] ?: cat.defaultTier
            appendLine("- ${cat.id}: ${tier.id} (${cat.layer.label}) — ${cat.label}")
        }
        appendLine("Capabilities:")
        val filtered = categoryFilter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        entries
            .filter { filtered == null || it.layer.id == filtered || it.policyCategory.id == filtered || it.id.contains(filtered) }
            .forEach { item ->
                val tier = (tiers[item.policyCategory] ?: item.policyCategory.defaultTier).id
                val tool = item.toolName ?: "none"
                val pre = item.preconditions.joinToString("; ").ifEmpty { "none" }
                appendLine(
                    "- ${item.id} [${item.layer.label} · ${item.status.label}] tool=$tool tier=$tier " +
                        "verify=${item.verification.id} obs=${item.cost.agentObservations} pre=$pre",
                )
            }
    }.trimEnd()

    private fun spec(
        id: String,
        toolName: String?,
        title: String,
        layer: ControlLayer,
        addressing: AddressingClass,
        observations: Int,
        roundTrips: Int,
        verification: VerificationClass,
        policyCategory: PhonePolicyCategory,
        preconditions: List<String>,
        status: CapabilityStatus,
    ) = PhoneCapabilitySpec(
        id = id,
        toolName = toolName,
        title = title,
        layer = layer,
        addressing = addressing,
        cost = OperationCost(observations, roundTrips),
        verification = verification,
        policyCategory = policyCategory,
        preconditions = preconditions,
        status = status,
    )
}
