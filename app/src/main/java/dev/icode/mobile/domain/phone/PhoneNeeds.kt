package dev.icode.mobile.domain.phone

import org.json.JSONObject

/**
 * What one call of a phone tool needs to be allowed (docs/phone-control-engine.md, 6). It is worked out
 * here alone, from what the call will do, so neither a new name nor an argument the tool does not read
 * gets past a setting. A call with several steps needs what each of them needs: the strictest decides.
 */
data class PhoneNeeds(
    /** Empty for a phone tool nobody gave a group: it is refused. */
    val parts: List<PhoneCapabilitySpec>,
    /** An app comes, goes or is stopped: the user answers each time, whatever the setting. */
    val asksAlways: Boolean = false,
) {
    /** Why [tiers] do not let it run; null when they do. */
    fun refusal(tiers: Map<PhonePolicyCategory, ControlTier>): PhoneStepOutcome.Error? =
        if (parts.isEmpty()) {
            PhoneStepOutcome.Error(PhoneErrorCode.PERMISSION_DENIED, "This phone tool belongs to no group of Settings › Assistant › Phone Control, so it does not run", ControlLayer.Ui)
        } else {
            parts.firstOrNull { it.policyCategory.tierIn(tiers) == ControlTier.Never }?.policyCategory?.refused()
        }

    /** The user is asked before it runs, in every mode. */
    fun asks(tiers: Map<PhonePolicyCategory, ControlTier>): Boolean =
        asksAlways || parts.any { it.policyCategory.tierIn(tiers) == ControlTier.Confirm }

    companion object {
        /** What [tool] called with [arguments] needs; null when it is no phone tool. */
        fun of(tool: String, arguments: JSONObject): PhoneNeeds? = when (tool) {
            "phone_clipboard" -> one(
                when (ClipboardAction.fromId(arguments.word("action"))) {
                    ClipboardAction.Get -> "phone_clipboard_get"
                    ClipboardAction.Clear, ClipboardAction.Undo -> "phone_clipboard_clear"
                    ClipboardAction.Set, null -> "phone_clipboard_set"
                },
            )
            // In the order the launcher looks at them (PhoneIntentLauncher.launch).
            "phone_launch" -> one(
                when {
                    arguments.optBoolean("probe_duplicates") -> "phone_launch"
                    arguments.optBoolean("resolve_only") -> "phone_launch_resolve"
                    arguments.gives("settings", "settings_app") -> "phone_launch"
                    arguments.gives("action", "data_uri", "file_path") -> "phone_launch_intent"
                    else -> "phone_launch"
                },
            )
            "phone_open" -> one(
                when (arguments.word("check").lowercase()) {
                    "duplicates" -> "phone_launch"
                    "handlers" -> "phone_launch_resolve"
                    else -> if (arguments.gives("link", "action", "file")) "phone_launch_intent" else "phone_launch"
                },
            )
            "phone_see" -> one(when (arguments.word("show").lowercase()) { "app" -> "phone_foreground"; "picture" -> "phone_look"; else -> "phone_screen" })
            "phone_act" -> steps(arguments)
            "phone_packages" -> one("phone_packages")
            "phone_package_ops" -> packages(arguments, otherwise = "package_management_ops")
            "phone_apps" -> packages(arguments, otherwise = "phone_packages")
            else -> if (tool.startsWith(PHONE) && SERVER !in tool) PhoneNeeds(listOfNotNull(PhoneCapabilityMatrix.forTool(tool))) else null
        }

        private fun one(id: String) = PhoneNeeds(listOfNotNull(PhoneCapabilityMatrix.byId(id)))

        /** Steps on the screen, and what each of them opens. */
        private fun steps(arguments: JSONObject): PhoneNeeds {
            val steps = arguments.optJSONArray("steps")
            val opened = (0 until (steps?.length() ?: 0)).mapNotNull { steps?.optJSONObject(it) }
                .filter { it.word("act").equals("open", ignoreCase = true) }
                .flatMap { of("phone_open", it)?.parts.orEmpty() }
            return PhoneNeeds((one("phone_actions").parts + opened).distinct())
        }

        private fun packages(arguments: JSONObject, otherwise: String): PhoneNeeds {
            val action = PackageOpAction.fromId(arguments.word("action")) ?: return one(otherwise)
            return one("package_management_ops").copy(asksAlways = action.isDestructiveOrMutating)
        }

        private fun JSONObject.word(name: String): String = if (isNull(name)) "" else optString(name).trim()
        private fun JSONObject.gives(vararg names: String): Boolean = names.any { word(it).isNotEmpty() }

        private const val PHONE = "phone_"

        /** Only a server's tool has this in its name (`McpRules.toolName`): one called "phone" is not iCode's. */
        private const val SERVER = "__"
    }
}

private fun PhonePolicyCategory.tierIn(tiers: Map<PhonePolicyCategory, ControlTier>): ControlTier = tiers[this] ?: defaultTier

/** What the model is told of a group the user set to Never. */
internal fun PhonePolicyCategory.refused(): PhoneStepOutcome.Error = PhoneStepOutcome.Error(
    code = PhoneErrorCode.PERMISSION_DENIED,
    message = "$label is disabled (Never) in Settings › Assistant › Phone Control",
    layer = layer,
    recovery = "Ask the user to change the tier in Settings › Assistant › Phone Control",
)
