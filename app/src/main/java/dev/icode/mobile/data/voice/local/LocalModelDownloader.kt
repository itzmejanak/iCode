package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.io.DigestAlgorithm
import dev.icode.mobile.data.io.hexDigestOf
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Downloads on-device voice model files using [HttpURLConnection] (matching `PinnedDownload`),
 * enforcing kernel-level connect/read (`SO_TIMEOUT`) timeouts, manual redirect following that
 * preserves `Range`, cancellation-safe `disconnect()`, bounded HTTP `Range` resume, and SHA-256
 * integrity verification (#80).
 */
internal class LocalModelDownloader(
    private val connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = READ_TIMEOUT_MS,
    private val retryBaseDelayMs: Long = RETRY_BASE_DELAY_MS,
    private val maxAttempts: Int = MAX_ATTEMPTS,
) {
    suspend fun download(
        url: String,
        target: File,
        expectedSha256: String?,
        name: String,
        onBytes: (Long, Long) -> Unit,
    ) {
        if (target.exists()) target.delete()
        var lastError: IOException? = null
        for (attempt in 1..maxAttempts) {
            try {
                downloadAttempt(url, target, onBytes)
                verifySha256(name, target, expectedSha256)
                return
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (perm: PermanentDownloadException) {
                throw perm
            } catch (bad: ChecksumMismatchException) {
                throw bad
            } catch (err: IOException) {
                currentCoroutineContext().ensureActive()
                lastError = err
            }
            if (attempt < maxAttempts) delay(minOf(retryBaseDelayMs * attempt, MAX_BACKOFF_MS))
        }
        throw lastError ?: IOException("Download failed for $name")
    }

    private suspend fun downloadAttempt(url: String, target: File, onBytes: (Long, Long) -> Unit) {
        val existing = if (target.isFile) target.length() else 0L
        val activeRef = AtomicReference<HttpURLConnection?>()
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { activeRef.get()?.disconnect() }
        }
        try {
            val conn = openWithRedirects(url, existing, activeRef)
            val code = conn.responseCode
            val contentLength = conn.contentLengthLong
            val resuming = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
            val total: Long
            var received: Long
            when {
                resuming -> {
                    val rawRange = conn.getHeaderField("Content-Range")?.trim()
                    val match = rawRange?.let(CONTENT_RANGE_REGEX::matchEntire)
                    val rangeStart = match?.groupValues?.get(1)?.toLongOrNull()
                    if (match == null || rangeStart != existing) {
                        target.delete()
                        throw IOException("Invalid Content-Range ($rawRange) for offset $existing")
                    }
                    received = existing
                    total = match.groupValues[3].toLongOrNull()
                        ?: if (contentLength > 0L) existing + contentLength else -1L
                }
                code in 200..299 -> {
                    received = 0L
                    total = contentLength
                }
                existing > 0L && code == HTTP_RANGE_NOT_SATISFIABLE -> {
                    target.delete()
                    throw IOException("Range reset (416)")
                }
                code in 400..499 && code !in RETRYABLE_4XX ->
                    throw PermanentDownloadException("Download failed ($code)")
                else -> throw IOException("Download failed ($code)")
            }
            conn.inputStream.use { input ->
                FileOutputStream(target, resuming).buffered().use { out ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        out.write(buffer, 0, read)
                        received += read
                        onBytes(received, total)
                    }
                }
            }
            if (total > 0L && received < total) {
                throw IOException("Incomplete download ($received/$total bytes)")
            }
        } finally {
            cancelHandle?.dispose()
            activeRef.getAndSet(null)?.disconnect()
        }
    }

    private fun openWithRedirects(
        initialUrl: String,
        existing: Long,
        activeRef: AtomicReference<HttpURLConnection?>,
    ): HttpURLConnection {
        var current = initialUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(current).openConnection() as? HttpURLConnection)
                ?: throw IOException("Unsupported protocol in $current")
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.setRequestProperty("User-Agent", "iCode-Android")
            if (existing > 0L) conn.setRequestProperty("Range", "bytes=$existing-")
            activeRef.set(conn)
            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                    ?: run {
                        conn.disconnect()
                        throw IOException("Redirect missing Location ($code)")
                    }
                val next = URL(URL(current), location).toString()
                conn.disconnect()
                activeRef.compareAndSet(conn, null)
                current = next
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects for $initialUrl")
    }

    private fun verifySha256(name: String, file: File, expectedSha256: String?) {
        val expected = expectedSha256?.lowercase() ?: return
        val actual = hexDigestOf(file, DigestAlgorithm.Sha256)
        if (!actual.equals(expected, ignoreCase = true)) {
            throw ChecksumMismatchException("Checksum mismatch for $name")
        }
    }

    private class PermanentDownloadException(message: String) : IOException(message)
    private class ChecksumMismatchException(message: String) : IOException(message)

    companion object {
        const val CONNECT_TIMEOUT_MS = 20_000
        const val READ_TIMEOUT_MS = 20_000
        const val RETRY_BASE_DELAY_MS = 1_000L
        private const val MAX_BACKOFF_MS = 5_000L
        const val MAX_ATTEMPTS = 6
        private const val MAX_REDIRECTS = 8
        private const val BUFFER_SIZE = 64 * 1024
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private val CONTENT_RANGE_REGEX = Regex("^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$", RegexOption.IGNORE_CASE)
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val RETRYABLE_4XX = setOf(408, 416, 429)
    }
}
