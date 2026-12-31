package dev.icode.mobile.data.voice.local

import dev.icode.mobile.domain.voice.LocalModelArchive
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelFile
import dev.icode.mobile.domain.voice.LocalModelRole
import dev.icode.mobile.domain.voice.LocalModelSpec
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
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
            val store = LocalModelStore(tempDir)
            val goodSpec = LocalModelSpec(
                id = LocalModelCatalog.SMART_TURN_ID,
                name = "Test VAD",
                role = LocalModelRole.TurnDetector,
                url = "http://127.0.0.1:$port/vad.onnx",
                sha256 = goodSha,
                archive = LocalModelArchive.SingleFile,
                sizeMb = 1,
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
                assertFalse(File(tempDir, "${goodSpec.id}.part").exists())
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
            val store = LocalModelStore(tempDir)
            val spec = LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!.copy(
                url = "http://127.0.0.1:$port/safe.tar.bz2",
                sha256 = sha256(safeArchive),
                archive = LocalModelArchive.TarBz2,
                requiredFiles = listOf(
                    "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                    "decoder-epoch-99-avg-1-chunk-16-left-128.onnx",
                    "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                    "tokens.txt",
                ),
                files = emptyList(),
            )
            store.install(spec) { _, _ -> }
            assertTrue(store.isInstalled(spec))
            assertFalse("FP32 sibling must be skipped", store.fileOf(spec, "encoder-epoch-99-avg-1-chunk-16-left-128.onnx").exists())
            assertFalse("test_wavs must be skipped", store.fileOf(spec, "test_wavs/sample.wav").exists())

            try {
                store.install(spec.copy(id = "evil-test", sha256 = sha256(evilArchive), url = "http://127.0.0.1:$port/evil.tar.bz2")) { _, _ -> }
                fail("Expected traversal failure")
            } catch (_: IOException) {
                assertFalse(File(tempDir, "escape.txt").exists())
            }
        } finally {
            server.stop(0, 100)
        }
    }

    @Test
    fun `a gzipped model is unpacked, and nothing of the way there stays`() = runBlocking {
        val packed = ByteArrayOutputStream().also { bytes -> GZIPOutputStream(bytes).use { it.write("the model".toByteArray()) } }.toByteArray()
        val server = embeddedServer(CIO, port = 0) {
            routing { get("/model.tzf.gz") { call.respondBytes(packed, ContentType.Application.OctetStream) } }
        }.start(wait = false)
        try {
            val store = LocalModelStore(tempDir)
            val spec = LocalModelCatalog.byId(LocalModelCatalog.ENGLISH_STT)!!.copy(
                url = "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}/model.tzf.gz",
                sha256 = sha256(packed),
            )
            store.install(spec) { _, _ -> }
            assertEquals("the model", store.fileOf(spec, spec.requiredFiles.single()).readText())
            assertEquals(listOf(spec.id), tempDir.list()!!.toList())
        } finally {
            server.stop(0, 100)
        }
    }

    @Test
    fun `what earlier versions left is deleted, and nothing that is used`() {
        val store = LocalModelStore(tempDir)
        listOf("stt-zipformer-en", "stt-zipformer-en.staging", "vad-silero-v6.2").forEach { File(tempDir, it).mkdirs() }
        File(tempDir, "stt-zipformer-en.tar.bz2.part").writeText("half")
        val current = File(tempDir, LocalModelCatalog.PARAKEET_EN_STT).apply { mkdirs() }
        val coming = File(tempDir, "${LocalModelCatalog.PARAKEET_V3_STT}.part").apply { writeText("half") }
        store.removeRetired()
        assertEquals(setOf(current, coming), tempDir.listFiles().orEmpty().toSet())
    }

    @Test
    fun `a download that was stopped goes on from there the next time`() = runBlocking {
        val full = ByteArray(400_000) { (it % 241).toByte() }
        val ranges = Collections.synchronizedList(mutableListOf<String?>())
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/model.onnx") {
                    val range = call.request.headers[HttpHeaders.Range].also { ranges += it }
                    val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    if (range != null) call.response.header(HttpHeaders.ContentRange, "bytes $start-${full.size - 1}/${full.size}")
                    call.respondBytesWriter(
                        ContentType.Application.OctetStream,
                        if (range == null) HttpStatusCode.OK else HttpStatusCode.PartialContent,
                        contentLength = (full.size - start).toLong(),
                    ) {
                        val to = if (range == null) 200_000 else full.size
                        writeFully(full, start, to)
                        flush()
                        if (range == null) delay(20_000)
                    }
                }
            }
        }.start(wait = false)
        try {
            // Desktop Java lets go of a stalled read only when it times out; Android's connection closes at once.
            val store = LocalModelStore(tempDir, LocalModelDownloader(readTimeoutMs = 1_500))
            val spec = LocalModelCatalog.byId(LocalModelCatalog.SMART_TURN_ID)!!.copy(
                url = "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}/model.onnx",
                sha256 = sha256(full),
                sizeMb = 1,
            )
            val part = File(tempDir, "${spec.id}.part")
            val first = launch(Dispatchers.IO) { store.install(spec) { _, _ -> } }
            withTimeout(5_000) { while (part.length() < 100_000) delay(5) }
            first.cancelAndJoin()
            val kept = part.length()
            store.install(spec) { _, _ -> }
            assertEquals(listOf(null, "bytes=$kept-"), ranges.toList())
            assertTrue(store.isInstalled(spec))
            assertFalse(part.exists())
            store.remove(spec.id)
            assertFalse(store.isInstalled(spec))
        } finally {
            server.stop(0, 100)
        }
    }

    @Test
    fun `without room for it a download does not begin, and says how much is needed`() = runBlocking {
        val huge = LocalModelCatalog.byId(LocalModelCatalog.SMART_TURN_ID)!!.copy(sizeMb = Int.MAX_VALUE)
        val failure = runCatching { LocalModelStore(tempDir).install(huge) { _, _ -> fail("It began") } }.exceptionOrNull()
        assertTrue("${failure?.message}", failure is IOException && failure.message.orEmpty().startsWith("Free up "))
    }

    @Test
    fun `tar model companion file installs with the model and verifies sha256`() = runBlocking {
        val archive = buildTarBz2(mapOf("pkg/model.onnx" to "model-bytes".toByteArray()))
        val companion = "lexicon-bytes".toByteArray()
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/archive.tar.bz2") { call.respondBytes(archive, ContentType.Application.OctetStream) }
                get("/lexicon.txt") { call.respondBytes(companion, ContentType.Text.Plain) }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val store = LocalModelStore(tempDir)
            val spec = LocalModelSpec(
                id = "tts-sidecar-test",
                name = "TTS Model",
                role = LocalModelRole.Tts,
                url = "http://127.0.0.1:$port/archive.tar.bz2",
                sha256 = sha256(archive),
                archive = LocalModelArchive.TarBz2,
                sizeMb = 1,
                requiredFiles = listOf("model.onnx", "lexicon.txt"),
                files = listOf(LocalModelFile("lexicon.txt", "http://127.0.0.1:$port/lexicon.txt", sha256(companion), companion.size.toLong())),
            )
            val progress = mutableListOf<Float>()
            store.install(spec) { p, _ -> if (p != null) progress += p }
            assertTrue(store.isInstalled(spec))
            assertEquals("model-bytes", store.fileOf(spec, "model.onnx").readText())
            assertEquals("lexicon-bytes", store.fileOf(spec, "lexicon.txt").readText())
            assertEquals(1f, progress.last(), 0.001f)

            val badSpec = spec.copy(
                id = "tts-sidecar-bad",
                files = listOf(spec.files.single().copy(sha256 = "f".repeat(64))),
            )
            try {
                store.install(badSpec) { _, _ -> }
                fail("Expected companion checksum mismatch")
            } catch (_: IOException) {
                assertFalse(store.isInstalled(badSpec))
                assertFalse(File(tempDir, "tts-sidecar-bad.staging").exists())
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
                downloader = LocalModelDownloader(connectTimeoutMs = 2_000, readTimeoutMs = 500, retryBaseDelayMs = 20L),
            )
            val spec = LocalModelSpec(
                id = "resume-test",
                name = "Resume Model",
                role = LocalModelRole.TurnDetector,
                url = "http://127.0.0.1:$port/resume.onnx",
                sha256 = sha256(full),
                archive = LocalModelArchive.SingleFile,
                sizeMb = 1,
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
                downloader = LocalModelDownloader(connectTimeoutMs = 2_000, readTimeoutMs = 250, retryBaseDelayMs = 20L),
            )
            val spec = LocalModelSpec(
                id = "stall-test",
                name = "Stall Model",
                role = LocalModelRole.TurnDetector,
                url = "http://127.0.0.1:$port/stall.onnx",
                sha256 = sha256(full),
                archive = LocalModelArchive.SingleFile,
                sizeMb = 1,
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

    @Test
    fun `download resets and retries when server returns 206 with mismatched Content-Range start`() = runBlocking {
        val full = ByteArray(900) { ((it * 3 + 11) % 251).toByte() }
        val split = 300
        val hits = AtomicInteger(0)
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/bad-range.onnx") {
                    when (hits.incrementAndGet()) {
                        1 -> call.respondBytesWriter(
                            contentType = ContentType.Application.OctetStream,
                            status = HttpStatusCode.OK,
                            contentLength = full.size.toLong(),
                        ) {
                            writeFully(full, 0, split)
                            flush()
                        }
                        2 -> {
                            call.response.header(HttpHeaders.ContentRange, "bytes 0-${full.size - 1}/${full.size}")
                            call.respondBytes(full, ContentType.Application.OctetStream, HttpStatusCode.PartialContent)
                        }
                        else -> {
                            assertEquals(null, call.request.headers[HttpHeaders.Range])
                            call.respondBytes(full, ContentType.Application.OctetStream, HttpStatusCode.OK)
                        }
                    }
                }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val store = LocalModelStore(
                rootDir = tempDir,
                downloader = LocalModelDownloader(connectTimeoutMs = 2_000, readTimeoutMs = 500, retryBaseDelayMs = 10L),
            )
            val spec = LocalModelSpec(
                id = "bad-range-test",
                name = "Bad Range Model",
                role = LocalModelRole.TurnDetector,
                url = "http://127.0.0.1:$port/bad-range.onnx",
                sha256 = sha256(full),
                archive = LocalModelArchive.SingleFile,
                sizeMb = 1,
                requiredFiles = listOf("bad-range.onnx"),
            )
            store.install(spec) { _, _ -> }
            assertEquals(3, hits.get())
            assertTrue(store.fileOf(spec, "bad-range.onnx").readBytes().contentEquals(full))
        } finally {
            server.stop(0, 100)
        }
    }

    @Test
    fun `tar bz2 install downloads companion lexicon and skips espeak-ng-data`() = runBlocking {
        val archive = buildTarBz2(
            mapOf(
                "pkg/model.int8.onnx" to "tts-onnx".toByteArray(),
                "pkg/tokens.txt" to "tok".toByteArray(),
                "pkg/espeak-ng-data/phontab" to "unused".toByteArray(),
            ),
        )
        val lexicon = "hello HH AH0 L OW1".toByteArray()
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/tts.tar.bz2") { call.respondBytes(archive, ContentType.Application.OctetStream) }
                get("/lexicon-en-us.txt") { call.respondBytes(lexicon, ContentType.Text.Plain) }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val store = LocalModelStore(tempDir)
            val spec = LocalModelSpec(
                id = LocalModelCatalog.DEFAULT_TTS,
                name = "Test TTS",
                role = LocalModelRole.Tts,
                url = "http://127.0.0.1:$port/tts.tar.bz2",
                sha256 = sha256(archive),
                archive = LocalModelArchive.TarBz2,
                sizeMb = 1,
                requiredFiles = listOf("model.int8.onnx", "tokens.txt", "lexicon-en-us.txt"),
                files = listOf(
                    LocalModelFile("lexicon-en-us.txt", "http://127.0.0.1:$port/lexicon-en-us.txt", sha256(lexicon), lexicon.size.toLong()),
                ),
            )
            store.install(spec) { _, _ -> }
            assertTrue(store.isInstalled(spec))
            assertFalse("espeak-ng-data must be skipped", store.fileOf(spec, "espeak-ng-data/phontab").exists())
            assertEquals("hello HH AH0 L OW1", store.fileOf(spec, "lexicon-en-us.txt").readText())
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
