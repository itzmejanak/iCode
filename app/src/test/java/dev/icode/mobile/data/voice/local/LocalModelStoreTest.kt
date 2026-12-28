package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.assistant.InMemoryPreferences
import dev.icode.mobile.domain.voice.LocalModelArchive
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelFile
import dev.icode.mobile.domain.voice.LocalModelRole
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalRamTier
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.utils.io.writeFully
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LocalModelStoreTest {
    private val tempDir: File = Files.createTempDirectory("local-model-store-test").toFile()

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `single-file install verifies sha256 rejects corruption and removes cleanly`() = runBlocking {
        val payload = "onnx-vad-bytes".toByteArray()
        val goodSha = sha256(payload)
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/vad.onnx") { call.respondBytes(payload, ContentType.Application.OctetStream) }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val store = LocalModelStore(tempDir, InMemoryPreferences())
            val goodSpec = LocalModelSpec(
                id = LocalModelCatalog.VAD_SILERO_ID,
                name = "Test VAD",
                role = LocalModelRole.Vad,
                url = "http://127.0.0.1:$port/vad.onnx",
                sha256 = goodSha,
                archive = LocalModelArchive.SingleFile,
                sizeMb = 1,
                ramTier = LocalRamTier.Compact,
                license = "MIT",
                requiredFiles = listOf("silero_vad_v6.2.onnx"),
            )
            store.install(goodSpec) { _, _ -> }
            assertTrue(store.isInstalled(goodSpec))
            assertEquals("onnx-vad-bytes", store.fileOf(goodSpec, "silero_vad_v6.2.onnx").readText())

            // Corrupt SHA must fail cleanly and leave no partial file behind.
            assertTrue(store.remove(goodSpec.id))
            assertFalse(store.isInstalled(goodSpec))
            try {
                store.install(goodSpec.copy(sha256 = "0".repeat(64))) { _, _ -> }
                fail("Expected checksum mismatch")
            } catch (_: IOException) {
                assertFalse(store.isInstalled(goodSpec))
                assertFalse(File(store.modelDir(goodSpec), "silero_vad_v6.2.onnx.part").exists())
            }
        } finally {
            server.stop(0, 100)
        }
    }

    @Test
    fun `tar bz2 install extracts required files skips redundant fp32 and blocks traversal`() = runBlocking {
        val safeArchive = buildTarBz2(
            mapOf(
                "pkg/encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx" to "int8".toByteArray(),
                "pkg/encoder-epoch-99-avg-1-chunk-16-left-128.onnx" to "fp32".toByteArray(),
                "pkg/decoder-epoch-99-avg-1-chunk-16-left-128.onnx" to "dec".toByteArray(),
                "pkg/joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx" to "join".toByteArray(),
                "pkg/tokens.txt" to "tok".toByteArray(),
                "pkg/test_wavs/sample.wav" to "wav".toByteArray(),
            ),
        )
        val evilArchive = buildTarBz2(mapOf("pkg/../../escape.txt" to "bad".toByteArray()))
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/safe.tar.bz2") { call.respondBytes(safeArchive, ContentType.Application.OctetStream) }
                get("/evil.tar.bz2") { call.respondBytes(evilArchive, ContentType.Application.OctetStream) }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val store = LocalModelStore(tempDir, InMemoryPreferences())
            val spec = LocalModelCatalog.byId(LocalModelCatalog.DEFAULT_COMPACT_STT)!!.copy(
                url = "http://127.0.0.1:$port/safe.tar.bz2",
                archive = LocalModelArchive.TarBz2,
                files = emptyList(),
            )
            store.install(spec) { _, _ -> }
            assertTrue(store.isInstalled(spec))
            assertFalse("FP32 sibling must be skipped", store.fileOf(spec, "encoder-epoch-99-avg-1-chunk-16-left-128.onnx").exists())
            assertFalse("test_wavs must be skipped", store.fileOf(spec, "test_wavs/sample.wav").exists())

            store.setActiveSttId(LocalModelCatalog.SENSEVOICE_STT)
            assertEquals(LocalModelCatalog.SENSEVOICE_STT, store.activeSttId())

            try {
                store.install(spec.copy(id = "evil-test", url = "http://127.0.0.1:$port/evil.tar.bz2")) { _, _ -> }
                fail("Expected traversal failure")
            } catch (_: IOException) {
                assertFalse(File(tempDir, "escape.txt").exists())
            }
        } finally {
            server.stop(0, 100)
        }
    }

    @Test
    fun `file bundle install downloads all files verifies sha256 and rolls back on mismatch`() = runBlocking {
        val partA = "encoder-bytes".toByteArray()
        val partB = "tokens-bytes".toByteArray()
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/a.onnx") { call.respondBytes(partA, ContentType.Application.OctetStream) }
                get("/tokens.txt") { call.respondBytes(partB, ContentType.Text.Plain) }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val store = LocalModelStore(tempDir, InMemoryPreferences())
            val spec = LocalModelSpec(
                id = "bundle-ok",
                name = "Bundle Model",
                role = LocalModelRole.Stt,
                url = "http://127.0.0.1:$port/a.onnx",
                sha256 = null,
                archive = LocalModelArchive.FileBundle,
                sizeMb = 1,
                ramTier = LocalRamTier.Compact,
                license = "Apache-2.0",
                requiredFiles = listOf("a.onnx", "tokens.txt"),
                files = listOf(
                    LocalModelFile("a.onnx", "http://127.0.0.1:$port/a.onnx", sha256(partA), partA.size.toLong()),
                    LocalModelFile("tokens.txt", "http://127.0.0.1:$port/tokens.txt", sha256(partB), partB.size.toLong()),
                ),
            )
            val progress = mutableListOf<Float>()
            store.install(spec) { p, _ -> if (p != null) progress += p }
            assertTrue(store.isInstalled(spec))
            assertEquals("encoder-bytes", store.fileOf(spec, "a.onnx").readText())
            assertEquals("tokens-bytes", store.fileOf(spec, "tokens.txt").readText())
            assertEquals(1f, progress.last(), 0.001f)

            val badSpec = spec.copy(
                id = "bundle-bad",
                files = listOf(
                    spec.files[0],
                    spec.files[1].copy(sha256 = "f".repeat(64)),
                ),
            )
            try {
                store.install(badSpec) { _, _ -> }
                fail("Expected bundle checksum mismatch")
            } catch (_: IOException) {
                assertFalse(store.isInstalled(badSpec))
                assertFalse(File(tempDir, "bundle-bad.staging").exists())
            }
        } finally {
            server.stop(0, 100)
        }
    }

    @Test
    fun `download resumes with HTTP Range after truncated response`() = runBlocking {
        val full = ByteArray(1024) { (it % 251).toByte() }
        val split = 400
        val hits = AtomicInteger(0)
        val seenRange = AtomicReference<String?>(null)
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/resume.onnx") {
                    val attempt = hits.incrementAndGet()
                    if (attempt == 1) {
                        call.respondBytesWriter(
                            contentType = ContentType.Application.OctetStream,
                            status = HttpStatusCode.OK,
                            contentLength = full.size.toLong(),
                        ) {
                            writeFully(full, 0, split)
                            flush()
                        }
                    } else {
                        val range = call.request.headers[HttpHeaders.Range]
                        seenRange.set(range)
                        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                        val slice = full.copyOfRange(start, full.size)
                        call.response.header(
                            HttpHeaders.ContentRange,
                            "bytes $start-${full.size - 1}/${full.size}",
                        )
                        call.respondBytes(slice, ContentType.Application.OctetStream, HttpStatusCode.PartialContent)
                    }
                }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val store = LocalModelStore(
                rootDir = tempDir,
                prefs = InMemoryPreferences(),
                downloader = LocalModelDownloader(connectTimeoutMs = 2_000, readTimeoutMs = 500, retryBaseDelayMs = 20L),
            )
            val spec = LocalModelSpec(
                id = "resume-test",
                name = "Resume Model",
                role = LocalModelRole.Vad,
                url = "http://127.0.0.1:$port/resume.onnx",
                sha256 = sha256(full),
                archive = LocalModelArchive.SingleFile,
                sizeMb = 1,
                ramTier = LocalRamTier.Compact,
                license = "MIT",
                requiredFiles = listOf("resume.onnx"),
            )
            store.install(spec) { _, _ -> }
            assertEquals(2, hits.get())
            assertEquals("bytes=$split-", seenRange.get())
            assertTrue(store.fileOf(spec, "resume.onnx").readBytes().contentEquals(full))
        } finally {
            server.stop(0, 100)
        }
    }

    @Test
    fun `download breaks out of stalled socket via readTimeout and resumes with HTTP Range`() = runBlocking {
        val full = ByteArray(1024) { ((it * 7) % 251).toByte() }
        val split = 512
        val hits = AtomicInteger(0)
        val seenRange = AtomicReference<String?>(null)
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/stall.onnx") {
                    val attempt = hits.incrementAndGet()
                    if (attempt == 1) {
                        call.respondBytesWriter(
                            contentType = ContentType.Application.OctetStream,
                            status = HttpStatusCode.OK,
                            contentLength = full.size.toLong(),
                        ) {
                            writeFully(full, 0, split)
                            flush()
                            delay(3_000L)
                        }
                    } else {
                        val range = call.request.headers[HttpHeaders.Range]
                        seenRange.set(range)
                        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                        val slice = full.copyOfRange(start, full.size)
                        call.response.header(
                            HttpHeaders.ContentRange,
                            "bytes $start-${full.size - 1}/${full.size}",
                        )
                        call.respondBytes(slice, ContentType.Application.OctetStream, HttpStatusCode.PartialContent)
                    }
                }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val store = LocalModelStore(
                rootDir = tempDir,
                prefs = InMemoryPreferences(),
                downloader = LocalModelDownloader(connectTimeoutMs = 2_000, readTimeoutMs = 250, retryBaseDelayMs = 20L),
            )
            val spec = LocalModelSpec(
                id = "stall-test",
                name = "Stall Model",
                role = LocalModelRole.Vad,
                url = "http://127.0.0.1:$port/stall.onnx",
                sha256 = sha256(full),
                archive = LocalModelArchive.SingleFile,
                sizeMb = 1,
                ramTier = LocalRamTier.Compact,
                license = "MIT",
                requiredFiles = listOf("stall.onnx"),
            )
            val startedNs = System.nanoTime()
            store.install(spec) { _, _ -> }
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
            assertTrue("Expected readTimeout to abort 3s stall early (took ${elapsedMs}ms)", elapsedMs < 2_500L)
            assertEquals(2, hits.get())
            assertEquals("bytes=$split-", seenRange.get())
            assertTrue(store.fileOf(spec, "stall.onnx").readBytes().contentEquals(full))
        } finally {
            server.stop(0, 100)
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun buildTarBz2(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        BZip2CompressorOutputStream(out).use { bz ->
            TarArchiveOutputStream(bz).use { tar ->
                entries.forEach { (name, content) ->
                    val entry = TarArchiveEntry(name).apply { size = content.size.toLong() }
                    tar.putArchiveEntry(entry)
                    tar.write(content)
                    tar.closeArchiveEntry()
                }
            }
        }
        return out.toByteArray()
    }
}
