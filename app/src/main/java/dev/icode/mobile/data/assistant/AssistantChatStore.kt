package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.AssistantChatCodec.objects
import dev.icode.mobile.data.io.Sha256
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantSession
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Collections
import org.json.JSONArray
import org.json.JSONObject

/** One chat as kept: what was said, and the tokens its last request used (the context meter). */
internal data class AssistantChat(
    val messages: List<AssistantMessage> = emptyList(),
    val contextTokens: Long? = null,
    val contextUsageAgent: String? = null,
)

/**
 * Each workspace's chats, in iCode's storage: a folder per workspace named by the sha256 of its
 * location, and one for the chats in no workspace ([NO_WORKSPACE]), holding one file per chat
 * and `index.json`. Every file is written whole and renamed into place atomically; a long chat's older
 * messages are beside it ([AssistantOlderMessages]).
 */
internal class AssistantChatStore(private val folder: File) {
    /** The older messages of the chats last read or saved, by their file; null for a chat that has none. */
    private val older: MutableMap<String, OlderMessages?> = Collections.synchronizedMap(
        object : LinkedHashMap<String, OlderMessages?>(MAX_KNOWN + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, OlderMessages?>): Boolean = size > MAX_KNOWN
        },
    )

    /** [workspace]'s chats, newest first. */
    fun sessions(workspace: String?): List<AssistantSession> = listed(workspace)

    /** [session] of [workspace], every call answered; empty when it is not there or cannot be read. */
    fun load(workspace: String?, session: String): AssistantChat {
        val file = chatFile(workspace, session).takeIf { it.isFile } ?: return AssistantChat()
        val wsFolder = folderOf(workspace)
        return runCatching {
            val json = JSONObject(file.readText())
            val before = olderOf(workspace, session, json)
            AssistantChat(
                messages = AssistantRules.closed(before?.messages.orEmpty() + json.getJSONArray("messages").objects().map { AssistantChatCodec.decode(wsFolder, it) }),
                contextTokens = json.optLong("contextTokens", -1).takeIf { it >= 0 },
                contextUsageAgent = json.optString("contextUsageAgent").takeIf { it.isNotBlank() },
            )
        }.onFailure { warn("read a chat", it) }.getOrDefault(AssistantChat())
    }

    /** Saves [chat] as [session] of [workspace], updated at [now]: every message, each output bounded. Its title, once given, stays. */
    fun save(workspace: String?, session: String, chat: AssistantChat, now: Long) {
        val others = listed(workspace)
        val title = others.firstOrNull { it.id == session }?.title
            ?: AssistantRules.sessionTitle(chat.messages.firstNotNullOfOrNull { it as? AssistantMessage.User }?.let(::titled).orEmpty())
        writeChat(workspace, AssistantSession(session, title, now), chat, others.filter { it.id != session })
    }

    /** Renames [session] atomically in both `<id>.json` and `index.json`, preserving its timestamp. */
    fun rename(workspace: String?, session: String, newTitle: String): AssistantSession? {
        val clean = newTitle.trim().lineSequence().firstOrNull().orEmpty().trim()
        if (clean.isEmpty()) return null
        val boundedTitle = AssistantRules.sessionTitle(clean)
        val file = chatFile(workspace, session).takeIf { it.isFile } ?: return null
        return runCatching {
            val json = JSONObject(file.readText())
            json.put("title", boundedTitle)
            write(file, json.toString())
            val others = listed(workspace)
            val existing = others.firstOrNull { it.id == session }
            val updated = AssistantSession(session, boundedTitle, existing?.updatedAt ?: json.optLong("updatedAt", 0L))
            val nextList = others.map { if (it.id == session) updated else it }.let { list ->
                if (list.any { it.id == session }) list else listOf(updated) + list
            }.sortedByDescending { it.updatedAt }
            writeIndex(workspace, nextList)
            updated
        }.onFailure { warn("rename a chat", it) }.getOrNull()
    }

    /**
     * Deep-copies [sourceSession] (messages + kept attachments) into [newSession] updated at [now].
     * Returns the new session entry, or null if the source cannot be read.
     */
    fun duplicate(workspace: String?, sourceSession: String, newSession: String, now: Long): AssistantSession? {
        val sourceFile = chatFile(workspace, sourceSession).takeIf { it.isFile } ?: return null
        val loaded = load(workspace, sourceSession)
        if (loaded.messages.isEmpty()) return null
        return runCatching {
            val sourceDir = filesOf(workspace, sourceSession)
            val targetDir = filesOf(workspace, newSession)
            // Its attachments; its older messages are written anew, since they name the copied ones.
            sourceDir.listFiles { file -> !file.name.startsWith(AssistantOlderMessages.PREFIX) }?.forEach { it.copyTo(File(targetDir, it.name), overwrite = true) }
            val rewrittenMessages = loaded.messages.map { msg ->
                if (msg !is AssistantMessage.User || msg.attachments.isEmpty()) msg
                else msg.copy(
                    attachments = msg.attachments.map { att ->
                        val file = att.file ?: return@map att
                        val src = File(file)
                        val rel = runCatching { src.relativeTo(sourceDir).path }.getOrNull()
                        if (rel != null) att.copy(file = File(targetDir, rel).path) else att
                    },
                )
            }
            val others = listed(workspace)
            val sourceTitle = others.firstOrNull { it.id == sourceSession }?.title
                ?: runCatching { JSONObject(sourceFile.readText()).optString("title") }.getOrDefault("")
            val entry = AssistantSession(newSession, AssistantRules.duplicateTitle(sourceTitle), now)
            writeChat(workspace, entry, loaded.copy(messages = rewrittenMessages), others)
            entry
        }.onFailure { warn("duplicate a chat", it) }.getOrNull()
    }

    /** Keeps [bytes] — an image or a PDF sent with a message — in [session]'s folder, returning where. */
    fun keep(workspace: String?, session: String, bytes: ByteArray, extension: String): String {
        val folder = filesOf(workspace, session).apply { mkdirs() }
        val file = File(folder, Sha256.hex(bytes).take(NAME_LENGTH) + "." + extension)
        if (!file.isFile) write(file, bytes)
        return file.path
    }

    fun delete(workspace: String?, session: String) {
        chatFile(workspace, session).delete()
        filesOf(workspace, session).deleteRecursively()
        older -= chatFile(workspace, session).path
        writeIndex(workspace, listed(workspace).filter { it.id != session })
    }

    /** The workspace was renamed or moved: its chats go with it. */
    fun move(from: String, to: String) {
        val source = folderOf(from).takeIf { it.isDirectory } ?: return
        val target = folderOf(to)
        target.deleteRecursively()
        older.clear()
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** The workspace was deleted: its chats go with it. */
    fun forget(workspace: String) {
        folderOf(workspace).deleteRecursively()
        older.clear()
    }

    private fun writeChat(workspace: String?, entry: AssistantSession, chat: AssistantChat, others: List<AssistantSession>) {
        val wsFolder = folderOf(workspace)
        val file = chatFile(workspace, entry.id)
        val before = if (older.containsKey(file.path)) older[file.path] else file.takeIf { it.isFile }?.let { olderOf(workspace, entry.id, JSONObject(it.readText())) }
        val files = AssistantOlderMessages(filesOf(workspace, entry.id), wsFolder)
        val settled = files.settle(before, chat.messages)
        val newest = chat.messages.drop(settled?.messages?.size ?: 0)
        val json = JSONObject()
            .put("id", entry.id)
            .put("title", entry.title)
            .put("updatedAt", entry.updatedAt)
            .put("workspace", workspace)
            .put("messages", JSONArray().apply { newest.forEach { put(AssistantChatCodec.encode(wsFolder, it)) } })
        chat.contextTokens?.let { json.put("contextTokens", it) }
        chat.contextUsageAgent?.let { json.put("contextUsageAgent", it) }
        settled?.let { json.put("older", JSONObject().put("file", it.file).put("bytes", it.bytes)) }
        write(file, json.toString())
        older[file.path] = settled
        files.tidy(before, settled)
        writeIndex(workspace, listOf(entry) + others.filter { it.id != entry.id })
    }

    /** The older messages [chat], a chat's own file, counts on; kept in mind for its next save. */
    private fun olderOf(workspace: String?, session: String, chat: JSONObject): OlderMessages? {
        val found = chat.optJSONObject("older")?.let { AssistantOlderMessages(filesOf(workspace, session), folderOf(workspace)).read(it.getString("file"), it.getLong("bytes")) }
        if (found?.whole == false) BackendLog.w(TAG, "Some older messages of a chat could not be read")
        older[chatFile(workspace, session).path] = found
        return found
    }

    private fun titled(first: AssistantMessage.User): String = first.text.ifBlank { first.attachments.joinToString(", ") { it.name } }

    private fun listed(workspace: String?): List<AssistantSession> {
        val index = File(folderOf(workspace), INDEX).takeIf { it.isFile } ?: return rebuilt(workspace)
        return runCatching { JSONArray(index.readText()).objects().map(AssistantChatCodec::session) }
            .onFailure { warn("read a chat list", it) }
            .getOrElse { rebuilt(workspace) }
            .sortedByDescending { it.updatedAt }
    }

    private fun rebuilt(workspace: String?): List<AssistantSession> {
        val chats = folderOf(workspace).listFiles { file -> file.name.endsWith(".json") && file.name != INDEX }.orEmpty()
        val sessions = chats.mapNotNull { file ->
            runCatching { AssistantChatCodec.session(JSONObject(file.readText())) }.onFailure { warn("read a chat", it) }.getOrNull()
        }.sortedByDescending { it.updatedAt }
        if (sessions.isNotEmpty()) runCatching { writeIndex(workspace, sessions) }.onFailure { warn("save a chat list", it) }
        return sessions
    }

    private fun writeIndex(workspace: String?, sessions: List<AssistantSession>) {
        val json = JSONArray().apply {
            sessions.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("updatedAt", it.updatedAt)) }
        }
        write(File(folderOf(workspace), INDEX), json.toString())
    }

    private fun write(target: File, text: String) = write(target, text.toByteArray(Charsets.UTF_8))

    private fun write(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val temporary = File.createTempFile(".chat-", ".tmp", target.parentFile)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

    private fun folderOf(workspace: String?) = File(folder, workspace?.let(Sha256::hex) ?: NO_WORKSPACE)

    private fun filesOf(workspace: String?, session: String): File {
        require(SESSION_ID.matches(session)) { "Not a chat ID" }
        return File(folderOf(workspace), "$session.files")
    }

    private fun chatFile(workspace: String?, session: String): File {
        require(SESSION_ID.matches(session)) { "Not a chat ID" }
        return File(folderOf(workspace), "$session.json")
    }

    private fun warn(what: String, failure: Throwable) = BackendLog.w(TAG, "Unable to $what (${failure.javaClass.simpleName})")

    private companion object {
        const val TAG = "AssistantChatStore"
        const val INDEX = "index.json"
        const val MAX_KNOWN = 16
        const val NAME_LENGTH = 24
        val SESSION_ID = Regex("^[A-Za-z0-9-]{1,64}$")
        const val NO_WORKSPACE = "no-workspace"
    }
}
