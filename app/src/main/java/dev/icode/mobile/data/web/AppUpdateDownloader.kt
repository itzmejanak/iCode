package dev.icode.mobile.data.web

import android.content.Context
import dev.icode.mobile.data.android.ApkInstaller
import dev.icode.mobile.data.io.DigestAlgorithm
import dev.icode.mobile.data.runtime.Checksum
import dev.icode.mobile.data.runtime.PinnedDownload
import dev.icode.mobile.data.runtime.PinnedFile
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.UpdateCheck
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Downloads and verifies an available iCode release APK in-app using [PinnedDownload], then hands
 * the verified file to [ApkInstaller]. Shown live in Downloads, About, and Android's shade.
 */
internal class AppUpdateDownloader(
    context: Context,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val installer = ApkInstaller(appContext)
    @Volatile private var activeJob: Job? = null

    fun start() {
        val now = stateHolder.current.web.update
        val available = now as? UpdateCheck.Available ?: (now as? UpdateCheck.Failed)?.offer ?: return
        if (activeJob?.isActive == true) return
        val dir = File(appContext.cacheDir, "updates").apply { mkdirs() }
        val safeName = available.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(dir, "icode-$safeName.apk")
        val pinned = PinnedFile(
            url = available.downloadUrl,
            bytes = null,
            checksum = Checksum(DigestAlgorithm.Sha256, available.sha256.lowercase()),
        )
        activeJob = scope.launch(Dispatchers.IO) {
            try {
                if (available.sha256.isNotBlank() && PinnedDownload.isVerified(target, pinned)) {
                    publish(
                        UpdateCheck.ReadyToInstall(
                            versionName = available.versionName,
                            filePath = target.absolutePath,
                            downloadUrl = available.downloadUrl,
                            sha256 = available.sha256,
                            required = available.required,
                        ),
                    )
                    return@launch
                }
                target.delete()
                publish(
                    UpdateCheck.Downloading(
                        versionName = available.versionName,
                        receivedBytes = 0L,
                        totalBytes = -1L,
                        downloadUrl = available.downloadUrl,
                        sha256 = available.sha256,
                        required = available.required,
                    ),
                )
                PinnedDownload.download(pinned, target) { received, total ->
                    publish(
                        UpdateCheck.Downloading(
                            versionName = available.versionName,
                            receivedBytes = received,
                            totalBytes = total,
                            downloadUrl = available.downloadUrl,
                            sha256 = available.sha256,
                            required = available.required,
                        ),
                    )
                }
                publish(
                    UpdateCheck.ReadyToInstall(
                        versionName = available.versionName,
                        filePath = target.absolutePath,
                        downloadUrl = available.downloadUrl,
                        sha256 = available.sha256,
                        required = available.required,
                    ),
                )
            } catch (_: CancellationException) {
                target.delete()
                publish(available)
            } catch (error: Throwable) {
                target.delete()
                publish(UpdateCheck.Failed(error.message?.takeIf(String::isNotBlank) ?: "Update download failed", available))
            }
        }
    }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
    }

    fun install() {
        val ready = stateHolder.current.web.update as? UpdateCheck.ReadyToInstall ?: return
        val file = File(ready.filePath)
        if (!file.isFile) {
            publish(UpdateCheck.Available(ready.versionName, ready.downloadUrl, ready.sha256, ready.required))
            return
        }
        scope.launch(Dispatchers.IO) {
            runCatching { installer.install(file) }.onFailure { error ->
                if (error is CancellationException) throw error
                publish(UpdateCheck.Failed(error.message?.takeIf(String::isNotBlank) ?: "Could not start installer"))
            }
        }
    }

    private fun publish(update: UpdateCheck) {
        stateHolder.update { it.copy(web = it.web.copy(update = update)) }
    }
}
