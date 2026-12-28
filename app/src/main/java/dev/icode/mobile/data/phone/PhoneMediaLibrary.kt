package dev.icode.mobile.data.phone

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.MediaActionKind
import dev.icode.mobile.domain.phone.MediaItemEntry
import dev.icode.mobile.domain.phone.MediaKind
import dev.icode.mobile.domain.phone.MediaQueryResult
import dev.icode.mobile.domain.phone.MediaRequest
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneMediaRules
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import dev.icode.mobile.ui.phone.PhoneDocumentPickActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Scoped MediaStore + Storage Access Framework owner backing `phone_media`.
 * Uses API-appropriate media permissions and persisted SAF document grants; never adds unrestricted storage.
 */
internal class PhoneMediaLibrary(context: Context) {
    private val app = context.applicationContext

    suspend fun execute(request: MediaRequest): MediaQueryResult = when (request.action) {
        MediaActionKind.Status -> status()
        MediaActionKind.QueryMedia -> withContext(Dispatchers.IO) { queryMedia(request) }
        MediaActionKind.QueryDocuments -> withContext(Dispatchers.IO) { queryDocuments(request) }
        MediaActionKind.Metadata -> withContext(Dispatchers.IO) { metadata(request) }
        MediaActionKind.PickDocument -> pickDocument(request)
        MediaActionKind.RequestMediaPermission -> requestPermission(request.kind)
    }

    private fun status(): MediaQueryResult {
        val visual = visualScope(MediaKind.Image)
        val video = visualScope(MediaKind.Video)
        val audio = hasPermission(audioPerm())
        val persisted = app.contentResolver.persistedUriPermissions.count { it.isReadPermission }
        return MediaQueryResult(
            summary = "Media permissions: images=$visual, video=$video, audio=${if (audio) "full" else "denied"}, persisted_saf_docs=$persisted",
            permissionScope = if (visual == "full" || video == "full" || audio) "full" else if (visual == "partial_visual") "partial_visual" else if (persisted > 0) "saf_persisted" else "denied",
        )
    }

    private fun queryMedia(request: MediaRequest): MediaQueryResult {
        val kinds = if (request.kind == MediaKind.All) listOf(MediaKind.Image, MediaKind.Video, MediaKind.Audio) else listOf(request.kind)
        val items = mutableListOf<MediaItemEntry>()
        val deniedKinds = mutableListOf<String>()
        var partial = false

        kinds.forEach { kind ->
            val scope = visualScope(kind)
            when (scope) {
                "denied" -> deniedKinds += kind.id
                "partial_visual" -> { partial = true; items += queryStore(kind, request.limit * 2) }
                else -> items += queryStore(kind, request.limit * 2)
            }
        }
        if (items.isEmpty() && deniedKinds.size == kinds.size) {
            throw PhoneControlException(
                PhoneStepOutcome.Error(
                    code = PhoneErrorCode.PERMISSION_DENIED,
                    message = "Missing Android media permission for ${deniedKinds.joinToString(", ")}",
                    layer = ControlLayer.Internal,
                    recovery = "Call phone_media with action=request_media_permission and kind=${request.kind.id}",
                ),
            )
        }
        val filtered = PhoneMediaRules.filterAndSort(items, request)
        val scope = when {
            partial -> "partial_visual"
            deniedKinds.isNotEmpty() -> "partial"
            else -> "full"
        }
        val note = if (deniedKinds.isNotEmpty()) "Denied kinds skipped: ${deniedKinds.joinToString(", ")}" else null
        return MediaQueryResult("Found ${filtered.size} media item(s)", scope, filtered, note)
    }

    private fun queryDocuments(request: MediaRequest): MediaQueryResult {
        val items = mutableListOf<MediaItemEntry>()
        app.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.forEach { perm ->
            querySingleMetadata(perm.uri, source = "saf_persisted")?.let { items += it }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val cols = arrayOf(
                    MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.MIME_TYPE,
                    MediaStore.Downloads.SIZE, MediaStore.Downloads.DATE_MODIFIED, MediaStore.Downloads.RELATIVE_PATH,
                )
                app.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cols, null, null, "${MediaStore.Downloads.DATE_MODIFIED} DESC")
                    ?.use { c ->
                        while (c.moveToNext() && items.size < MAX_SCAN) {
                            val id = c.getLong(0)
                            items += MediaItemEntry(
                                uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id).toString(),
                                displayName = c.getString(1).orEmpty(),
                                mimeType = c.getString(2).orEmpty().ifBlank { "application/octet-stream" },
                                sizeBytes = c.getLong(3),
                                dateModifiedSec = c.getLong(4),
                                relativePath = c.getString(5),
                                source = "mediastore_downloads",
                            )
                        }
                    }
            }
        }
        val filtered = PhoneMediaRules.filterAndSort(items, request)
        val scope = if (app.contentResolver.persistedUriPermissions.any { it.isReadPermission }) "saf_persisted" else "scoped_downloads"
        val note = if (filtered.isEmpty()) "No permitted documents found. Call phone_media with action=pick_document to let the user grant a document via SAF." else null
        return MediaQueryResult("Found ${filtered.size} document(s)", scope, filtered, note)
    }

    private fun metadata(request: MediaRequest): MediaQueryResult {
        if (!PhoneMediaRules.isSafeContentUri(request.uri)) {
            fail(PhoneErrorCode.UNSUPPORTED_TYPE, "Provide a content:// URI for metadata inspection")
        }
        val uri = Uri.parse(request.uri!!.trim())
        val entry = querySingleMetadata(uri, source = "content_uri")
            ?: fail(PhoneErrorCode.NOT_FOUND, "Document or media item not accessible at that URI")
        return MediaQueryResult("Metadata for ${entry.displayName}", "content_uri", listOf(entry))
    }

    private suspend fun pickDocument(request: MediaRequest): MediaQueryResult {
        val uri = PhoneDocumentPickActivity.pickDocument(app, request.mimeType ?: "*/*")
            ?: fail(PhoneErrorCode.USER_INTERRUPTED, "User cancelled document selection")
        val entry = withContext(Dispatchers.IO) { querySingleMetadata(uri, source = "saf_persisted") }
            ?: MediaItemEntry(uri.toString(), uri.lastPathSegment.orEmpty(), app.contentResolver.getType(uri) ?: "application/octet-stream", source = "saf_persisted")
        return MediaQueryResult("Selected document ${entry.displayName}", "saf_persisted", listOf(entry))
    }

    private suspend fun requestPermission(kind: MediaKind): MediaQueryResult {
        val perms = requiredPermissions(kind).distinct().toTypedArray()
        val results = PhoneDocumentPickActivity.requestPermissions(app, perms)
        val granted = results.filterValues { it }.keys
        val scope = visualScope(kind)
        return MediaQueryResult(
            summary = if (granted.isNotEmpty()) "Granted: ${granted.joinToString(", ")}" else "Media permission denied by user",
            permissionScope = scope,
        )
    }

    private fun queryStore(kind: MediaKind, cap: Int): List<MediaItemEntry> {
        val uri = when (kind) {
            MediaKind.Image -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            MediaKind.Video -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            MediaKind.Audio -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            MediaKind.All -> return emptyList()
        }
        val cols = buildList {
            add(MediaStore.MediaColumns._ID); add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE); add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED); add(MediaStore.MediaColumns.RELATIVE_PATH)
            if (kind == MediaKind.Image || kind == MediaKind.Video) { add(MediaStore.MediaColumns.WIDTH); add(MediaStore.MediaColumns.HEIGHT) }
            if (kind == MediaKind.Video || kind == MediaKind.Audio) add(MediaStore.MediaColumns.DURATION)
        }.toTypedArray()
        val out = mutableListOf<MediaItemEntry>()
        runCatching {
            app.contentResolver.query(uri, cols, null, null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c ->
                while (c.moveToNext() && out.size < cap.coerceAtMost(MAX_SCAN)) {
                    val id = c.getLong(0)
                    val w = if (kind == MediaKind.Image || kind == MediaKind.Video) c.getInt(6) else 0
                    val h = if (kind == MediaKind.Image || kind == MediaKind.Video) c.getInt(7) else 0
                    val dur = when (kind) { MediaKind.Video -> c.getLong(8); MediaKind.Audio -> c.getLong(6); else -> 0L }
                    out += MediaItemEntry(
                        uri = ContentUris.withAppendedId(uri, id).toString(),
                        displayName = c.getString(1).orEmpty(),
                        mimeType = c.getString(2).orEmpty().ifBlank { "${kind.id}/*" },
                        sizeBytes = c.getLong(3),
                        dateModifiedSec = c.getLong(4),
                        relativePath = c.getString(5),
                        width = w, height = h, durationMs = dur,
                        source = "mediastore_${kind.id}",
                    )
                }
            }
        }
        return out
    }

    private fun querySingleMetadata(uri: Uri, source: String): MediaItemEntry? = runCatching {
        val mime = app.contentResolver.getType(uri) ?: "application/octet-stream"
        val cols = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        app.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return null
            val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
            val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            MediaItemEntry(
                uri = uri.toString(),
                displayName = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else uri.lastPathSegment.orEmpty(),
                mimeType = mime,
                sizeBytes = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L,
                dateModifiedSec = if (modIdx >= 0 && !c.isNull(modIdx)) c.getLong(modIdx) / 1000L else 0L,
                source = source,
            )
        }
    }.getOrNull()

    private fun visualScope(kind: MediaKind): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return if (hasPermission(Manifest.permission.READ_EXTERNAL_STORAGE)) "full" else "denied"
        return when (kind) {
            MediaKind.Image -> if (hasPermission(Manifest.permission.READ_MEDIA_IMAGES)) "full" else if (hasVisualSelected()) "partial_visual" else "denied"
            MediaKind.Video -> if (hasPermission(Manifest.permission.READ_MEDIA_VIDEO)) "full" else if (hasVisualSelected()) "partial_visual" else "denied"
            MediaKind.Audio -> if (hasPermission(Manifest.permission.READ_MEDIA_AUDIO)) "full" else "denied"
            MediaKind.All -> if (hasPermission(Manifest.permission.READ_MEDIA_IMAGES) || hasPermission(Manifest.permission.READ_MEDIA_VIDEO) || hasPermission(Manifest.permission.READ_MEDIA_AUDIO)) "full" else if (hasVisualSelected()) "partial_visual" else "denied"
        }
    }

    private fun hasVisualSelected(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && hasPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    private fun audioPerm(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    private fun hasPermission(perm: String): Boolean = ContextCompat.checkSelfPermission(app, perm) == PackageManager.PERMISSION_GRANTED

    private fun requiredPermissions(kind: MediaKind): List<String> =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        else when (kind) {
            MediaKind.Image -> listOf(Manifest.permission.READ_MEDIA_IMAGES)
            MediaKind.Video -> listOf(Manifest.permission.READ_MEDIA_VIDEO)
            MediaKind.Audio -> listOf(Manifest.permission.READ_MEDIA_AUDIO)
            MediaKind.All -> listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        }

    private fun fail(code: PhoneErrorCode, message: String): Nothing =
        throw PhoneControlException(PhoneStepOutcome.Error(code, message, ControlLayer.Internal))

    private companion object {
        const val MAX_SCAN = 200
    }
}
