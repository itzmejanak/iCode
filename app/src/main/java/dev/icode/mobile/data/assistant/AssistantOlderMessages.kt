package dev.icode.mobile.data.assistant

import dev.icode.mobile.domain.AssistantMessage
import java.io.File
import java.io.RandomAccessFile
import org.json.JSONObject

/**
 * A chat's older messages as its own file counts on them: the first [bytes] of [file], which hold [messages].
 * Not [whole] when some of it could not be read: that file is then left where it is.
 */
internal class OlderMessages(val file: String, val bytes: Long, val messages: List<AssistantMessage>, val whole: Boolean = true)

/**
 * Where a chat's older messages are, so that a save costs the same however long the chat is (docs/chat-memory.md):
 * a line each, in a file of the chat's [folder] that is only added to. The chat's own file names it and says how much
 * of it counts, and is written after it: a save cut off in between leaves the chat as it was.
 */
internal class AssistantOlderMessages(private val folder: File, private val workspaceFolder: File) {
    fun read(name: String, bytes: Long): OlderMessages {
        require(NAME.matches(name)) { "Not a file of older messages" }
        val content = runCatching {
            RandomAccessFile(File(folder, name), "r").use { file -> ByteArray(minOf(bytes, file.length()).toInt()).also(file::readFully) }
        }.getOrDefault(ByteArray(0))
        val lines = content.toString(Charsets.UTF_8).split('\n').filter(String::isNotBlank)
        val messages = lines.mapNotNull { line -> runCatching { AssistantChatCodec.decode(workspaceFolder, JSONObject(line)) }.getOrNull() }
        return OlderMessages(name, bytes, messages, whole = content.size.toLong() == bytes && messages.size == lines.size)
    }

    /**
     * What of [messages] counts as older now, written: nothing in a short chat, [before] while what is newer stays
     * within [MOST], and more of them past that. Where [before] itself was changed — a message deleted — it is
     * written anew, in a file of its own.
     */
    fun settle(before: OlderMessages?, messages: List<AssistantMessage>): OlderMessages? {
        val settled = before?.messages.orEmpty()
        val intact = before != null && before.whole && messages.size >= settled.size && messages.subList(0, settled.size) == settled
        val older = messages.subList(0, maxOf(0, messages.size - KEPT))
        return when {
            intact && messages.size - settled.size <= MOST -> before
            intact && before != null -> OlderMessages(before.file, written(before.file, before.bytes, older.drop(settled.size)), older.toList())
            messages.size <= MOST -> null
            else -> nextName().let { name -> OlderMessages(name, written(name, 0, older), older.toList()) }
        }
    }

    /** The chat's file names [now] by this time: [before] goes, unless it holds something that could not be read. */
    fun tidy(before: OlderMessages?, now: OlderMessages?) {
        if (before != null && before.whole && before.file != now?.file) File(folder, before.file).delete()
    }

    /** Adds [messages] to the first [from] bytes of [name]; returns where it ends. */
    private fun written(name: String, from: Long, messages: List<AssistantMessage>): Long {
        folder.mkdirs()
        val lines = buildString { messages.forEach { append(AssistantChatCodec.encode(workspaceFolder, it)).append('\n') } }.toByteArray(Charsets.UTF_8)
        RandomAccessFile(File(folder, name), "rw").use { file ->
            file.setLength(from)
            file.seek(from)
            file.write(lines)
            file.fd.sync()
        }
        return from + lines.size
    }

    private fun nextName(): String =
        "$PREFIX${(folder.list().orEmpty().mapNotNull { NAME.matchEntire(it)?.groupValues?.get(1)?.toInt() }.maxOrNull() ?: 0) + 1}.jsonl"

    companion object {
        /** The most messages a chat's own file holds, and how many stay in it when the others become older ones. */
        const val MOST = 400
        const val KEPT = 200
        const val PREFIX = "older-"
        private val NAME = Regex("""older-(\d{1,9})\.jsonl""")
    }
}
