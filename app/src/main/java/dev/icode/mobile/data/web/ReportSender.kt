package dev.icode.mobile.data.web

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ReportDraft
import dev.icode.mobile.domain.ReportPolicy
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import org.json.JSONObject

/**
 * Sends a Report a Bug draft (contracts/api-v1.md § Reports): each attachment straight to Cloudinary
 * with a signature from the website, then the report naming them. Blocking: call from Dispatchers.IO.
 */
internal class ReportSender(private val context: Context, private val client: ICodeWebClient) {

    fun send(draft: ReportDraft, policy: ReportPolicy, progress: (String) -> Unit): Int {
        val files = if (policy.mediaEnabled) draft.attachments.take(policy.maxFiles) else emptyList()
        val media = files.mapIndexed { i, uri ->
            progress("Uploading ${i + 1} of ${files.size}…")
            upload(Uri.parse(uri), policy)
        }
        progress("Sending report…")
        val device = if (draft.attachDevice) DeviceFacts.read(context) else null
        return client.fileReport(WebJson.reportJson(draft, media, device))
    }

    /** (publicId, resourceType) of the uploaded file. */
    private fun upload(uri: Uri, policy: ReportPolicy): Pair<String, String> {
        val resolver = context.contentResolver
        val type = resolver.getType(uri).orEmpty()
        val video = type.startsWith("video/")
        val (name, size) = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) (c.getString(0) ?: "attachment") to (if (c.isNull(1)) -1L else c.getLong(1)) else null
        } ?: ("attachment" to -1L)
        val max = if (video) policy.maxVideoBytes else policy.maxImageBytes
        if (size > max) throw ICodeWebClient.WebException("$name is over ${ByteSize.format(max)}")
        val safeName = name.replace(UNSAFE_HEADER_CHARS, "")
        val safeType = type.replace(UNSAFE_HEADER_CHARS, "").ifEmpty { "application/octet-stream" }

        val (uploadUrl, fields) = client.signReportUpload()
        val boundary = "icode-" + UUID.randomUUID()
        val connection = (URL(uploadUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = TIMEOUT_MS
            readTimeout = UPLOAD_TIMEOUT_MS
            setChunkedStreamingMode(64 * 1024)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            connection.outputStream.use { out ->
                fields.forEach { (k, v) ->
                    val safeKey = k.replace(UNSAFE_HEADER_CHARS, "")
                    out.writeUtf8("--$boundary\r\nContent-Disposition: form-data; name=\"$safeKey\"\r\n\r\n$v\r\n")
                }
                out.writeUtf8("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n")
                out.writeUtf8("Content-Type: $safeType\r\n\r\n")
                resolver.openInputStream(uri)?.use { input ->
                    copyBounded(input, out, max, name)
                } ?: throw ICodeWebClient.WebException("Couldn't read $name")
                out.writeUtf8("\r\n--$boundary--\r\n")
            }
            if (connection.responseCode !in 200..299) throw ICodeWebClient.WebException("Couldn't upload $name")
            val reply = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            return reply.getString("public_id") to (if (reply.optString("resource_type") == "video") "video" else "image")
        } finally {
            connection.disconnect()
        }
    }

    private fun OutputStream.writeUtf8(value: String) = write(value.toByteArray(Charsets.UTF_8))

    private fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long, name: String) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var written = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            written += read
            if (written > maxBytes) throw ICodeWebClient.WebException("$name is over ${ByteSize.format(maxBytes)}")
            output.write(buffer, 0, read)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val UPLOAD_TIMEOUT_MS = 120_000
        val UNSAFE_HEADER_CHARS = Regex("""[\r\n"]""")
    }
}
