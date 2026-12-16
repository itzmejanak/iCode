package dev.icode.mobile.data.phone.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import dev.icode.mobile.BuildConfig
import dev.icode.mobile.data.phone.PhoneCapture
import dev.icode.mobile.domain.phone.PhoneShot
import dev.icode.mobile.domain.phone.ShizukuState
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku

/**
 * Shizuku, as iCode uses it (docs/voice-and-phone-control.md): its state, read live; the user's
 * permission, asked once; and elevated shell execution. Uses [ShellUserService] when available and
 * falls back automatically to `IShizukuService.newProcess` on OEM Android 14+ ROMs (e.g. Transsion
 * XOS, HyperOS, MediaTek) where Shizuku's `UserService` starter crashes inside `LoadedApk.makeApplicationInner`.
 */
internal class ShizukuShell(private val context: Context) {
    /** What a command left: its exit code, its output, and the start of its errors. */
    class Result(val exit: Int, val output: ByteArray, val error: String) {
        val ok: Boolean get() = exit == 0
        val text: String get() = output.toString(Charsets.UTF_8)
    }

    private val lock = Mutex()
    @Volatile private var binder: IBinder? = null

    /** Shizuku server binder for which `UserService` already failed to start (avoids repeated bind stalls). */
    @Volatile private var failedUserServiceBinder: IBinder? = null

    private val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellUserService::class.java.name))
        .daemon(false)
        .processNameSuffix("shell")
        // A stable tag: R8 renames the class, and Shizuku would take it for another service.
        .tag("icode-shell")
        .version(BuildConfig.VERSION_CODE)
        .debuggable(BuildConfig.DEBUG)

    /** Shizuku as it is now; Sui (Shizuku inside a root manager) answers as running without the app. */
    fun state(): ShizukuState {
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            return if (installed()) ShizukuState.NotRunning else ShizukuState.NotInstalled
        }
        if (runCatching { Shizuku.isPreV11() || Shizuku.getVersion() < MIN_VERSION }.getOrDefault(true)) return ShizukuState.TooOld
        return if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) ShizukuState.Ready else ShizukuState.NotAllowed
    }

    /** Asks the user to allow iCode in Shizuku; [answered] hears whether they did. */
    fun requestPermission(answered: (Boolean) -> Unit) {
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != REQUEST) return
                Shizuku.removeRequestPermissionResultListener(this)
                answered(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        Shizuku.requestPermission(REQUEST)
    }

    /** [command] run by the shell; null when Shizuku is not ready. */
    suspend fun run(command: String): Result? {
        if (state() != ShizukuState.Ready) return null
        callUserService(ShellUserService.RUN, { writeString(command) }) { reply ->
            Result(reply.readInt(), reply.createByteArray() ?: ByteArray(0), reply.readString().orEmpty())
        }?.let { return it }
        return runViaRemoteProcess(command, MAX_OUTPUT)
    }

    /** The screen as the shell captures it, ready for the model; null when Shizuku is not ready or capture failed. */
    suspend fun screenshot(): PhoneShot? {
        if (state() != ShizukuState.Ready) return null
        callUserService(ShellUserService.SCREENSHOT, {}) { reply ->
            val jpeg = reply.createByteArray()
            val width = reply.readInt()
            val height = reply.readInt()
            val scale = reply.readFloat()
            jpeg?.let { PhoneShot(it, width, height, scale) }
        }?.let { return it }
        val raw = runViaRemoteProcess("screencap -p", MAX_PNG)?.takeIf { it.ok }?.output ?: return null
        return withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(raw, 0, raw.size)?.let { bmp ->
                try {
                    PhoneCapture.shrink(bmp)
                } finally {
                    bmp.recycle()
                }
            }
        }
    }

    /** Turns iCode's accessibility service on, restricted settings allowed first: one tap instead of Android's walk. */
    suspend fun turnOnService(component: String): Boolean {
        // Android 13's guard on apps installed from a file; older versions have no such op, and refuse it.
        run("appops set ${context.packageName} ACCESS_RESTRICTED_SETTINGS allow")
        val enabled = run("settings get secure enabled_accessibility_services")?.takeIf { it.ok }?.text?.trim() ?: return false
        val services = enabled.split(':').filter { it.isNotBlank() && it != "null" }
        val list = (services.filterNot { it.equals(component, ignoreCase = true) } + component).joinToString(":")
        val quoted = list.replace("'", "'\\''")
        return run("settings put secure enabled_accessibility_services '$quoted' && settings put secure accessibility_enabled 1")?.ok == true
    }

    /** Taps, swipes and keys as the shell's `input`, where accessibility is refused. */
    suspend fun input(arguments: String): Boolean = run("input $arguments")?.ok == true

    private suspend fun <T> callUserService(code: Int, write: Parcel.() -> Unit, read: (Parcel) -> T): T? {
        val service = bound() ?: return null
        return withContext(Dispatchers.IO) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShellUserService.DESCRIPTOR)
                data.write()
                service.transact(code, data, reply, 0)
                reply.readException()
                read(reply)
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (_: Exception) {
                // The shell process went away: retry or fall back next time.
                binder = null
                null
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    private suspend fun bound(): IBinder? = lock.withLock {
        binder?.takeIf { it.pingBinder() }?.let { return@withLock it }
        val serverBinder = runCatching { Shizuku.getBinder() }.getOrNull() ?: return@withLock null
        if (failedUserServiceBinder === serverBinder) return@withLock null

        var connection: ServiceConnection? = null
        val connected = withTimeoutOrNull(USER_SERVICE_BIND_MILLIS) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<IBinder?> { waiting ->
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                            binder = service
                            if (waiting.isActive) waiting.resume(service)
                        }

                        override fun onServiceDisconnected(name: ComponentName?) {
                            binder = null
                        }
                    }
                    connection = conn
                    runCatching { Shizuku.bindUserService(args, conn) }.onFailure {
                        if (waiting.isActive) waiting.resume(null)
                    }
                }
            }
        }
        if (connected == null) {
            failedUserServiceBinder = serverBinder
            connection?.let { conn -> runCatching { Shizuku.unbindUserService(args, conn, true) } }
        }
        connected
    }

    /**
     * Direct `IShizukuService.newProcess` fallback: runs inside `shizuku_server` without spawning
     * `app_process` or invoking `LoadedApk.makeApplicationInner`, working reliably across OEM ROMs.
     */
    private suspend fun runViaRemoteProcess(command: String, maxBytes: Int): Result? = withContext(Dispatchers.IO) {
        val server = runCatching { Shizuku.getBinder()?.let(IShizukuService.Stub::asInterface) }.getOrNull() ?: return@withContext null
        val remote = runCatching { server.newProcess(arrayOf("sh", "-c", command), null, null) }.getOrNull() ?: return@withContext null
        try {
            coroutineScope {
                val outJob = async(Dispatchers.IO) {
                    remote.inputStream?.let { pfd ->
                        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { readBounded(it, maxBytes) }
                    } ?: ByteArray(0)
                }
                val errJob = async(Dispatchers.IO) {
                    remote.errorStream?.let { pfd ->
                        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { readBounded(it, MAX_ERROR).toString(Charsets.UTF_8) }
                    }.orEmpty()
                }
                runCatching { remote.outputStream?.close() }
                val finished = runCatching { remote.waitForTimeout(TIMEOUT_SECONDS, "SECONDS") }.getOrDefault(false)
                if (!finished) runCatching { remote.destroy() }
                val exit = if (finished) runCatching { remote.exitValue() }.getOrDefault(-1) else -1
                Result(exit, outJob.await(), errJob.await())
            }
        } catch (stopped: CancellationException) {
            runCatching { remote.destroy() }
            throw stopped
        } catch (_: Exception) {
            runCatching { remote.destroy() }
            null
        }
    }

    private fun readBounded(input: InputStream, max: Int): ByteArray {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(CHUNK)
        while (buffer.size() < max) {
            val read = input.read(chunk, 0, minOf(CHUNK, max - buffer.size()))
            if (read < 0) break
            buffer.write(chunk, 0, read)
        }
        return buffer.toByteArray()
    }

    private fun installed(): Boolean =
        runCatching { context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0) }.isSuccess

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

        /** Shizuku's UserService is stable from API 11 (its own README). */
        private const val MIN_VERSION = 11
        private const val REQUEST = 0x1c0d
        private const val USER_SERVICE_BIND_MILLIS = 2_000L
        private const val MAX_OUTPUT = 512 * 1024
        private const val MAX_PNG = 64 * 1024 * 1024
        private const val MAX_ERROR = 4_000
        private const val CHUNK = 8192
        private const val TIMEOUT_SECONDS = 20L
    }
}
