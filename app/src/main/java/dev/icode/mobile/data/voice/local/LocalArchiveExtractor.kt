package dev.icode.mobile.data.voice.local

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** Safe `tar.bz2` extraction for downloaded local voice models (#80). */
internal object LocalArchiveExtractor {
    fun extractTarBz2(archive: File, staging: File, requiredFiles: Set<String>) {
        val stagingCanonical = staging.canonicalPath + File.separator
        BZip2CompressorInputStream(BufferedInputStream(archive.inputStream())).use { bz ->
            TarArchiveInputStream(bz).use { tar ->
                var entry = tar.nextEntry
                while (entry != null) {
                    val raw = entry.name.replace('\\', '/').trimStart('/')
                    val rel = raw.substringAfter('/', missingDelimiterValue = "")
                    if (rel.isNotEmpty() && !shouldSkipEntry(rel, requiredFiles)) {
                        val target = File(staging, rel).canonicalFile
                        if (!target.path.startsWith(stagingCanonical)) {
                            throw IOException("Unsafe archive path: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            target.mkdirs()
                        } else if (!entry.isSymbolicLink && !entry.isLink) {
                            target.parentFile?.mkdirs()
                            target.outputStream().buffered().use { out -> tar.copyTo(out) }
                        }
                    }
                    entry = tar.nextEntry
                }
            }
        }
    }

    private fun shouldSkipEntry(rel: String, requiredFiles: Set<String>): Boolean {
        if (rel.startsWith("test_wavs/") || rel == "test_wavs") return true
        if (rel.startsWith("espeak-ng-data/") || rel == "espeak-ng-data") return true
        // Skip redundant FP32 ONNX weights when the catalog requires the INT8 sibling.
        if (rel.endsWith(".onnx") && !rel.endsWith(".int8.onnx")) {
            val int8Sibling = rel.removeSuffix(".onnx") + ".int8.onnx"
            if (int8Sibling in requiredFiles) return true
        }
        return false
    }
}
