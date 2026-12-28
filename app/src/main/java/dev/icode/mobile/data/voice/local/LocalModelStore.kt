package dev.icode.mobile.data.voice.local

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.icode.mobile.domain.voice.LocalModelArchive
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalModelFile
import dev.icode.mobile.domain.voice.LocalModelRole
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Manages on-device voice models under `<rootDir>/<modelId>/` with resumable downloads,
 * SHA-256 integrity checks, safe `tar.bz2` extraction (rejecting path traversal), and atomic swap (#80).
 */
internal class LocalModelStore(
    val rootDir: File,
    private val prefs: SharedPreferences,
    private val downloader: LocalModelDownloader = LocalModelDownloader(),
) {
    constructor(context: Context) : this(
        rootDir = File(context.applicationContext.filesDir, DIR_NAME),
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    private val lock = Any()

    fun modelDir(spec: LocalModelSpec): File = File(rootDir, spec.id)

    fun fileOf(spec: LocalModelSpec, relativePath: String): File = File(modelDir(spec), relativePath)

    fun isInstalled(spec: LocalModelSpec): Boolean =
        spec.requiredFiles.all { rel -> fileOf(spec, rel).isFile }

    fun installedIds(): Set<String> =
        LocalModelCatalog.entries.filter(::isInstalled).map { it.id }.toSet()

    fun diskUsedMb(): Int {
        if (!rootDir.exists()) return 0
        val bytes = rootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return ((bytes + (1024L * 1024L - 1)) / (1024L * 1024L)).toInt()
    }

    /** Removes the retired Zipformer files left by earlier versions; current models remain cached. */
    fun removeRetiredSttFiles() = synchronized(lock) {
        if (prefs.getInt(KEY_STT_MIGRATION, 0) >= STT_MIGRATION_VERSION) return@synchronized
        File(rootDir, RETIRED_ZIPFORMER_ID).deleteRecursively()
        File(rootDir, "$RETIRED_ZIPFORMER_ID.staging").deleteRecursively()
        File(rootDir, "$RETIRED_ZIPFORMER_ID.tar.bz2.part").delete()
        File(rootDir, "$RETIRED_ZIPFORMER_ID.old").deleteRecursively()
        prefs.edit { remove(KEY_ACTIVE_STT); putInt(KEY_STT_MIGRATION, STT_MIGRATION_VERSION) }
    }

    fun activeTtsId(): String = synchronized(lock) {
        val saved = prefs.getString(KEY_ACTIVE_TTS, null)
        if (saved != null && LocalModelCatalog.byId(saved)?.role == LocalModelRole.Tts) saved
        else LocalModelCatalog.DEFAULT_TTS
    }

    fun setActiveTtsId(id: String) = synchronized(lock) {
        val spec = requireNotNull(LocalModelCatalog.byId(id)) { "Unknown local model: $id" }
        require(spec.role == LocalModelRole.Tts) { "Model $id is not a TTS model" }
        prefs.edit { putString(KEY_ACTIVE_TTS, id) }
    }

    fun inventory(downloading: LocalModelDownloadState? = null): LocalVoiceInventory =
        LocalVoiceInventory(
            installedIds = installedIds(),
            activeTtsId = activeTtsId(),
            downloading = downloading,
            diskUsedMb = diskUsedMb(),
        )

    suspend fun install(spec: LocalModelSpec, onProgress: (Float?, String) -> Unit) = withContext(Dispatchers.IO) {
        rootDir.mkdirs()
        when (spec.archive) {
            LocalModelArchive.SingleFile -> installSingleFile(spec, onProgress)
            LocalModelArchive.TarBz2 -> installTarBz2(spec, onProgress)
        }
    }

    fun remove(modelId: String): Boolean {
        val spec = LocalModelCatalog.byId(modelId) ?: return false
        val dir = modelDir(spec)
        if (!dir.exists()) return false
        return dir.deleteRecursively()
    }

    private suspend fun installSingleFile(spec: LocalModelSpec, onProgress: (Float?, String) -> Unit) {
        val destDir = modelDir(spec).apply { mkdirs() }
        val fileName = spec.requiredFiles.single()
        val destFile = File(destDir, fileName)
        val tmpFile = File(destDir, "$fileName.part")
        val status = "Downloading ${spec.name}…"
        try {
            downloader.download(spec.url, tmpFile, spec.sha256, spec.name) { got, total ->
                onProgress(if (total > 0L) (got.toFloat() / total).coerceIn(0f, 1f) else null, status)
            }
            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) throw IOException("Could not finalize ${spec.name}")
        } finally {
            tmpFile.delete()
        }
    }

    private suspend fun installTarBz2(spec: LocalModelSpec, onProgress: (Float?, String) -> Unit) {
        val archiveTmp = File(rootDir, "${spec.id}.tar.bz2.part")
        val staging = File(rootDir, "${spec.id}.staging")
        val status = "Downloading ${spec.name}…"
        try {
            downloader.download(spec.url, archiveTmp, spec.sha256, spec.name) { got, total ->
                onProgress(if (total > 0L) (got.toFloat() / total).coerceIn(0f, 1f) else null, status)
            }
            onProgress(null, "Extracting ${spec.name}…")
            staging.deleteRecursively()
            staging.mkdirs()
            LocalArchiveExtractor.extractTarBz2(archiveTmp, staging, spec.requiredFiles.toSet())
            if (spec.files.isNotEmpty()) {
                downloadCompanionFiles(staging, spec.files, spec.name, onProgress)
            }
            verifyRequiredFiles(staging, spec)
            swapDirectory(staging, modelDir(spec), spec.name)
        } finally {
            archiveTmp.delete()
            staging.deleteRecursively()
        }
    }

    private suspend fun downloadCompanionFiles(
        staging: File,
        files: List<LocalModelFile>,
        name: String,
        onProgress: (Float?, String) -> Unit,
    ) {
        val status = "Downloading ${name} companion files…"
        val stagingCanonical = staging.canonicalPath + File.separator
        val totalBundle = files.sumOf { it.sizeBytes }
        var completed = 0L
        for (item in files) {
            val destItem = File(staging, item.relativePath).canonicalFile
            if (!destItem.path.startsWith(stagingCanonical)) {
                throw IOException("Unsafe file path: ${item.relativePath}")
            }
            destItem.parentFile?.mkdirs()
            val tmpItem = File(destItem.parentFile, "${destItem.name}.part")
            downloader.download(item.url, tmpItem, item.sha256, "$name (${item.relativePath})") { got, _ ->
                val progress = if (totalBundle > 0L) {
                    ((completed + got).toFloat() / totalBundle).coerceIn(0f, 1f)
                } else null
                onProgress(progress, status)
            }
            if (destItem.exists()) destItem.delete()
            if (!tmpItem.renameTo(destItem)) throw IOException("Could not finalize ${item.relativePath}")
            completed += destItem.length()
        }
    }

    private fun verifyRequiredFiles(staging: File, spec: LocalModelSpec) {
        val missing = spec.requiredFiles.filterNot { File(staging, it).isFile }
        if (missing.isNotEmpty()) {
            throw IOException("Missing files for ${spec.name}: ${missing.joinToString()}")
        }
    }

    private fun swapDirectory(staging: File, dest: File, name: String) {
        val backup = File(rootDir, "${dest.name}.old").apply { deleteRecursively() }
        if (dest.exists() && !dest.renameTo(backup)) {
            throw IOException("Could not replace existing $name")
        }
        if (!staging.renameTo(dest)) {
            if (backup.exists()) backup.renameTo(dest)
            throw IOException("Could not move $name into place")
        }
        backup.deleteRecursively()
    }

    companion object {
        const val DIR_NAME = "local-models"
        const val PREFS_NAME = "icode.local_voice"
        const val KEY_ACTIVE_TTS = "active_tts_id"
        private const val KEY_ACTIVE_STT = "active_stt_id"
        private const val KEY_STT_MIGRATION = "stt_catalog_migration"
        private const val STT_MIGRATION_VERSION = 1
        private const val RETIRED_ZIPFORMER_ID = "stt-zipformer-en"
    }
}
