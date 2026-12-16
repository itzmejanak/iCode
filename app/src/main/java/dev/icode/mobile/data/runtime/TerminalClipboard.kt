package dev.icode.mobile.data.runtime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.termux.terminal.TerminalSession
import dev.icode.mobile.data.log.BackendLog
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bridges Android clipboard and rich-content paste (text, images, files, URIs) into a terminal
 * session (#57). Plain text pastes synchronously; image/file URIs are opened immediately while
 * temporary URI grants are active, copied into the Linux runtime's `/tmp/icode-paste/` off the
 * main thread, and pasted as clean guest paths through `TerminalEmulator.paste`.
 */
internal object TerminalClipboard {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sequence = AtomicInteger(0)

    /** Pastes the current system clipboard into [session]. */
    fun pasteFromClipboard(context: Context, session: TerminalSession?, onPasted: () -> Unit = {}): Boolean {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return false
        return pasteClip(context, clip, session, onPasted)
    }

    /** Pastes [clip] (from ClipboardManager, Gboard `commitContent`, or drag-and-drop) into [session]. */
    fun pasteClip(
        context: Context,
        clip: ClipData?,
        session: TerminalSession?,
        onPasted: () -> Unit = {},
    ): Boolean {
        if (clip == null || clip.itemCount == 0 || session == null) return false
        val appContext = context.applicationContext
        val pending = ArrayList<PendingItem>(clip.itemCount)
        var hasStagedSource = false

        for (index in 0 until clip.itemCount) {
            val item = clip.getItemAt(index)
            val uri = item.uri
            val rawText = item.text?.toString()
            val mime = if (uri != null) resolveMimeType(appContext, clip.description, uri) else null
            if (uri != null && shouldStageAsFile(mime, uri.scheme, rawText)) {
                val opened = openUriSource(appContext, uri, mime)
                if (opened != null) {
                    pending += PendingItem.Source(opened)
                    hasStagedSource = true
                    continue
                }
            }
            val text = runCatching { item.coerceToText(appContext)?.toString() }.getOrNull()
            if (!text.isNullOrEmpty()) pending += PendingItem.Text(text)
        }

        if (pending.isEmpty()) return false
        if (!hasStagedSource) {
            val joined = pending.filterIsInstance<PendingItem.Text>().joinToString("\n") { it.value }
            if (joined.isEmpty()) return false
            session.emulator?.paste(joined)
            onPasted()
            return true
        }

        val (hostDir, guestPrefix) = pasteDirectory(appContext)
        scope.launch {
            val parts = ArrayList<String>(pending.size)
            try {
                hostDir.mkdirs()
                for (entry in pending) {
                    when (entry) {
                        is PendingItem.Text -> parts += entry.value
                        is PendingItem.Source -> {
                            val fileName = nextFileName(entry.source.extension)
                            val target = File(hostDir, fileName)
                            val ok = entry.source.use { src -> stageStream(src.stream, target, MAX_PASTE_BYTES) }
                            if (ok) parts += if (guestPrefix.endsWith('/')) "$guestPrefix$fileName" else "$guestPrefix/$fileName"
                        }
                    }
                }
                pruneOldFiles(hostDir, MAX_STAGED_FILES)
            } catch (error: Exception) {
                BackendLog.w(LOG_TAG, "Terminal paste staging failed: ${error.message ?: error.javaClass.simpleName}")
                pending.filterIsInstance<PendingItem.Source>().forEach { runCatching { it.source.close() } }
            }
            val payload = parts.joinToString(" ")
            if (payload.isEmpty()) return@launch
            withContext(Dispatchers.Main) {
                session.emulator?.paste(payload)
                onPasted()
            }
        }
        return true
    }

    private fun pasteDirectory(context: Context): Pair<File, String> {
        val rootfs = RuntimeLayout(context).rootfs
        return if (rootfs.isDirectory) {
            File(rootfs, GUEST_PASTE_DIR.removePrefix("/")) to GUEST_PASTE_DIR
        } else {
            val fallback = File(context.cacheDir, "icode-paste")
            fallback to fallback.absolutePath
        }
    }

    private fun openUriSource(context: Context, uri: Uri, mime: String?): OpenedSource? {
        val displayName = queryDisplayName(context, uri)
        val ext = extensionFor(mime, displayName, uri.lastPathSegment)
        if (uri.scheme == "file") {
            val file = uri.path?.let(::File)?.takeIf { it.isFile && it.canRead() } ?: return null
            val stream = runCatching { FileInputStream(file) }.getOrNull() ?: return null
            return OpenedSource(stream, ext, stream)
        }
        val afd = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r") }.getOrNull()
        if (afd != null) {
            val stream = runCatching { afd.createInputStream() }.getOrNull()
            if (stream != null) return OpenedSource(stream, ext, Closeable { runCatching { stream.close() }; runCatching { afd.close() } })
            runCatching { afd.close() }
        }
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull() ?: return null
        return OpenedSource(stream, ext, stream)
    }

    private fun resolveMimeType(context: Context, description: ClipDescription?, uri: Uri): String? {
        runCatching { context.contentResolver.getType(uri) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        if (description != null) {
            for (i in 0 until description.mimeTypeCount) {
                val type = description.getMimeType(i)
                if (type.startsWith("image/") || (type != ClipDescription.MIMETYPE_TEXT_PLAIN && type != ClipDescription.MIMETYPE_TEXT_HTML && type != ClipDescription.MIMETYPE_TEXT_URILIST && type != "*/*")) {
                    return type
                }
            }
        }
        val ext = MimeTypeMap.getFileExtensionFromUrl(uri.toString()).lowercase()
        return ext.takeIf { it.isNotEmpty() }?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme != "content") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun nextFileName(extension: String): String =
        "paste-${System.currentTimeMillis()}-${sequence.incrementAndGet()}.$extension"

    /** Decides whether a clip item with [uri] should be staged as a guest file instead of coerced as text. */
    internal fun shouldStageAsFile(mime: String?, scheme: String?, text: String?): Boolean {
        val normalizedScheme = scheme?.lowercase()
        if (normalizedScheme != "content" && normalizedScheme != "file") return false
        val normalizedMime = mime?.lowercase()
        if (normalizedMime != null && normalizedMime.startsWith("image/")) return true
        if (normalizedMime != null && !normalizedMime.startsWith("text/")) return true
        return text.isNullOrBlank()
    }

    /** Picks a safe lowercase ASCII extension for a staged clipboard file. */
    internal fun extensionFor(mime: String?, displayName: String?, lastSegment: String?): String {
        val m = mime?.lowercase()?.substringBefore(';')?.trim()
        MIME_EXTENSIONS[m]?.let { return it }
        if (!m.isNullOrEmpty()) {
            MimeTypeMap.getSingleton()?.getExtensionFromMimeType(m)?.lowercase()?.takeIf(::isSafeExt)?.let { return it }
        }
        listOfNotNull(displayName, lastSegment).forEach { name ->
            val ext = name.substringAfterLast('.', "").lowercase()
            if (isSafeExt(ext)) return ext
        }
        return if (m?.startsWith("image/") == true) "png" else "bin"
    }

    /** Copies [input] into [target] up to [maxBytes], removing any partial file on overflow or failure. */
    internal fun stageStream(input: InputStream, target: File, maxBytes: Long): Boolean {
        return runCatching {
            var written = 0L
            val buffer = ByteArray(COPY_BUFFER)
            target.outputStream().use { out ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    written += read
                    if (written > maxBytes) {
                        out.close()
                        target.delete()
                        return false
                    }
                    out.write(buffer, 0, read)
                }
            }
            if (written == 0L) {
                target.delete()
                false
            } else {
                true
            }
        }.getOrElse {
            target.delete()
            false
        }
    }

    /** Keeps at most [keepCount] newest files in [dir], deleting older staged pastes. */
    internal fun pruneOldFiles(dir: File, keepCount: Int) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= keepCount) return
        files.sortedByDescending { it.lastModified() }.drop(keepCount).forEach { runCatching { it.delete() } }
    }

    private fun isSafeExt(ext: String): Boolean = ext.length in 1..8 && ext.all { it in 'a'..'z' || it in '0'..'9' }

    private sealed interface PendingItem {
        data class Text(val value: String) : PendingItem
        data class Source(val source: OpenedSource) : PendingItem
    }

    private class OpenedSource(val stream: InputStream, val extension: String, private val resource: Closeable) : Closeable {
        override fun close() = resource.close()
    }

    internal const val GUEST_PASTE_DIR = "/tmp/icode-paste"
    private const val LOG_TAG = "terminal/clipboard"
    private const val COPY_BUFFER = 16_384
    private const val MAX_PASTE_BYTES = 52_428_800L
    private const val MAX_STAGED_FILES = 20

    private val MIME_EXTENSIONS = mapOf(
        "image/png" to "png",
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/heic" to "heic",
        "image/heif" to "heif",
        "image/bmp" to "bmp",
        "image/svg+xml" to "svg",
        "application/pdf" to "pdf",
    )
}
