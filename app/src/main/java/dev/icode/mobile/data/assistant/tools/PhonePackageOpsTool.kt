package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.PackageOpAction
import dev.icode.mobile.domain.phone.PackageOpRequest
import org.json.JSONObject

/**
 * Legitimate Android package-management tool (`phone_package_ops`).
 * Install, uninstall, and force_stop ALWAYS force user confirmation via `AssistantGate`.
 */
internal class PhonePackageOpsTool(
    private val phone: PhoneControl,
    private val internal: PhoneInternalTools,
) : AssistantTool {
    override val name = AssistantToolName.PhonePackageOps.id
    override val description =
        "Inspects package install state/details, opens App info, verifies install/removal state, installs APKs via " +
            "system-confirmed PackageInstaller, opens system uninstall confirmation (ACTION_DELETE), or runs Shizuku-only " +
            "force_stop. Never promises silent install/uninstall; install, uninstall, and force_stop always ask confirmation."
    override val parameters = listOf(
        AssistantParameter("action", "Action: inspect, app_info, install, uninstall, verify_state, or force_stop", AssistantParameterType.Choice(listOf("inspect", "app_info", "install", "uninstall", "verify_state", "force_stop")), required = true),
        AssistantParameter("package_name", "Canonical Android package ID", AssistantParameterType.Text, required = false),
        AssistantParameter("apk_path", "Path to APK file for action=install", AssistantParameterType.Text, required = false),
        AssistantParameter("expected_installed", "Expected installed boolean for verify_state", AssistantParameterType.Boolean, required = false),
        AssistantParameter("expected_version_code", "Expected long version code for verify_state", AssistantParameterType.Integer, required = false),
        AssistantParameter("verify", "Verify post-operation state (default true)", AssistantParameterType.Boolean, required = false),
    )
    override val kind = AssistantToolKind.Change
    override val buildsOn = ON_THE_PHONE

    override fun summary(arguments: JSONObject): String {
        val pkg = arguments.textOrNull("package_name")?.let(phone::label) ?: arguments.textOrNull("apk_path")?.substringAfterLast('/') ?: "app"
        return when (PackageOpAction.fromId(arguments.optString("action"))) {
            PackageOpAction.Inspect -> "Inspect package $pkg"
            PackageOpAction.AppInfo -> "Open App info for $pkg"
            PackageOpAction.Install -> "Install $pkg"
            PackageOpAction.Uninstall -> "Remove $pkg"
            PackageOpAction.VerifyState -> "Verify state of $pkg"
            PackageOpAction.ForceStop -> "Force-stop $pkg"
            null -> "Package op $pkg"
        }
    }

    override fun detail(arguments: JSONObject): String =
        if (PackageOpAction.fromId(arguments.optString("action")) == PackageOpAction.Uninstall) "Its data on this phone goes too." else summary(arguments)

    override suspend fun run(arguments: JSONObject): String = run(name, arguments)

    /** As the call of [tool], by which it is allowed and noted. */
    suspend fun run(tool: String, arguments: JSONObject): String {
        val action = PackageOpAction.fromId(arguments.optString("action"))
            ?: throw AssistantToolException("action must be inspect, app_info, install, uninstall, verify_state, or force_stop")
        val services = phone.devices ?: throw AssistantToolException(phoneOffError(ControlLayer.Internal).format())
        val req = PackageOpRequest(
            action = action,
            packageName = arguments.textOrNull("package_name"),
            apkPath = arguments.textOrNull("apk_path"),
            expectedInstalled = if (arguments.has("expected_installed") && !arguments.isNull("expected_installed")) arguments.optBoolean("expected_installed") else null,
            expectedVersionCode = if (arguments.has("expected_version_code") && !arguments.isNull("expected_version_code")) arguments.optLong("expected_version_code") else null,
            verify = !arguments.has("verify") || arguments.optBoolean("verify", true),
        )
        return internal.narrateAndAudit(tool, arguments, summary(arguments)) { services.packageOp(req).format() }
    }
}
