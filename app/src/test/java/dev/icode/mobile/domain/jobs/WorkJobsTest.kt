package dev.icode.mobile.domain.jobs

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitProgress
import dev.icode.mobile.domain.GitTransfer
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.RuntimeInstallReason
import dev.icode.mobile.domain.RuntimeInventory
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.RuntimeToolsState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.ToolSetupProgress
import dev.icode.mobile.domain.UpdateCheck
import dev.icode.mobile.domain.WebIntent
import dev.icode.mobile.domain.WebState
import dev.icode.mobile.domain.WorkTask
import dev.icode.mobile.domain.files.FileTask
import dev.icode.mobile.domain.setup.SetupNetwork
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.domain.setup.SetupState
import dev.icode.mobile.domain.setup.SetupWishes
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkJobsTest {
    private val empty = ICodeStateHolder.emptySnapshot()
    private val clone = ICodeIntent.CloneRepository("https://example.com/icode-web.git", "icode-web", "main")
    private val cloning = empty.copy(
        gitTransfer = GitTransfer("icode-web", null, clone),
        gitOperation = GitOperationState.Running(GitTransferLabel.CLONING, GitProgress("Receiving objects", 0.4f)),
    )

    private fun one(snapshot: ICodeSnapshot) = WorkJobs.of(snapshot).single()

    @Test fun `nothing at work is no job`() {
        assertTrue(WorkJobs.of(empty).isEmpty())
        assertEquals(0, WorkJobs.active(empty))
    }

    @Test fun `all kinds of work are jobs of one form`() {
        val tools = RuntimeToolWork(
            action = RuntimeToolAction.Install,
            tools = listOf(RuntimeTools.Git, RuntimeTools.SshClient, RuntimeTools.AndroidSdk),
            setup = ToolSetupProgress("Installing SDK Platform 36", fraction = 0.6f, cancellable = true),
            activeToolId = RuntimeTools.AndroidSdk.id,
            completedIds = setOf(RuntimeTools.Git.id, RuntimeTools.SshClient.id),
            log = listOf("$ sdkmanager --install platforms;android-36"),
        )
        val snapshot = cloning.copy(
            runtime = RuntimeState.Downloading(12 * MIB, 30 * MIB, "Downloading Ubuntu 24.04"),
            runtimeTools = RuntimeToolsState(work = tools),
            web = WebState(update = UpdateCheck.Downloading("1.6.0", 11 * MIB, 22 * MIB, "https://example.com/app.apk", "abc", false)),
        )
        val jobs = WorkJobs.of(snapshot)
        assertEquals(
            listOf("Setting up Linux" to "12 of 30 MB", "Installing Android SDK, 3 of 3" to "Installing SDK Platform 36", "Downloading iCode 1.6.0" to "11 of 22 MB", "Cloning icode-web" to "Receiving objects"),
            jobs.map { it.title to it.words },
        )
        assertEquals(4, WorkJobs.active(snapshot))
        assertEquals(listOf(null, ICodeIntent.CancelRuntimeTools, WebIntent.CancelUpdateDownload, ICodeIntent.CancelGitTransfer), jobs.map { it.stop })
        assertEquals(tools.log, jobs[1].output)
        assertEquals("40%", jobs.last().readout)
    }

    @Test fun `Linux says why it is set up again, and what did not work`() {
        fun title(reason: RuntimeInstallReason, state: RuntimeState) = one(empty.copy(runtime = state, runtimeInstallReason = reason)).title
        val coming = RuntimeState.Downloading(1, 2, "")
        assertEquals("Repairing Linux", title(RuntimeInstallReason.Repair, coming))
        assertEquals("Starting fresh", title(RuntimeInstallReason.Reset, coming))
        val failed = one(empty.copy(runtime = RuntimeState.Failed("write failed: No space left on device"), runtimeInstallReason = RuntimeInstallReason.Repair))
        assertEquals("Linux was not repaired", failed.title)
        assertEquals("Not enough free space", failed.words)
        assertEquals(JobStep("Retry", ICodeIntent.RepairRuntime), failed.next)
        assertTrue("its own words stay in the sheet", failed.output.last().endsWith("No space left on device"))
        assertNull(one(empty.copy(runtime = RuntimeState.Failed("Not this phone", recoverable = false))).next)
    }

    @Test fun `a clone that is there opens as a workspace, or shows where it went in one`() {
        fun done(into: String?, branch: String?) = one(
            cloning.copy(
                gitTransfer = GitTransfer("icode-web", null, clone.copy(into = into)),
                gitOperation = GitOperationState.Succeeded(GitTransferLabel.CLONING, location = "/w/icode-web", branch = branch),
            ),
        )
        assertEquals("On main" to JobStep("Open", ICodeIntent.OpenWorkspace("/w/icode-web")), done(null, "main").let { it.words to it.next })
        assertEquals("In Workspaces", done(null, null).words)
        assertEquals("In tools, on main" to JobStep("Show", ICodeIntent.ShowInFiles("/w/icode-web")), done("/w/app/tools", "main").let { it.words to it.next })
    }

    @Test fun `a clone that failed keeps its name, says why, and is asked for again as it was`() {
        val failed = cloning.copy(
            gitOperation = GitOperationState.Failed(GitTransferLabel.CLONING, "unable to access 'https://x/': Could not resolve host: x"),
            // The form was filled in for another one since.
            cloneName = "other",
        )
        val job = one(failed)
        assertEquals("icode-web was not cloned", job.title)
        assertEquals("Server not reached", job.words)
        assertEquals(JobStep("Retry", clone), job.next)
        assertEquals(ICodeIntent.DismissGitTransfer, job.putAway)
        assertEquals(BackgroundPlace.Clone, job.place)
        assertEquals(0, WorkJobs.active(failed))
    }

    @Test fun `why Git did not get through is said in a few words`() {
        fun why(reason: String, vararg output: String, network: SetupNetwork = SetupNetwork.Free) = one(
            empty.copy(
                gitTransfer = GitTransfer("app", null, ICodeIntent.PullRemote()), setup = SetupState(loaded = true, network = network),
                gitOperation = GitOperationState.Failed(GitTransferLabel.PULLING, reason, output.toList()),
            ),
        ).words
        val unreachable = "unable to access 'https://nowhere.invalid/a/b.git/': Could not resolve host: nowhere.invalid"
        assertEquals("the phone is online, so it is the server", "Server not reached", why(unreachable))
        assertEquals("No internet", why(unreachable, network = SetupNetwork.None))
        assertEquals("It needs an account", why("could not read Username for 'https://github.com': terminal prompts disabled"))
        assertEquals("It needs an account", why("unable to access 'https://x/': The requested URL returned error: 403"))
        assertEquals("No such repository", why("repository 'https://gitlab.com/a/b/' not found"))
        assertEquals("The remote is ahead", why("failed to push some refs to 'origin'", " ! [rejected]        main -> main (fetch first)"))
        assertEquals("Your changes are in the way", why("Aborting", "error: Your local changes to the following files would be overwritten by merge:", "  a.kt"))
        assertEquals("Not enough free space", why("write error: No space left on device"))
        assertEquals("as Git said it", "something else", why("something else"))
    }

    @Test fun `a push that failed after its commit is only pushed again`() {
        val asked = GitTransfer("app", "/w/app", ICodeIntent.CommitAndPush("Fix"), pushUpstream = true, pushBranch = "feature")
        val job = one(empty.copy(gitTransfer = asked, gitOperation = GitOperationState.Failed(GitTransferLabel.PUSHING, "rejected")))
        assertEquals("Push did not work" to "rejected", job.title to job.words)
        assertEquals(ICodeIntent.PushRemote("/w/app", setUpstream = true, branch = "feature"), job.next?.intent)
        assertEquals(ICodeIntent.DismissGitTransfer, job.putAway)
        assertEquals(BackgroundPlace.Sync, job.place)
    }

    @Test fun `what iCode fetched by itself is a job while it runs, and no failed one`() {
        val own = GitTransfer("app", "/w/app", ICodeIntent.FetchRemote(automatic = true))
        assertEquals("Fetching app", one(empty.copy(gitTransfer = own, gitOperation = GitOperationState.Running(GitTransferLabel.FETCHING))).title)
        val failed = GitOperationState.Failed(GitTransferLabel.FETCHING, "offline")
        assertTrue(WorkJobs.of(empty.copy(gitTransfer = own, gitOperation = failed)).isEmpty())
        assertEquals("Fetch did not work", one(empty.copy(gitTransfer = own.copy(asked = ICodeIntent.FetchRemote()), gitOperation = failed)).title)
    }

    @Test fun `tools that failed are asked for again with the licences accepted then, and no others`() {
        val failed = RuntimeToolWork(RuntimeToolAction.Install, listOf(RuntimeTools.SshClient), failure = "E: Unable to fetch", accepted = setOf("a-licence"))
        val state = RuntimeToolsState(RuntimeInventory(setOf("git")), work = failed)
        val here = RuntimeTools.all.filter(state::isInstalled).map { it.id }.toSet()
        val job = one(empty.copy(runtimeTools = state))
        assertEquals("SSH client was not installed", job.title)
        assertEquals(ICodeIntent.ApplyRuntimeTools(here + RuntimeTools.SshClient.id, setOf("a-licence")), job.next?.intent)
        assertEquals(ICodeIntent.DismissRuntimeTools, job.putAway)
        // A setup asked for them: its part goes on, with what comes after.
        val wished = empty.copy(runtimeTools = state, setup = SetupState(loaded = true, wishes = SetupWishes(tools = setOf(RuntimeTools.SshClient.id))))
        assertEquals(SetupIntent.Retry(SetupPart.Tools), one(wished).next?.intent)
        val removing = one(empty.copy(runtimeTools = state.copy(work = failed.copy(action = RuntimeToolAction.Remove))))
        assertEquals("SSH client was not removed", removing.title)
        assertEquals(here - RuntimeTools.SshClient.id, (removing.next?.intent as ICodeIntent.ApplyRuntimeTools).chosen)
    }

    @Test fun `an agent is installed, updated or removed`() {
        fun agent(job: AgentInstallJob) = one(empty.copy(codingAgents = CodingAgentsState(statuses = mapOf(CodingAgentKind.Codex to CodingAgentStatus(CodingAgentKind.Codex, installJob = job)))))
        val running = agent(AgentInstallJob("update", running = true))
        assertEquals("Updating Codex", running.title)
        assertNull(running.putAway)
        val failed = agent(AgentInstallJob("install", running = false, exitCode = 1, logLines = listOf("dial tcp: no such host")))
        assertEquals("Codex was not installed" to "No internet", failed.title to failed.words)
        assertEquals(CodingAgentIntent.InstallAgent(CodingAgentKind.Codex, update = false), failed.next?.intent)
        assertEquals(CodingAgentIntent.DismissInstallJob(CodingAgentKind.Codex), failed.putAway)
        val failedUpdate = agent(AgentInstallJob("update", running = false, exitCode = 1))
        assertEquals(CodingAgentIntent.DismissInstallJob(CodingAgentKind.Codex), failedUpdate.putAway)
        val stays = agent(AgentInstallJob("uninstall", running = false, exitCode = 1))
        assertEquals("Codex was not removed", stays.title)
        assertNull("a removal is asked for on its page", stays.next)
        assertEquals(CodingAgentIntent.DismissInstallJob(CodingAgentKind.Codex), stays.putAway)
    }

    @Test fun `a voice model waits its turn, comes, and can be tried again`() {
        val voice = empty.voice
        fun of(download: LocalModelDownloadState) = one(empty.copy(voice = voice.copy(localModels = voice.localModels.copy(downloads = listOf(download)))))
        val id = LocalModelCatalog.ENGLISH_STT
        val coming = of(LocalModelDownloadState(id, 0.5f, "Downloading TinyASR…", totalMb = 40))
        assertEquals("Downloading TinyASR" to "20 of 40 MB", coming.title to coming.words)
        assertEquals(LocalModelIntent.CancelDownload(id), coming.stop)
        assertEquals(JobState.Waiting, of(LocalModelDownloadState(id, waiting = true)).state)
        val failed = of(LocalModelDownloadState(id, error = "No connection"))
        assertEquals("TinyASR was not downloaded", failed.title)
        assertEquals(LocalModelIntent.Download(id), failed.next?.intent)
        assertNull(failed.stop)
    }

    @Test fun `an update that is here waits for Install, and is no work any more`() {
        val snapshot = empty.copy(web = WebState(update = UpdateCheck.ReadyToInstall("1.6.0", "/tmp/icode.apk", "https://example.com/app.apk", "abc", false)))
        val job = one(snapshot)
        assertEquals(JobState.Ready, job.state)
        assertEquals("iCode 1.6.0 is ready", job.title)
        assertEquals(JobStep("Install", WebIntent.InstallDownloadedUpdate), job.next)
        assertNull(job.putAway)
        assertEquals(0, WorkJobs.active(snapshot))
        val downloading = one(empty.copy(web = WebState(update = UpdateCheck.Downloading("1.6.0", 1, 2, "https://example.com/app.apk", "abc", false))))
        assertNull(downloading.putAway)
        val offer = UpdateCheck.Available("1.6.0", "https://example.com/app.apk", "abc", false)
        val failed = one(empty.copy(web = WebState(update = UpdateCheck.Failed("offline", offer))))
        assertEquals(WebIntent.DismissUpdateFailure, failed.putAway)
    }

    @Test fun `files are said by what is done to them, one or several`() {
        fun task(what: FileTask, subject: String, failure: String? = null) =
            one(empty.copy(tasks = listOf(WorkTask(3, what.title, subject, done = 212, total = 640, failure = failure, running = what.running(subject), stopped = what.stopped(subject)))))
        val copying = task(FileTask.Copy, "RevPlayer")
        assertEquals("Copying RevPlayer" to "212 of 640 files", copying.title to copying.words)
        assertEquals("Moving 3 items to Trash", task(FileTask.Trash, "3 items").title)
        val failed = task(FileTask.Copy, "3 items", "No space left on device")
        assertEquals("3 items were not copied" to "Not enough free space", failed.title to failed.words)
        assertEquals(ICodeIntent.DismissTask(3), failed.putAway)
        assertTrue("one that ends at once shows nothing", WorkJobs.of(empty.copy(tasks = listOf(WorkTask(4, "Renaming…", "a", quiet = true)))).isEmpty())
    }

    private companion object {
        const val MIB = 1024L * 1024
    }
}
