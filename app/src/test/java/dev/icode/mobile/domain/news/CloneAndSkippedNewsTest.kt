package dev.icode.mobile.domain.news

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitTransfer
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.TaskEnd
import dev.icode.mobile.domain.WorkTask
import dev.icode.mobile.domain.files.SkippedItems
import dev.icode.mobile.domain.jobs.JobStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class CloneAndSkippedNewsTest {
    private val empty = ICodeStateHolder.emptySnapshot()
    private val cloneIntent = ICodeIntent.CloneRepository("https://github.com/team/private-app", "private-app")
    private val cloneTransfer = GitTransfer("private-app", workspace = null, asked = cloneIntent)

    @Test fun `completed clone shows Open in the news line instead of opening automatically`() {
        val state = empty.copy(
            gitOperation = GitOperationState.Succeeded(GitTransferLabel.CLONING, location = "/w/private-app", branch = "main"),
            gitTransfer = cloneTransfer,
        )
        val line = News.of(state, now = 1_000L, offers = false)!!
        assertEquals(NewsRank.Done, line.rank)
        assertEquals("private-app is there", line.title)
        assertEquals("On main", line.words)
        assertEquals(NewsStep("Open", NewsWay.Ask(ICodeIntent.OpenWorkspace("/w/private-app"))), line.step)
        assertEquals(ICodeIntent.DismissGitTransfer, line.leave)
    }

    @Test fun `clone failing with authentication asks for inline sign-in with the exact retry intent`() {
        val state = empty.copy(
            gitOperation = GitOperationState.Failed(GitTransferLabel.CLONING, "Authentication failed", listOf("fatal: could not read Username")),
            gitTransfer = cloneTransfer,
        )
        val line = News.of(state, now = 1_000L, offers = false)!!
        assertEquals(NewsRank.NeedsYou, line.rank)
        assertEquals(NewsTone.Amber, line.tone)
        assertEquals("An account is needed", line.title)
        assertEquals("For private-app", line.words)
        assertEquals(NewsStep("Sign In", NewsWay.GitSignIn("github.com", cloneIntent)), line.step)
    }

    @Test fun `clone failing with not found offers Fix to return to Clone`() {
        val state = empty.copy(
            gitOperation = GitOperationState.Failed(GitTransferLabel.CLONING, "Repository not found", listOf("remote: Repository not found.")),
            gitTransfer = cloneTransfer,
        )
        val line = News.of(state, now = 1_000L, offers = false)!!
        assertEquals(NewsRank.Failed, line.rank)
        assertEquals("private-app was not found", line.title)
        assertEquals(NewsStep("Fix", NewsWay.FixClone), line.step)
    }

    @Test fun `completed file job with skipped entries offers amber Show line`() {
        val skipped = SkippedItems("They point outside of it", listOf("bin/tool → /usr/local/bin/tool", "data → ../../data"), total = 2)
        val task = WorkTask(
            id = 7L,
            title = "Unpacking…",
            subject = "template.zip",
            ended = TaskEnd("template is there", "In Workspaces", JobStep("Open", ICodeIntent.OpenWorkspace("/w/template")), skipped = skipped),
        )
        val line = News.of(empty.copy(tasks = listOf(task)), now = 1_000L, offers = false)
        assertNotNull(line)
        assertEquals(NewsTone.Amber, line!!.tone)
        assertEquals("template is there", line.title)
        assertEquals("2 items stayed out", line.words)
        assertEquals(NewsStep("Show", NewsWay.Skipped("task:7")), line.step)
    }
}
