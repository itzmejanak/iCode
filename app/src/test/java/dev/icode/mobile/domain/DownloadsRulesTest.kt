package dev.icode.mobile.domain

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsRulesTest {
    private val empty = ICodeStateHolder.emptySnapshot()

    @Test fun `empty snapshot has no downloads and zero active count`() {
        assertTrue(DownloadsRules.of(empty).isEmpty())
        assertEquals(0, DownloadsRules.activeCount(empty))
    }

    @Test fun `aggregates runtime, 1-by-1 tools, app update, git clone and active count cleanly`() {
        val toolsWork = RuntimeToolWork(
            action = RuntimeToolAction.Install,
            tools = listOf(RuntimeTools.Git, RuntimeTools.SshClient, RuntimeTools.AndroidSdk),
            setup = ToolSetupProgress("Installing SDK Platform 36", fraction = 0.6f, cancellable = true),
            activeToolId = RuntimeTools.AndroidSdk.id,
            completedIds = setOf(RuntimeTools.Git.id, RuntimeTools.SshClient.id),
            log = listOf("$ sdkmanager --install platforms;android-36"),
        )
        val snapshot = empty.copy(
            runtime = RuntimeState.Downloading(50L, 100L, "Downloading Ubuntu 24.04"),
            runtimeTools = RuntimeToolsState(work = toolsWork),
            web = WebState(
                update = UpdateCheck.Downloading("0.4.0", 11L, 22L, "https://example.com/app.apk", "abc", false),
            ),
            cloneName = "icode-web",
            gitOperation = GitOperationState.Running(GitTransferLabel.CLONING, GitProgress("Receiving objects", 0.4f)),
        )

        val entries = DownloadsRules.of(snapshot)
        assertEquals(4, entries.size)
        assertEquals(4, DownloadsRules.activeCount(snapshot))

        val toolsEntry = entries.first { it.kind == DownloadKind.Tools }
        assertEquals("Installing Android SDK · 3 of 3", toolsEntry.title)
        assertEquals(ICodeIntent.CancelRuntimeTools, toolsEntry.cancelIntent)
        assertEquals(listOf("$ sdkmanager --install platforms;android-36"), toolsEntry.terminalLog)

        val updateEntry = entries.first { it.kind == DownloadKind.AppUpdate }
        assertEquals("iCode 0.4.0 Update", updateEntry.title)
        assertEquals("50%", updateEntry.readout)
        assertEquals(WebIntent.CancelUpdateDownload, updateEntry.cancelIntent)
    }

    @Test fun `a voice model is a download like the others, and can be tried again`() {
        val voice = empty.voice
        fun with(download: LocalModelDownloadState) = empty.copy(voice = voice.copy(localModels = voice.localModels.copy(downloads = listOf(download))))
        val coming = DownloadsRules.of(with(LocalModelDownloadState(LocalModelCatalog.ENGLISH_STT, 0.5f, "Downloading TinyASR…", totalMb = 40))).single()
        assertEquals("Downloading TinyASR", coming.title)
        assertEquals("20 of 40 MB", coming.subtitle)
        assertEquals(LocalModelIntent.CancelDownload(LocalModelCatalog.ENGLISH_STT), coming.cancelIntent)
        val failed = DownloadsRules.of(with(LocalModelDownloadState(LocalModelCatalog.ENGLISH_STT, error = "No connection"))).single()
        assertEquals(DownloadStatus.Failed, failed.status)
        assertEquals("No connection", failed.subtitle)
        assertEquals(LocalModelIntent.Download(LocalModelCatalog.ENGLISH_STT), failed.actionIntent)
    }

    @Test fun `verified app update appears ready with Install APK and does not inflate active count`() {
        val snapshot = empty.copy(
            web = WebState(
                update = UpdateCheck.ReadyToInstall("0.4.0", "/tmp/icode.apk", "https://example.com/app.apk", "abc", false),
            ),
        )
        val entry = DownloadsRules.of(snapshot).single()
        assertEquals(DownloadStatus.Ready, entry.status)
        assertEquals("Install APK", entry.actionLabel)
        assertEquals(WebIntent.InstallDownloadedUpdate, entry.actionIntent)
        assertEquals(0, DownloadsRules.activeCount(snapshot))
    }
}
