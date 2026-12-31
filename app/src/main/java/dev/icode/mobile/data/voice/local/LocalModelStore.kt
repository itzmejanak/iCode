package dev.icode.mobile.data.voice.local

import android.content.Context
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.voice.LocalModelArchive
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalModelFile
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Manages on-device voice models under `<rootDir>/<modelId>/` with resumable downloads,
 * SHA-256 integrity checks, safe `tar.bz2` extraction (rejecting path traversal), and atomic swap (#80).
 */
internal class LocalModelStore(
    val rootDir: File,
    private val downloader: LocalModelDownloader = LocalModelDownloader(),
) {
    constructor(context: Context) : this(
        rootDir = File(context.applicationContext.filesDir, DIR_NAME),
    )

    fun modelDir(spec: LocalModelSpec): File = File(rootDir, spec.id)

    fun fileOf(spec: LocalModelSpec, relativePath: String): File = File(modelDir(spec), relativePath)

    fun isInstalled(spec: LocalModelSpec): Boolean =
        spec.requiredFiles.all { rel -> fileOf(spec, rel).isFile }

    fun installedIds(): Set<String> =
        LocalModelCatalog.entries.filter(::isInstalled).map { it.id }.toSet()

    /** Deletes what earlier versions downloaded and this one does not use. */
    fun removeRetired() {
        rootDir.listFiles().orEmpty()
            .filter { file -> file.name.endsWith(".tar.bz2.part") || RETIRED.any { file.name == it || file.name.startsWith("$it.") } }
            .forEach { it.deleteRecursively() }
    }

    fun inventory(downloading: LocalModelDownloadState? = null): LocalVoiceInventory =
        LocalVoiceInventory(
            installedIds = installedIds(),
            downloading = downloading,
        )

    suspend fun install(spec: LocalModelSpec, onProgress: (Float?, String) -> Unit) = withContext(Dispatchers.IO) {
        rootDir.mkdirs()
        // An archive and what comes out of it are both here for a moment.
        val needed = spec.sizeMb * (if (spec.archive == LocalModelArchive.SingleFile) 1 else UNPACKED) * MIB - part(spec).length()
        if (rootDir.usableSpace < needed) throw IOException("Free up ${ByteSize.format(needed)} for ${spec.name}")
        when (spec.archive) {
            LocalModelArchive.SingleFile, LocalModelArchive.Gz -> installSingleFile(spec, onProgress)
            LocalModelArchive.TarBz2 -> installTarBz2(spec, onProgress)
        }
    }

    fun remove(modelId: String): Boolean {
        val spec = LocalModelCatalog.byId(modelId) ?: return false
        part(spec).delete()
        return modelDir(spec).let { it.exists() && it.deleteRecursively() }
    }

    /** What has come of [spec]'s download so far: kept when it stops, so the next try goes on from there. */
    private fun part(spec: LocalModelSpec) = File(rootDir, "${spec.id}.part")

    private suspend fun installSingleFile(spec: LocalModelSpec, onProgress: (Float?, String) -> Unit) {
        val status = "Downloading ${spec.name}…"
        val part = part(spec)
        downloader.download(spec.url, part, spec.sha256, spec.name) { got, total ->
            onProgress(if (total > 0L) (got.toFloat() / total).coerceIn(0f, 1f) else null, status)
        }
        val file = File(modelDir(spec).apply { mkdirs() }, spec.requiredFiles.single()).apply { delete() }
        if (spec.archive == LocalModelArchive.Gz) {
            // Beside its place first: half a file would look like a model that is here.
            val whole = File(rootDir, "${spec.id}.staging")
            GZIPInputStream(part.inputStream().buffered()).use { input -> whole.outputStream().use(input::copyTo) }
            if (!whole.renameTo(file)) throw IOException("Could not finalize ${spec.name}")
            part.delete()
        } else if (!part.renameTo(file)) {
            throw IOException("Could not finalize ${spec.name}")
        }
    }

    private suspend fun installTarBz2(spec: LocalModelSpec, onProgress: (Float?, String) -> Unit) {
        val archive = part(spec)
        val staging = File(rootDir, "${spec.id}.staging")
        val status = "Downloading ${spec.name}…"
        try {
            downloader.download(spec.url, archive, spec.sha256, spec.name) { got, total ->
                onProgress(if (total > 0L) (got.toFloat() / total).coerceIn(0f, 1f) else null, status)
            }
            onProgress(null, "Extracting ${spec.name}…")
            staging.deleteRecursively()
            staging.mkdirs()
            LocalArchiveExtractor.extractTarBz2(archive, staging, spec.requiredFiles.toSet())
            if (spec.files.isNotEmpty()) {
                downloadCompanionFiles(staging, spec.files, spec.name, onProgress)
            }
            verifyRequiredFiles(staging, spec)
            swapDirectory(staging, modelDir(spec), spec.name)
            archive.delete()
        } finally {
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
        private val RETIRED = listOf("stt-zipformer-en", "vad-silero-v6.2")
        private const val MIB = 1024L * 1024L

        /** A model's archive with its files unpacked beside it, in archives. */
        private const val UNPACKED = 3
    }
}
