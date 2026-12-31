package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantPermissionNeededException
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.SystemPermission
import java.io.File
import java.io.IOException
import org.json.JSONObject

/**
 * Where a turn works, and the runtime its tools reach (docs/runtime-and-terminal.md): its chat's
 * workspace, or for a chat in none, `$HOME`, where a login starts (docs/design-and-navigation.md). A path the
 * model writes is a path in the runtime — absolute as written, `~` as root's home, relative from
 * [root] — and names the file the runtime would, its links followed as PRoot follows them
 * ([GuestPaths]). Phone storage is in the runtime too, read with All Files Access.
 */
internal class AssistantWorkspace(
    /** The chat's workspace, by its location in iCode's storage; null for a chat in none. */
    workspace: File?,
    private val paths: GuestPaths,
    /** All Files Access, as Android answers it now: phone storage is read with it. */
    private val storageAccess: () -> Boolean = { true },
) {
    val workspace: File? = workspace?.canonicalFile

    /** Where its tools start and a relative path starts: the workspace's top, or `$HOME` in none. */
    val root: File = this.workspace ?: paths.hostOf(RuntimeLayout.GUEST_HOME).canonicalFile

    /** [root]'s path in the runtime — `/workspace/<name>`, or `/root`: the path the model is told. */
    val guestPath: String = requireNotNull(paths.guestOf(this.root.path)) { "${this.root} is not in the runtime" }

    /** "app"; "~" in no workspace. */
    val name: String get() = AssistantPlace.name(place)

    /** What the processes it starts belong to: the workspace's location; null in none. */
    val place: String? get() = workspace?.path

    /** [path] as the model wrote it, as the file on the phone it names; it need not exist. */
    fun resolve(path: String): File {
        val written = path.trim().ifEmpty { "." }
        val guest = when {
            written.startsWith('/') -> written
            written == "~" || written.startsWith("~/") -> RuntimeLayout.GUEST_HOME + written.removePrefix("~")
            else -> "$guestPath/$written"
        }
        val file = try {
            paths.hostOf(guest)
        } catch (failure: IOException) {
            throw AssistantToolException(failure.message ?: "$written cannot be followed")
        }
        if (paths.inShared(file) && !storageAccess()) throw AssistantPermissionNeededException(SystemPermission.Storage, NO_STORAGE_ACCESS)
        return file
    }

    /** What has to be asked before [written] can be read: phone storage without All Files Access only looks empty. */
    fun storageNeed(written: List<String>): AssistantPermissionNeededException? =
        written.firstNotNullOfOrNull { runCatching { resolve(it.trim()) }.exceptionOrNull() as? AssistantPermissionNeededException }

    /** [file]'s path from the workspace's top, `src/App.kt` or `.`; null when it is not in this workspace, or there is none. */
    fun relative(file: File): String? = workspace?.let { WorkspacePaths.relative(file.path, it.path)?.ifEmpty { "." } }

    /** [file]'s path in the runtime. */
    fun guestOf(file: File): String = paths.guestOf(file.path) ?: file.path

    /** [file] as the model is told it, and can write it back: from the workspace's top inside it, its runtime path elsewhere. */
    fun shown(file: File): String = relative(file) ?: guestOf(file)

    /** What [path], as the model wrote it, reaches ([AssistantTool.reach]): [root] when absent. */
    fun reach(path: String?): List<File> = listOfNotNull(runCatching { resolve(path ?: ".") }.getOrNull())

    /**
     * The runtime paths of [files] outside this workspace (docs/assistant-and-mcp.md). In
     * no workspace there is no boundary to cross: the mode alone decides (docs/design-and-navigation.md).
     */
    fun outside(files: List<File>): List<String> =
        if (workspace == null) emptyList() else files.filter { relative(it) == null }.map(::guestOf).distinct()

    /** The folder "Allow in this chat" opens for [path], a runtime path outside the workspace. */
    fun rootOf(path: String): String? = AssistantPermissions.rootOf(
        path,
        isFolder = { runCatching { paths.hostOf(it).isDirectory }.getOrDefault(false) },
        isRepository = { runCatching { File(paths.hostOf(it), ".git").exists() }.getOrDefault(false) },
    )

    /** [path], resolved, as a file that exists and is not a folder; said as the system says it when it is not. */
    fun existingFile(path: String): File = resolve(path).also { file ->
        when {
            !file.exists() -> throw AssistantToolException("${path.trim()} does not exist")
            file.isDirectory -> throw AssistantToolException("${path.trim()} is a folder")
            !file.canRead() -> throw AssistantToolException("${path.trim()}: Permission denied")
        }
    }

    /** [path], resolved, as a folder that exists; said as the system says it when it is not. */
    fun existingFolder(path: String): File = resolve(path).also { folder ->
        when {
            !folder.exists() -> throw AssistantToolException("${path.trim()} does not exist")
            !folder.isDirectory -> throw AssistantToolException("${path.trim()} is not a folder")
            !folder.canRead() -> throw AssistantToolException("${path.trim()}: Permission denied")
        }
    }

    companion object {
        /** Reason shown when phone storage needs All Files Access; [AssistantGate] asks in-place (#73). */
        const val NO_STORAGE_ACCESS = "All Files Access is needed to read or edit files on phone storage."
    }
}

/** A required text argument; the model is told which one it left out. */
internal fun JSONObject.text(name: String): String {
    if (!has(name) || isNull(name)) throw AssistantToolException("Missing the “$name” argument")
    return optString(name)
}

/** An optional text argument; null when absent or blank. */
internal fun JSONObject.textOrNull(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

internal fun JSONObject.intOr(name: String, default: Int): Int =
    if (!has(name) || isNull(name)) default else optInt(name, default)

internal fun JSONObject.flag(name: String): Boolean = has(name) && !isNull(name) && optBoolean(name, false)

/**
 * [text] kept within [limit] characters for the model: its start and its end, which is where a
 * build's or a test run's verdict is, with what was left out said between them.
 */
internal fun bounded(text: String, limit: Int): String {
    if (text.length <= limit) return text
    val head = text.take(limit / 2)
    val tail = text.takeLast(limit / 2)
    return "$head\n… (${text.length - head.length - tail.length} characters not shown) …\n$tail"
}
