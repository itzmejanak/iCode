package dev.icode.mobile.domain

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundWorkRulesTest {
    private val empty = ICodeStateHolder.emptySnapshot()

    private fun task(id: Long, done: Long = 0, total: Long? = null, item: String? = null, cancellable: Boolean = false, failure: String? = null) =
        WorkTask(id, "Deleting…", "node_modules", item, done, total, cancellable, failure)

    @Test fun `nothing running is nothing to carry`() {
        assertTrue(BackgroundWorkRules.of(empty).isEmpty())
    }

    @Test fun `a task says its counts, its item, and the Cancel it allows`() {
        val item = BackgroundWorkRules.of(empty.copy(tasks = listOf(task(12, 1207, 11813, "node_modules/a/b.js", cancellable = true)))).single()
        assertEquals("task:12", item.key)
        assertEquals("Deleting node_modules (1207 / 11813)", item.heading)
        assertEquals("node_modules/a/b.js", item.detail)
        assertEquals(ICodeIntent.CancelTask(12), item.cancel)
        assertEquals(BackgroundPlace.Task(12), item.place)
    }

    @Test fun `while counting it says so, and a delete has no Cancel`() {
        val item = BackgroundWorkRules.of(empty.copy(tasks = listOf(task(3)))).single()
        assertEquals("Deleting node_modules", item.heading)
        assertEquals("Counting…", item.detail)
        assertNull(item.fraction)
        assertNull(item.cancel)
    }

    @Test fun `a failed task is not carried, its sheet and its notice saying why`() {
        assertTrue(BackgroundWorkRules.of(empty.copy(tasks = listOf(task(4, failure = "Permission denied")))).isEmpty())
    }

    @Test fun `a clone is carried with Git's phase and share, and opens its own page`() {
        val snapshot = empty.copy(
            gitTransfer = GitTransfer("icode", null, ICodeIntent.CloneRepository("https://example.com/icode", "icode")),
            gitOperation = GitOperationState.Running(GitTransferLabel.CLONING, GitProgress("Receiving objects", 0.45f)),
        )
        val item = BackgroundWorkRules.of(snapshot).single()
        assertEquals("Cloning icode 45%", item.heading)
        assertEquals("Receiving objects", item.detail)
        assertEquals(ICodeIntent.CancelGitTransfer, item.cancel)
        assertEquals(BackgroundPlace.Clone, item.place)
    }

    @Test fun `a pull opens the sync page, and a finished transfer is not carried`() {
        val pull = GitTransfer("app", "/w/app", ICodeIntent.PullRemote())
        val pulling = empty.copy(gitTransfer = pull, gitOperation = GitOperationState.Running(GitTransferLabel.PULLING))
        assertEquals(BackgroundPlace.Sync, BackgroundWorkRules.of(pulling).single().place)
        val done = empty.copy(gitTransfer = pull, gitOperation = GitOperationState.Succeeded(GitTransferLabel.PULLING))
        assertTrue(BackgroundWorkRules.of(done).isEmpty())
        val failed = empty.copy(gitTransfer = pull, gitOperation = GitOperationState.Failed(GitTransferLabel.PULLING, "rejected"))
        assertTrue("a transfer that stopped short is told, not carried", BackgroundWorkRules.of(failed).isEmpty())
        val installingGit = empty.copy(gitTransfer = pull, gitOperation = GitOperationState.Running("Installing Git"))
        assertTrue("installing Git is the tools' run, carried as theirs", BackgroundWorkRules.of(installingGit).isEmpty())
    }

    @Test fun `the runtime install is carried, not cancellable`() {
        val snapshot = empty.copy(
            runtime = RuntimeState.Downloading(50, 100, "Ubuntu base"),
            runtimeInstallReason = RuntimeInstallReason.Repair,
        )
        val item = BackgroundWorkRules.of(snapshot).single()
        assertEquals("runtime", item.key)
        assertEquals("Repairing Linux 50%", item.heading)
        assertEquals(BackgroundPlace.Runtime, item.place)
        assertNull(item.cancel)

        val extracting = snapshot.copy(runtime = RuntimeState.Installing("Extracting Ubuntu base", RuntimeInstallStep.Extracting, 1024, 4096))
        val counted = BackgroundWorkRules.of(extracting).single()
        assertEquals("Repairing Linux (1024 / 4096)", counted.heading)
        assertEquals(0.25f, counted.fraction)
        val configuring = snapshot.copy(runtime = RuntimeState.Installing("Configuring the runtime", RuntimeInstallStep.Configuring))
        assertEquals("Repairing Linux", BackgroundWorkRules.of(configuring).single().heading)
        assertTrue(BackgroundWorkRules.of(snapshot.copy(runtime = RuntimeState.Failed("No space left"))).isEmpty())
    }

    @Test fun `a tools install is carried with apt's step and count, cancellable only while downloading`() {
        val downloading = RuntimeToolWork(
            RuntimeToolAction.Install,
            listOf(RuntimeTools.SshClient),
            AptProgress(phase = AptPhase.Downloading, total = 6, downloadSize = "1238 kB", item = "libcbor0.10"),
        )
        val item = BackgroundWorkRules.of(empty.copy(runtimeTools = RuntimeToolsState(work = downloading))).single()
        assertEquals("runtime-tools", item.key)
        assertEquals("Installing SSH client", item.heading)
        assertEquals("Downloading 1238 kB, libcbor0.10", item.detail)
        assertEquals(ICodeIntent.CancelRuntimeTools, item.cancel)
        assertEquals(BackgroundPlace.RuntimeTools, item.place)

        val installing = downloading.copy(progress = AptProgress(phase = AptPhase.Installing, total = 6, done = 3, item = "libfido2-1"))
        val counted = BackgroundWorkRules.of(empty.copy(runtimeTools = RuntimeToolsState(work = installing))).single()
        assertEquals("Installing SSH client (3 / 6)", counted.heading)
        assertEquals(0.5f, counted.fraction)
        assertEquals(null, counted.cancel)

        val failed = installing.copy(failure = "Could not install SSH client: E: Unable to fetch")
        assertTrue(BackgroundWorkRules.of(empty.copy(runtimeTools = RuntimeToolsState(work = failed))).isEmpty())
    }

    @Test fun `a place survives the notification that carries it`() {
        listOf(
            BackgroundPlace.Task(7), BackgroundPlace.Clone, BackgroundPlace.Sync, BackgroundPlace.Runtime, BackgroundPlace.RuntimeTools, BackgroundPlace.Voice, BackgroundPlace.VoiceService,
            BackgroundPlace.Downloads, BackgroundPlace.Assistant, BackgroundPlace.Processes, BackgroundPlace.AssistantProviders,
            BackgroundPlace.AssistantSettings, BackgroundPlace.PhoneControl, BackgroundPlace.Gpg, BackgroundPlace.Editor, BackgroundPlace.DiffView,
        ).forEach {
            assertEquals(it, BackgroundPlace.decode(it.encoded()))
        }
        assertNull(BackgroundPlace.decode("task:x"))
        assertNull(BackgroundPlace.decode(null))
    }

    @Test fun `the assistant's turn says its step, stops on Stop, and carries the question it waits on`() {
        val turn = AssistantTurn("/w/app", "app", "s1", "Run `npm test`")
        val working = empty.copy(assistant = AssistantState(turn = turn))
        val item = BackgroundWorkRules.of(working).single()
        assertEquals("assistant", item.key)
        assertEquals("Assistant is working…", item.heading)
        assertEquals("app · Run `npm test`", item.detail)
        assertEquals(ICodeIntent.StopAssistant, item.cancel)
        assertEquals("Stop", item.cancelLabel)
        assertEquals(BackgroundPlace.Assistant, item.place)
        assertNull(item.question)

        val call = AssistantCall("c1", "run_command", """{"command":"npm test"}""", "Run `npm test`", AssistantToolKind.Command)
        val asking = working.copy(assistant = working.assistant.copy(approval = AssistantApproval(call, "npm test")))
        assertEquals("Run `npm test`?", BackgroundWorkRules.of(asking).single().question)
        assertTrue(BackgroundWorkRules.of(empty.copy(assistant = AssistantState())).isEmpty())
    }

    @Test fun `the phone stays awake for work that ends by itself, not for a server nor a question`() {
        val turn = empty.copy(assistant = AssistantState(turn = AssistantTurn("/w/app", "app", "s1", "Run `git clone`")))
        assertTrue(BackgroundWorkRules.of(turn).single().keepsAwake)
        assertTrue(BackgroundWorkRules.of(empty.copy(tasks = listOf(task(1)))).single().keepsAwake)

        val call = AssistantCall("c1", "run_command", "{}", "Run `npm test`", AssistantToolKind.Command)
        val asking = turn.copy(assistant = turn.assistant.copy(approval = AssistantApproval(call, "npm test")))
        assertFalse("it waits for the user, all night if need be", BackgroundWorkRules.of(asking).single().keepsAwake)

        val server = ManagedProcess("p1", "/w/app", "vite", "vite", "/workspace/app", 1L, ManagedProcessState.Running)
        assertFalse(BackgroundWorkRules.of(empty.copy(processes = listOf(server))).single().keepsAwake)
        assertTrue("the answer that uses it still does", BackgroundWorkRules.of(turn.copy(processes = listOf(server))).any { it.keepsAwake })
    }

    @Test fun `running processes are one item that keeps them, with no progress, whose Stop All stops them all`() {
        fun process(id: String, name: String, state: ManagedProcessState, ports: List<Int> = emptyList()) =
            ManagedProcess(id, "/w/app", name, "$name serve", "/workspace/app", 1L, state, ports)
        val ended = process("p1", "pytest", ManagedProcessState.Ended(0, 2L, stopped = false))
        assertTrue(BackgroundWorkRules.of(empty.copy(processes = listOf(ended))).isEmpty())
        val running = empty.copy(processes = listOf(ended, process("p2", "uvicorn", ManagedProcessState.Running, listOf(8000)), process("p3", "vite", ManagedProcessState.Running)))
        val item = BackgroundWorkRules.of(running).single()
        assertEquals("2 processes running", item.title)
        assertEquals("uvicorn :8000 · vite", item.detail)
        assertEquals(ICodeIntent.StopAllProcesses, item.cancel)
        assertEquals("Stop All", item.cancelLabel)
        assertFalse("a server runs until it is stopped: no bar", item.progresses)
        assertEquals(BackgroundPlace.Processes, item.place)
        assertEquals(BackgroundPlace.Processes, BackgroundPlace.decode(item.place.encoded()))
    }

    @Test fun `gpg's question is carried in its own words, and Cancel answers it`() {
        // What gpg-agent 2.4.4 asked to unlock a key, as the pinentry received it.
        val prompt = GpgPrompt(
            id = "941",
            asksPassphrase = true,
            title = null,
            description = "Please enter the passphrase to unlock the OpenPGP secret key:\n\"Ada Lovelace <ada@example.com>\"\n" +
                "255-bit EDDSA key, ID BFDDD2AF39D6382D,\ncreated 2026-10-18.\n",
            prompt = "Passphrase:",
            error = null,
            ok = null,
            cancel = null,
        )
        val item = BackgroundWorkRules.of(empty.copy(gpgPrompts = listOf(prompt))).single()
        assertEquals("gpg", item.key)
        assertEquals("GnuPG is waiting…", item.heading)
        assertEquals(
            "Please enter the passphrase to unlock the OpenPGP secret key: \"Ada Lovelace <ada@example.com>\" " +
                "255-bit EDDSA key, ID BFDDD2AF39D6382D, created 2026-10-18.",
            item.detail,
        )
        assertEquals("Enter your GnuPG passphrase", item.question)
        assertEquals(GpgIntent.Answer("941", GpgAnswer.Cancel), item.cancel)
        assertFalse(item.progresses)
        assertEquals(BackgroundPlace.Gpg, item.place)
        val confirm = prompt.copy(asksPassphrase = false)
        assertEquals("Answer GnuPG", BackgroundWorkRules.of(empty.copy(gpgPrompts = listOf(confirm))).single().question)
    }

    @Test fun `multi-tool notification shows active tool 1-by-1 instead of concatenating all tool names`() {
        val work = RuntimeToolWork(
            action = RuntimeToolAction.Install,
            tools = listOf(RuntimeTools.Git, RuntimeTools.SshClient, RuntimeTools.AndroidSdk),
            setup = ToolSetupProgress("Installing SDK Platform 36", fraction = 0.5f, cancellable = true),
            activeToolId = RuntimeTools.AndroidSdk.id,
            completedIds = setOf(RuntimeTools.Git.id, RuntimeTools.SshClient.id),
        )
        val item = BackgroundWorkRules.of(empty.copy(runtimeTools = RuntimeToolsState(work = work))).single()
        assertEquals("Installing Android SDK, 3 of 3", item.title)
        assertEquals("Installing SDK Platform 36", item.detail)
        assertNull(item.counts)
        assertEquals(BackgroundPlace.RuntimeTools, item.place)
    }

    @Test fun `a voice model on its way is carried with its share, and one that failed is not`() {
        val voice = empty.voice
        fun of(download: LocalModelDownloadState) =
            BackgroundWorkRules.of(empty.copy(voice = voice.copy(localModels = voice.localModels.copy(downloads = listOf(download)))))
        val item = of(LocalModelDownloadState(LocalModelCatalog.ENGLISH_STT, 0.25f, "Downloading TinyASR…", totalMb = 40)).single()
        assertEquals("Downloading TinyASR 25%", item.heading)
        assertEquals("10 of 40 MB", item.detail)
        assertEquals(LocalModelIntent.CancelDownload(LocalModelCatalog.ENGLISH_STT), item.cancel)
        assertEquals(BackgroundPlace.Voice, item.place)
        assertTrue(of(LocalModelDownloadState(LocalModelCatalog.ENGLISH_STT, error = "No connection")).isEmpty())
    }

    @Test fun `in-app update download is carried as cancellable background work pointing to Downloads`() {
        val snapshot = empty.copy(
            web = WebState(update = UpdateCheck.Downloading("0.4.0", 50L, 100L, "https://example.com/a.apk", "abc", false)),
        )
        val item = BackgroundWorkRules.of(snapshot).single()
        assertEquals("app-update", item.key)
        assertEquals("Downloading iCode 0.4.0 50%", item.heading)
        assertEquals(WebIntent.CancelUpdateDownload, item.cancel)
        assertEquals(BackgroundPlace.Downloads, item.place)
    }
}
