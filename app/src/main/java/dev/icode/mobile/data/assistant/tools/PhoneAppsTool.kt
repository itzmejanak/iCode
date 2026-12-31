package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.PackageCatalogQuery
import dev.icode.mobile.domain.phone.PackageOpAction
import org.json.JSONObject

/** The apps on the phone: which there are, and what is done with one (docs/phone-control-engine.md, 6). [reads] alone where nothing may be changed. */
internal class PhoneAppsTool(
    private val phone: PhoneControl,
    private val internal: PhoneInternalTools,
    private val screens: PhoneScreens,
    private val reads: Boolean = false,
) : AssistantTool {
    private val list = internal.packagesTool
    private val ops = PhonePackageOpsTool(phone, internal)

    override val name = "phone_apps"
    override val description = if (reads) list.description else {
        "The apps on this phone. list (default): finds them by name or package, with version, state and launcher activity, and says when it may not see all. " +
            "inspect, verify_state: one app's state. app_info: opens its page in Settings. install (an APK file), uninstall, force_stop (needs Shizuku): the user is asked each time, and Android asks too."
    }
    override val parameters = if (reads) list.parameters else listOf(
        AssistantParameter("action", "What to do (default list)", AssistantParameterType.Choice(listOf(LIST) + PackageOpAction.entries.map { it.id }), required = false),
    ) + (list.parameters + ops.parameters.filter { it.name != "action" }).distinctBy { it.name }
    override val kind = if (reads) AssistantToolKind.Read else AssistantToolKind.Change
    override val buildsOn = if (reads) null else ON_THE_PHONE

    /** Looking them up changes nothing, so it is not asked about. */
    override fun kindOf(arguments: JSONObject): AssistantToolKind = if (lists(arguments)) AssistantToolKind.Read else kind

    override val reading: AssistantTool get() = if (reads) this else PhoneAppsTool(phone, internal, screens, reads = true)

    override fun summary(arguments: JSONObject): String = if (lists(arguments)) list.summary(arguments) else ops.summary(arguments)

    override fun detail(arguments: JSONObject): String = if (lists(arguments)) summary(arguments) else ops.detail(arguments)

    override suspend fun run(arguments: JSONObject): String {
        if (lists(arguments)) return internal.narrateAndAudit(name, arguments, summary(arguments)) { phone.packages(query(arguments)).format() }
        if (reads) throw AssistantToolException("Only looking up apps is possible in this mode")
        val done = ops.run(name, arguments)
        val action = PackageOpAction.fromId(arguments.optString("action"))
        val shows = action == PackageOpAction.AppInfo || action?.isDestructiveOrMutating == true
        return if (shows && phone.on) "$done\n\n${screens.read()}" else done
    }

    private fun lists(arguments: JSONObject): Boolean = arguments.textOrNull("action")?.trim()?.lowercase().let { it == null || it == LIST }

    companion object {
        private const val LIST = "list"

        fun query(arguments: JSONObject) = PackageCatalogQuery(
            query = arguments.textOrNull("query"),
            packageName = arguments.textOrNull("package_name"),
            includeNonLauncher = arguments.optBoolean("include_non_launcher", true),
            includeSystem = arguments.optBoolean("include_system", false),
            useShizuku = arguments.optBoolean("use_shizuku", false),
            forceRefresh = arguments.optBoolean("force_refresh", false),
            limit = if (arguments.has("limit")) arguments.optInt("limit", PackageCatalogQuery.DEFAULT_LIMIT) else PackageCatalogQuery.DEFAULT_LIMIT,
        )
    }
}
