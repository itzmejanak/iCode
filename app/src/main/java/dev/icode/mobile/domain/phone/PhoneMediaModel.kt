package dev.icode.mobile.domain.phone

/** Supported actions for `phone_media` (scoped MediaStore + SAF documents). */
enum class MediaActionKind(val id: String) {
    Status("status"),
    QueryMedia("query_media"),
    QueryDocuments("query_documents"),
    Metadata("metadata"),
    PickDocument("pick_document"),
    RequestMediaPermission("request_media_permission"),
    ;

    companion object {
        fun fromId(raw: String): MediaActionKind? = entries.firstOrNull { it.id == raw.trim().lowercase() }
    }
}

enum class MediaKind(val id: String) {
    Image("image"),
    Video("video"),
    Audio("audio"),
    All("all"),
    ;

    companion object {
        fun fromId(raw: String?): MediaKind = when (raw?.trim()?.lowercase()) {
            "image", "images", "photo", "photos" -> Image
            "video", "videos" -> Video
            "audio", "music", "sound" -> Audio
            else -> All
        }
    }
}

enum class MediaSort(val id: String) {
    Recent("recent"),
    Name("name"),
    Size("size"),
    ;

    companion object {
        fun fromId(raw: String?): MediaSort = entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: Recent
    }
}

/** Structured request backing `phone_media`. */
data class MediaRequest(
    val action: MediaActionKind,
    val kind: MediaKind = MediaKind.All,
    val query: String? = null,
    val mimeType: String? = null,
    val uri: String? = null,
    val sort: MediaSort = MediaSort.Recent,
    val limit: Int = DEFAULT_LIMIT,
) {
    companion object {
        const val DEFAULT_LIMIT = 30
        const val MAX_LIMIT = 100
    }
}

/** One permitted MediaStore or Storage Access Framework entry. */
data class MediaItemEntry(
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long = 0L,
    val dateModifiedSec: Long = 0L,
    val relativePath: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val source: String = "mediastore",
)

/** Result returned by `PhoneMediaLibrary.execute` with honest permission scope. */
data class MediaQueryResult(
    val summary: String,
    val permissionScope: String,
    val items: List<MediaItemEntry> = emptyList(),
    val note: String? = null,
) {
    fun format(): String = buildString {
        appendLine(summary)
        append("permission_scope: ").append(permissionScope)
        if (items.isNotEmpty()) {
            appendLine()
            append("items (${items.size}):")
            items.forEach { item ->
                appendLine()
                append("- ").append(item.displayName).append(" · ").append(item.mimeType)
                if (item.sizeBytes > 0L) append(" · ").append(item.sizeBytes).append(" B")
                if (item.width > 0 && item.height > 0) append(" · ").append(item.width).append('x').append(item.height)
                if (item.durationMs > 0L) append(" · ").append(item.durationMs).append(" ms")
                if (!item.relativePath.isNullOrBlank()) append(" · ").append(item.relativePath)
                append(" · source=").append(item.source)
                append(" · uri=").append(item.uri)
            }
        }
        if (!note.isNullOrBlank()) append("\nnote: ").append(note)
    }
}

/** Pure JVM filtering, sorting, and URI checks for `phone_media`. */
object PhoneMediaRules {
    fun filterAndSort(items: List<MediaItemEntry>, request: MediaRequest): List<MediaItemEntry> {
        val search = request.query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val mime = request.mimeType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val filtered = items.asSequence()
            .filter { search == null || it.displayName.lowercase().contains(search) || it.relativePath.orEmpty().lowercase().contains(search) }
            .filter { mime == null || mime == "*/*" || (if (mime.endsWith("/*")) it.mimeType.lowercase().startsWith(mime.dropLast(1)) else it.mimeType.equals(mime, ignoreCase = true)) }
            .toList()
        val sorted = when (request.sort) {
            MediaSort.Recent -> filtered.sortedByDescending { it.dateModifiedSec }
            MediaSort.Name -> filtered.sortedBy { it.displayName.lowercase() }
            MediaSort.Size -> filtered.sortedByDescending { it.sizeBytes }
        }
        return sorted.take(request.limit.coerceIn(1, MediaRequest.MAX_LIMIT))
    }

    fun isSafeContentUri(raw: String?): Boolean = !raw.isNullOrBlank() && raw.trim().startsWith("content://", ignoreCase = true)
}
