package dev.icode.mobile.capture

import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitProgress
import dev.icode.mobile.domain.GitTransfer
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.ManagedProcess
import dev.icode.mobile.domain.ManagedProcessState
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.UpdateCheck
import dev.icode.mobile.domain.WorkspaceSummary
import dev.icode.mobile.domain.files.FileStep
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.files.TrashedItem
import dev.icode.mobile.domain.notices.AssistantNotices
import dev.icode.mobile.domain.notices.FileNotices
import dev.icode.mobile.domain.notices.GitNotices
import dev.icode.mobile.domain.notices.Notice
import dev.icode.mobile.domain.notices.NoticePlace
import dev.icode.mobile.domain.notices.WebNotices
import dev.icode.mobile.domain.setup.SetupNetwork
import dev.icode.mobile.domain.setup.SetupState
import java.time.LocalDate
import java.time.ZoneId

/** Home with each kind of news at its foot, and something going on in every other workspace. */
internal object CaptureNews {
    private const val DRIVER = "/workspace/storage-driver"
    private const val SITE = "/workspace/web-site"
    private val clone = GitTransfer("icode-web", null, ICodeIntent.CloneRepository("https://github.com/sam-r/icode-web", "icode-web"))

    fun snapshot(of: ICodeSnapshot, name: String): ICodeSnapshot? {
        val home = of.copy(
            recoverableDrafts = emptyList(),
            setup = SetupState(loaded = true),
            workspaces = of.workspaces.take(2) + WorkspaceSummary("web-site", SITE, "main", System.currentTimeMillis() - 10_800_000) + of.workspaces.drop(2),
            assistant = of.assistant.copy(turn = AssistantTurn(DRIVER, "storage-driver", "s1", "Thinking…")),
            codingAgents = of.codingAgents.copy(activeAgent = CodingAgentKind.Claude),
            processes = listOf(ManagedProcess("p1", SITE, "vite", "npm run dev", SITE, 1, ManagedProcessState.Running, listOf(5173))),
        )
        return when (name) {
            "home" -> home
            "home-empty" -> of.copy(workspaces = emptyList(), recoverableDrafts = emptyList(), setup = home.setup)
            "home-loading" -> of.copy(workspaces = emptyList(), workspacesLoaded = false, recoverableDrafts = emptyList(), setup = home.setup)
            "notices" -> home.copy(activeWorkspace = "web-site", activeWorkspaceLocation = SITE, notices = notices(), recoverableDrafts = of.recoverableDrafts)
            "notices-hidden" -> home.copy(notices = notices(), systemAccess = of.systemAccess?.copy(notifications = false))
            "notices-none" -> home.copy(notices = emptyList())
            "news-question" -> home.copy(assistant = home.assistant.copy(pause = AssistantPause(AssistantPause.Kind.StepLimit, "")))
            "news-failed" -> home.copy(
                gitTransfer = clone, setup = home.setup.copy(network = SetupNetwork.None),
                gitOperation = GitOperationState.Failed(GitTransferLabel.CLONING, "unable to access 'https://github.com/sam-r/icode-web/': Could not resolve host: github.com"),
            )
            "news-lost" -> home.copy(recoverableDrafts = of.recoverableDrafts)
            "news-running" -> home.copy(gitTransfer = clone, gitOperation = GitOperationState.Running(GitTransferLabel.CLONING, GitProgress("Receiving objects", 0.44f)))
            "news-deleted" -> home.copy(
                notices = listOf(FileNotices.changed("Moved legacy-plugin to Trash", null, listOf(FileStep.Trashed("t1", "/workspace/legacy-plugin"))).copy(id = "n1", at = Long.MAX_VALUE / 2)),
                explorer = of.explorer.copy(trash = listOf(TrashedItem("t1", "legacy-plugin", "/workspace/legacy-plugin", "/workspace/legacy-plugin", "/trash/t1", StoragePlace.Private, 0, folder = true, bytes = null, workspace = true))),
            )
            "news-update" -> home.copy(web = of.web.copy(update = UpdateCheck.Available("1.6.0", "https://example.invalid/icode.apk", "", required = false)))
            "news-linux" -> home.copy(runtime = RuntimeState.NotInstalled(""), assistant = of.assistant, processes = emptyList())
            else -> null
        }
    }

    /** What iCode said today, yesterday and before, in its own words. */
    private fun notices(): List<Notice> {
        fun at(days: Long, hour: Int, minute: Int) = LocalDate.now().minusDays(days).atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val site = NoticePlace("web-site", SITE, branch = "main", remote = "origin/main")
        val driver = NoticePlace("storage-driver", DRIVER)
        return listOf(
            GitNotices.transferFailed(GitTransferLabel.PUSHING, "", listOf(" ! [rejected]        main -> main (fetch first)"), GitNotices.Target("main", "origin/main", "origin"), site).copy(id = "s1", at = at(0, 10, 42)),
            AssistantNotices.finished("Claude Code", driver).copy(id = "s2", at = at(0, 9, 58)),
            GitNotices.cloned("storage-driver", "https://github.com/sam-r/storage-driver", DRIVER, away = false).copy(id = "s3", at = at(1, 17, 5), read = true),
            FileNotices.changed("Moved photos to Trash", NoticePlace("This phone"), listOf(FileStep.Trashed("t2", "/sdcard/photos"))).copy(id = "s4", at = at(1, 16, 20), read = true),
            WebNotices.fromWebsite("s5", at(4, 9, 0), "info", "What is new in iCode 1.5.1", "The assistant listens while other apps play sound.", "https://icode.dev/changelog", null).copy(read = true),
        )
    }
}
