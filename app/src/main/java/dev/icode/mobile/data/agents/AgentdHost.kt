package dev.icode.mobile.data.agents

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.runtime.GuestContext
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.storage.WorkspacePaths
import java.io.File
import java.io.InputStream
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Loopback HTTP/WebSocket endpoint and per-boot bearer secret for a running `icode-agentd`. */
data class AgentdEndpoint(val port: Int, val token: String) {
    val baseUrl: String get() = "http://127.0.0.1:$port"
    val wsUrl: String get() = "ws://127.0.0.1:$port/ws"
}

/** Lifecycle state of the persistent `icode-agentd` supervisor running inside PRoot. */
sealed interface AgentdState {
    data object Stopped : AgentdState
    data object Starting : AgentdState
    data class Running(val endpoint: AgentdEndpoint) : AgentdState
    data class Failed(val message: String) : AgentdState
}

/**
 * Owns the single persistent `icode-agentd` Go supervisor running inside iCode's Ubuntu PRoot host.
 *
 * All coding-agent managers (OpenCode, Codex, Claude Code, DeepSeek Harness) and checkpoint state
 * live behind this single warm PRoot process, eliminating per-chat PRoot cold boots. The binary is
 * bundled under APK assets (`runtime/icode-agentd`) and extracted into the guest's
 * `/usr/local/bin/icode-agentd` only when its SHA-256 stamp changes.
 */
internal class AgentdHost(
    private val layout: RuntimeLayout,
    private val scope: CoroutineScope,
    private val openAsset: (String) -> InputStream = layout::openAsset,
    private val startTimeoutMs: Long = START_TIMEOUT_MS,
) {
    private val startLock = Mutex()
    private val stateLock = Any()
    private val _state = MutableStateFlow<AgentdState>(AgentdState.Stopped)
    val state: StateFlow<AgentdState> = _state.asStateFlow()

    @Volatile private var process: Process? = null

    val isRunning: Boolean
        get() = _state.value is AgentdState.Running || _state.value is AgentdState.Starting

    /** Returns the running supervisor endpoint, extracting and booting it lazily if stopped. */
    suspend fun ensureRunning(): AgentdEndpoint = startLock.withLock {
        val current = _state.value
        if (current is AgentdState.Running && process?.isAlive == true) {
            return@withLock current.endpoint
        }
        check(layout.isInstalled) { "Install the Linux runtime before starting coding agents." }
        check(layout.binariesPresent) { "PRoot runtime binaries are missing from this build." }

        _state.value = AgentdState.Starting
        try {
            val endpoint = withContext(Dispatchers.IO) { launchSupervisor() }
            _state.value = AgentdState.Running(endpoint)
            endpoint
        } catch (failed: Throwable) {
            stopLocked()
            val message = failed.message?.takeIf { it.isNotBlank() } ?: "Could not start coding-agent supervisor."
            _state.value = AgentdState.Failed(message)
            throw failed
        }
    }

    /** Stops the running supervisor process and waits briefly for its PRoot tree to unwind. */
    fun stop() {
        synchronized(stateLock) {
            stopLocked()
            _state.value = AgentdState.Stopped
        }
    }

    /** Restarts the supervisor cleanly under [startLock], booting a fresh loopback endpoint. */
    suspend fun restart(): AgentdEndpoint = startLock.withLock {
        synchronized(stateLock) {
            stopLocked()
            _state.value = AgentdState.Stopped
        }
        check(layout.isInstalled) { "Install the Linux runtime before starting coding agents." }
        check(layout.binariesPresent) { "PRoot runtime binaries are missing from this build." }
        _state.value = AgentdState.Starting
        try {
            val endpoint = withContext(Dispatchers.IO) { launchSupervisor() }
            _state.value = AgentdState.Running(endpoint)
            endpoint
        } catch (failed: Throwable) {
            synchronized(stateLock) { stopLocked() }
            val message = failed.message?.takeIf { it.isNotBlank() } ?: "Could not start coding-agent supervisor."
            _state.value = AgentdState.Failed(message)
            throw failed
        }
    }

    private fun stopLocked() {
        val running = process
        process = null
        if (running != null && running.isAlive) {
            running.destroy()
            running.waitFor(GRACEFUL_STOP_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (running.isAlive) running.destroyForcibly()
        }
    }

    private suspend fun launchSupervisor(): AgentdEndpoint {
        layout.ensureGuestGroups()
        val guestBin = File(layout.rootfs, GUEST_BINARY_PATH.removePrefix("/"))
        val stampFile = File(layout.rootfs, GUEST_STAMP_PATH.removePrefix("/"))
        val expectedHash = openAsset(ASSET_SHA256).bufferedReader().use { it.readText().trim() }
        extractIfChanged(
            openBinary = { openAsset(ASSET_BINARY) },
            expectedStamp = expectedHash,
            targetFile = guestBin,
            stampFile = stampFile,
        )

        val token = generateAgentdToken()
        val guestCommand = listOf(
            GUEST_BINARY_PATH,
            "--bind", "127.0.0.1",
            "--port", "0",
            "--workspace", WorkspacePaths.GUEST_ROOT,
        )
        val variables = layout.environment.of(GuestContext.Command).variables + mapOf(
            TOKEN_ENV to token,
            PROOT_ENV to "1",
        )
        val command = layout.prootCommand(
            guestCommand = guestCommand,
            variables = variables,
            guestWorkingDirectory = RuntimeLayout.GUEST_HOME,
            killOnExit = true,
        )

        val builder = ProcessBuilder(command)
        builder.environment().putAll(layout.hostEnvironment())
        val proc = builder.start()
        synchronized(stateLock) { process = proc }

        val stderrTail = ArrayDeque<String>(STDERR_TAIL_LINES)
        scope.launch(Dispatchers.IO) {
            runCatching {
                proc.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        synchronized(stderrTail) {
                            if (stderrTail.size == STDERR_TAIL_LINES) stderrTail.removeFirst()
                            stderrTail.addLast(BackendLog.credentialSafe(line))
                        }
                    }
                }
            }
        }

        val port = awaitReadyPort(proc, stderrTail)
        scope.launch(Dispatchers.IO) {
            val exitCode = runCatching { proc.waitFor() }.getOrDefault(-1)
            synchronized(stateLock) {
                if (process === proc) {
                    process = null
                    _state.value = AgentdState.Stopped
                }
            }
            BackendLog.i(TAG, "icode-agentd exited (code=$exitCode)")
        }
        return AgentdEndpoint(port, token)
    }

    private suspend fun awaitReadyPort(proc: Process, stderrTail: ArrayDeque<String>): Int {
        val reader = proc.inputStream.bufferedReader()
        val port = withTimeoutOrNull(startTimeoutMs) {
            while (true) {
                val line = reader.readLine() ?: break
                parseReadyPort(line)?.let { found ->
                    // Drain any remaining stdout asynchronously so the pipe never fills and blocks Go.
                    scope.launch(Dispatchers.IO) { runCatching { reader.forEachLine { } } }
                    return@withTimeoutOrNull found
                }
            }
            null
        }
        if (port != null) return port
        val lastError = synchronized(stderrTail) { stderrTail.lastOrNull() }
        val detail = lastError?.let { ": $it" }.orEmpty()
        error("icode-agentd did not report ready within ${startTimeoutMs}ms$detail")
    }

    companion object {
        private const val TAG = "AgentdHost"
        private const val TOKEN_ENV = "ICODE_AGENTD_TOKEN"
        private const val PROOT_ENV = "ICODE_PROOT"
        private const val ASSET_BINARY = "runtime/icode-agentd"
        private const val ASSET_SHA256 = "runtime/icode-agentd.sha256"
        private const val GUEST_BINARY_PATH = "/usr/local/bin/icode-agentd"
        private const val GUEST_STAMP_PATH = "/usr/local/bin/.icode-agentd.sha256"
        private const val START_TIMEOUT_MS = 15_000L
        private const val GRACEFUL_STOP_MS = 2_000L
        private const val STDERR_TAIL_LINES = 20
        private const val TOKEN_BYTES = 32
        private const val MAX_PORT = 65_535
        private val READY_RE = Regex("^READY\\s+port=(\\d+)$")
        private val random = SecureRandom()

        /** Parses `READY port=<N>` emitted by `icode-agentd` on stdout; null for any other line. */
        internal fun parseReadyPort(line: String): Int? {
            val match = READY_RE.matchEntire(line.trim()) ?: return null
            return match.groupValues[1].toIntOrNull()?.takeIf { it in 1..MAX_PORT }
        }

        /** Generates a 64-character lowercase hex bearer secret for one supervisor process lifetime. */
        internal fun generateAgentdToken(): String {
            val bytes = ByteArray(TOKEN_BYTES)
            random.nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        /**
         * Atomically copies the bundled `icode-agentd` binary into [targetFile] only when
         * [stampFile] is absent, [targetFile] is missing/non-executable, or the stamp differs
         * from [expectedStamp]. Returns true when extraction ran, false when skipped.
         */
        internal fun extractIfChanged(
            openBinary: () -> InputStream,
            expectedStamp: String,
            targetFile: File,
            stampFile: File,
        ): Boolean {
            val cleanStamp = expectedStamp.trim()
            val currentStamp = runCatching { stampFile.readText().trim() }.getOrNull()
            if (cleanStamp.isNotEmpty() && currentStamp == cleanStamp && targetFile.isFile && targetFile.canExecute()) {
                return false
            }
            targetFile.parentFile?.mkdirs()
            val tempBin = File(targetFile.parentFile, "${targetFile.name}.tmp")
            val tempStamp = File(stampFile.parentFile, "${stampFile.name}.tmp")
            try {
                openBinary().use { input ->
                    tempBin.outputStream().use { out -> input.copyTo(out) }
                }
                tempBin.setReadable(true, false)
                tempBin.setExecutable(true, false)
                if (!tempBin.renameTo(targetFile)) {
                    tempBin.copyTo(targetFile, overwrite = true)
                    targetFile.setReadable(true, false)
                    targetFile.setExecutable(true, false)
                    tempBin.delete()
                }
                if (cleanStamp.isNotEmpty()) {
                    tempStamp.writeText(cleanStamp)
                    if (!tempStamp.renameTo(stampFile)) {
                        tempStamp.copyTo(stampFile, overwrite = true)
                        tempStamp.delete()
                    }
                }
                return true
            } catch (failed: Throwable) {
                tempBin.delete()
                tempStamp.delete()
                throw failed
            }
        }
    }
}
