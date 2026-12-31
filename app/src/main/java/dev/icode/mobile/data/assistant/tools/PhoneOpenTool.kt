package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantPlaceActor
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantElsewhere
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.LaunchExtraValue
import dev.icode.mobile.domain.phone.LaunchRequest
import dev.icode.mobile.domain.phone.PhoneLaunchRules
import org.json.JSONArray
import org.json.JSONObject

/** Goes straight to an app, a link, a page of Settings or an intent, and gives the screen it leads to (docs/phone-control-engine.md, 6). Works without phone control too, then without a screen. */
internal class PhoneOpenTool(
    private val phone: PhoneControl,
    private val internal: PhoneInternalTools,
    private val acting: PhoneActing,
) : AssistantTool, AssistantPlaceActor {
    override val name = "phone_open"
    override val description = "Opens an app, a link, a page of Settings, a file or an Android intent straight away, instead of tapping through the launcher, and returns the screen it leads to. " +
        "Of several apps with the same name none is guessed: they are listed, to be named by package."
    override val parameters = PhoneOpening.parameters + listOf(
        AssistantParameter("file", "A file to share, or with action=view to open, in another app", required = false),
        AssistantParameter("action", "An intent's action: view, send, insert, edit, dial, sendto, or its full name", required = false),
        AssistantParameter("mime_type", "The type of what the intent carries", required = false),
        AssistantParameter("categories", "The intent's categories, separated by commas", required = false),
        AssistantParameter("extras", "The intent's extras as a JSON object: {\"key\": value} or {\"key\": {\"type\": \"long\", \"value\": 1}}", required = false),
        AssistantParameter("chooser", "Let Android ask which app, where several can (default true for a link)", AssistantParameterType.Boolean, required = false),
        AssistantParameter("chooser_title", "What Android's question is headed", required = false),
        AssistantParameter("check", "Instead of opening it. handlers: tell which apps can. duplicates: tell which is which of the apps with this name", AssistantParameterType.Choice(listOf(PhoneOpening.HANDLERS, PhoneOpening.DUPLICATES)), required = false),
        PhoneBatchTools.finishParam,
    )
    override val kind = AssistantToolKind.Change
    override val buildsOn = ON_THE_PHONE

    override fun summary(arguments: JSONObject): String = PhoneSummaries.of(name, arguments, phone.latest)

    override fun place(arguments: JSONObject): AssistantElsewhere? = runCatching { PhoneOpening.place(PhoneOpening.request(arguments, phone), phone) }.getOrNull()

    override suspend fun run(arguments: JSONObject): String {
        val request = PhoneOpening.request(arguments, phone)
        if (request.resolveOnly || request.probeDuplicates || !phone.on) {
            return internal.narrateAndAudit(name, arguments, summary(arguments)) { phone.launch(request).format() }
        }
        return acting.run(name, arguments, summary(arguments), changes = false, pictured = { web -> web && request.dataUri != null }) { phone.arrive(request).format() }
    }
}

/** What there is to open, in the words of `phone_open` and of a step of `phone_act`. */
internal object PhoneOpening {
    const val HANDLERS = "handlers"
    const val DUPLICATES = "duplicates"

    val parameters = listOf(
        AssistantParameter("app", "An app by its name, its package (com.example.app) or one activity (com.example.app/.Main)", required = false),
        AssistantParameter("link", "A link: https, tel:, sms:, mailto:, geo:, market:…", required = false),
        AssistantParameter("settings", "A page of Settings by its name (Wi-Fi, Bluetooth, Display, Sound, Battery, Apps, Storage, Location, Notifications…); with app, that app's App info page", required = false),
    )

    fun request(arguments: JSONObject, phone: PhoneControl): LaunchRequest {
        val app = arguments.textOrNull("app")?.trim()
        val link = arguments.textOrNull("link")?.trim()
        val settings = arguments.textOrNull("settings")?.trim()
        val action = arguments.textOrNull("action")?.trim()
        val file = arguments.textOrNull("file")?.trim()
        val check = arguments.textOrNull("check")?.trim()?.lowercase()
        if (check != null && check != HANDLERS && check != DUPLICATES) throw AssistantToolException("check is $HANDLERS or $DUPLICATES")
        if (settings != null && (link != null || action != null || file != null)) throw AssistantToolException("Give settings, or a link, action or file, not both")
        if (app == null && link == null && settings == null && action == null && file == null) throw AssistantToolException("Say what to open: app, link, settings, file or action")
        val base = LaunchRequest(resolveOnly = check == HANDLERS, probeDuplicates = check == DUPLICATES)
        if (settings != null) return base.copy(settings = settings, settingsApp = app)
        val intent = link != null || action != null || file != null
        return base.named(app, phone).copy(
            action = action,
            categories = categories(arguments),
            dataUri = link,
            mimeType = arguments.textOrNull("mime_type"),
            filePath = file,
            extras = extras(arguments),
            useChooser = if (arguments.has("chooser") && !arguments.isNull("chooser")) arguments.flag("chooser") else intent && link != null && action == null,
            chooserTitle = arguments.textOrNull("chooser_title"),
        )
    }

    /**
     * An app's own name goes before what looks like a package: there are apps called "Booking.com". The one app
     * of that name is what the user is asked about ([place]), so it is that one which opens; a name of none or
     * of several stays a name, and the launcher says so.
     */
    private fun LaunchRequest.named(app: String?, phone: PhoneControl): LaunchRequest = when {
        app == null -> this
        '/' in app -> copy(component = app)
        probeDuplicates -> copy(label = app)
        else -> (phone.appNamed(app)?.second ?: app.takeIf(PACKAGE::matches))?.let { copy(packageName = it) } ?: copy(label = app)
    }

    fun categories(arguments: JSONObject): List<String> = when (val raw = arguments.opt("categories")) {
        is JSONArray -> (0 until raw.length()).mapNotNull { raw.optString(it).takeIf(String::isNotBlank) }
        is String -> raw.split(',').map(String::trim).filter(String::isNotEmpty)
        else -> emptyList()
    }

    fun extras(arguments: JSONObject): Map<String, LaunchExtraValue> {
        val given = arguments.optJSONObject("extras") ?: arguments.textOrNull("extras")?.let { raw ->
            runCatching { JSONObject(raw) }.getOrElse { throw AssistantToolException("extras must be valid JSON object") }
        }
        return PhoneLaunchRules.parseExtras(given)
    }

    /**
     * Where [request] leads, for the user to allow; null when it opens nothing, or an app that is not known, and for an app
     * that is only opened: the first act inside it asks, so one that comes with it ([actsThere]) does. In the order the launcher looks at it.
     */
    fun place(request: LaunchRequest, phone: PhoneControl, actsThere: Boolean = false): AssistantElsewhere? {
        if (request.resolveOnly || (request.onlyOpens && !actsThere)) return null
        val named = request.component?.let { PhoneLaunchRules.parseComponent(it, request.packageName)?.first } ?: request.packageName ?: request.label?.let(phone::appNamed)?.second
        val app = when {
            request.settings != null || request.settingsApp != null -> SETTINGS
            request.action != null || request.dataUri != null || request.filePath != null ->
                named ?: return AssistantElsewhere("Links", AssistantPermissions.appRoot("links"), AssistantElsewhere.Kind.App)
            else -> named
        } ?: return null
        return AssistantElsewhere(if (app == SETTINGS) "Settings" else phone.label(app), AssistantPermissions.appRoot(app), AssistantElsewhere.Kind.App)
    }

    private const val SETTINGS = "com.android.settings"
    private val PACKAGE = Regex("""[A-Za-z]\w*(\.[A-Za-z]\w*)+""")
}
