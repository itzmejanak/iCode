package dev.icode.mobile.data.runtime

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A program in the Linux runtime that speaks a protocol over its stdin and stdout — an MCP server
 * (docs/assistant-and-mcp.md), a language server (docs/editor-and-language-services.md): a PRoot of its own that ends
 * with iCode, exactly the [variables] given, its command and arguments as argv — never read again by
 * a shell — and stderr in a log of its own under [logs], so nothing it prints lands among the
 * protocol's bytes (the native bridge joins stderr to stdout, icode_spawn.c).
 */
/** A program iCode speaks a protocol with over its stdin and stdout. */
internal interface StdioProgram {
    /** What the program reads. */
    val input: OutputStream

    /** What the program writes on stdout: the protocol alone. */
    val output: InputStream

    val pid: Int?

    /** Its exit code, once it has ended. */
    val ended: Deferred<Int>

    /** Its input closed by [closeInput], then SIGTERM, then SIGKILL, [GuestStdio.GRACE_MILLIS] apart. */
    suspend fun stop(closeInput: suspend () -> Unit = { input.close() })

    /** At once, for a program that must not outlive what started it. */
    fun kill()
}

/** Where protocol programs start: the Linux runtime ([GuestStdio]), or a test's own. */
internal interface StdioPrograms {
    suspend fun missing(command: String, variables: Map<String, String>): String?

    /** Starts [argv] for [id] in [folder] (a guest path); its log starts empty. */
    fun start(id: String, argv: List<String>, variables: Map<String, String>, folder: String, scope: CoroutineScope): StdioProgram

    /** The last [lines] [id]'s stderr wrote, since it last started. */
    fun tail(id: String, lines: Int): List<String>
}

internal class GuestStdio(
    private val layout: RuntimeLayout,
    context: GuestContext,
    /** The guest folder its logs go in. */
    private val logs: String,
    /** What its own checks are named by, in the runtime's temporary files. */
    private val tag: String,
) : StdioPrograms {
    private val guest = GuestCommand(layout, context)

    /** A started program: its streams, and the process to stop or watch end. */
    class Started internal constructor(private val process: RuntimeProcess, override val ended: CompletableDeferred<Int>) : StdioProgram {
        override val input: OutputStream get() = process.input

        override val output: InputStream get() = process.output

        override val pid: Int get() = process.pid

        /**
         * As MCP and LSP stop one: [closeInput] (its stdin, or the protocol's own close), then
         * SIGTERM, then SIGKILL, [GRACE_MILLIS] apart.
         */
        override suspend fun stop(closeInput: suspend () -> Unit) {
            try {
                runCatching { closeInput() }
                if (withTimeoutOrNull(GRACE_MILLIS) { ended.await() } != null) return
                process.sendSignal(PosixSignal.TERM)
                withTimeoutOrNull(GRACE_MILLIS) { ended.await() }
            } finally {
                process.destroy()
            }
        }

        override fun kill() = process.destroy()
    }

    override suspend fun missing(command: String, variables: Map<String, String>): String? {
        val found = guest.capture(null, listOf("/bin/bash", "-c", "command -v \"\$0\"", command), tag, variables)
        return if (found.exitCode == 0) null else command
    }

    override fun start(id: String, argv: List<String>, variables: Map<String, String>, folder: String, scope: CoroutineScope): Started {
        require(argv.isNotEmpty()) { "A guest program needs a command" }
        log(id).apply { parentFile?.mkdirs(); writeText("") }
        val process = RuntimeProcess.start(
            argv = layout.prootCommand(
                // $0 is the log; "$@" the command and its arguments, exactly as given.
                guestCommand = listOf("/bin/bash", "-c", "exec 2>>\"\$0\"; exec \"\$@\"", "$logs/$id.log") + argv,
                variables = variables,
                guestWorkingDirectory = folder,
                killOnExit = true,
            ),
            environment = layout.hostEnvironment(),
            workingDirectory = layout.runtimeRoot.absolutePath,
        )
        val ended = CompletableDeferred<Int>()
        scope.launch(Dispatchers.IO) {
            try {
                ended.complete(process.waitFor())
            } finally {
                // Close stdin on exit without disturbing buffered stdout draining.
                runCatching { process.input.close() }
            }
        }
        return Started(process, ended)
    }

    override fun tail(id: String, lines: Int): List<String> = readTailLines(log(id), lines)

    private fun log(id: String) = File(layout.rootfs, "${logs.removePrefix("/")}/$id.log")

    companion object {
        const val LOG_LINES = 200
        const val GRACE_MILLIS = 3_000L
        internal const val MAX_TAIL_BYTES = 256 * 1024

        /** Reads at most the trailing [maxBytes] of [file] so noisy server logs never exhaust heap. */
        internal fun readTailLines(file: File, lines: Int, maxBytes: Int = MAX_TAIL_BYTES): List<String> {
            if (lines <= 0 || !file.isFile) return emptyList()
            return runCatching {
                RandomAccessFile(file, "r").use { handle ->
                    val length = handle.length()
                    if (length == 0L) return emptyList()
                    val start = (length - maxBytes).coerceAtLeast(0L)
                    handle.seek(start)
                    val bytes = ByteArray((length - start).toInt())
                    handle.readFully(bytes)
                    val text = String(bytes, StandardCharsets.UTF_8)
                    val trimmed = if (start > 0L) text.substringAfter('\n', missingDelimiterValue = text) else text
                    trimmed.lines().let { all -> if (all.lastOrNull() == "") all.dropLast(1) else all }.takeLast(lines)
                }
            }.getOrDefault(emptyList())
        }
    }
}
