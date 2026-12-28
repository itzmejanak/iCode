package dev.icode.mobile.data.voice.local

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.icode.mobile.domain.voice.LocalModelArchive
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalModelRole
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Manages on-device voice models under `<rootDir>/<modelId>/` with resumable downloads,
 * SHA-256 integrity checks, safe `tar.bz2` extraction (rejecting path traversal), atomic swap,
 * and active selection persistence (#80).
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

    fun activeSttId(): String = synchronized(lock) {
        val saved = prefs.getString(KEY_ACTIVE_STT, null)
        if (saved != null && LocalModelCatalog.byId(saved)?.role == LocalModelRole.Stt) saved
        else LocalModelCatalog.DEFAULT_COMPACT_STT
    }

    fun setActiveSttId(id: String) = synchronized(lock) {
        val spec = requireNotNull(LocalModelCatalog.byId(id)) { "Unknown local model: $id" }
        require(spec.role == LocalModelRole.Stt) { "Model $id is not an STT model" }
        prefs.edit { putString(KEY_ACTIVE_STT, id) }
    }

    fun inventory(downloading: LocalModelDownloadState? = null): LocalVoiceInventory =
        LocalVoiceInventory(
            installedIds = installedIds(),
            activeSttId = activeSttId(),
            downloading = downloading,
            diskUsedMb = diskUsedMb(),
        )

    suspend fun install(spec: LocalModelSpec, onProgress: (Float?, String) -> Unit) = withContext(Dispatchers.IO) {
        rootDir.mkdirs()
        when (spec.archive) {
            LocalModelArchive.SingleFile -> installSingleFile(spec, onProgress)
            LocalModelArchive.FileBundle -> installFileBundle(spec, onProgress)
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

    private suspend fun installFileBundle(spec: LocalModelSpec, onProgress: (Float?, String) -> Unit) {
        require(spec.files.isNotEmpty()) { "Bundle ${spec.name} defines no files" }
        val staging = File(rootDir, "${spec.id}.staging")
        val stagingCanonical = staging.canonicalPath + File.separator
        val totalBundle = spec.files.sumOf { it.sizeBytes }
        val status = "Downloading ${spec.name}…"
        try {
            staging.deleteRecursively()
            staging.mkdirs()
            var completed = 0L
            for (item in spec.files) {
                val destItem = File(staging, item.relativePath).canonicalFile
                if (!destItem.path.startsWith(stagingCanonical)) {
                    throw IOException("Unsafe file path: ${item.relativePath}")
                }
                destItem.parentFile?.mkdirs()
                val tmpItem = File(destItem.parentFile, "${destItem.name}.part")
                downloader.download(item.url, tmpItem, item.sha256, "${spec.name} (${item.relativePath})") { got, _ ->
                    val progress = if (totalBundle > 0L) {
                        ((completed + got).toFloat() / totalBundle).coerceIn(0f, 1f)
                    } else null
                    onProgress(progress, status)
                }
                if (destItem.exists()) destItem.delete()
                if (!tmpItem.renameTo(destItem)) throw IOException("Could not finalize ${item.relativePath}")
                completed += destItem.length()
            }
            verifyRequiredFiles(staging, spec)
            swapDirectory(staging, modelDir(spec), spec.name)
        } finally {
            staging.deleteRecursively()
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
            verifyRequiredFiles(staging, spec)
            swapDirectory(staging, modelDir(spec), spec.name)
        } finally {
            archiveTmp.delete()
            staging.deleteRecursively()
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
        const val KEY_ACTIVE_STT = "active_stt_id"
    }
}
