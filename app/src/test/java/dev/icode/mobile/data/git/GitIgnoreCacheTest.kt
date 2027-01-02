package dev.icode.mobile.data.git

import dev.icode.mobile.domain.GitFileDiff
import dev.icode.mobile.domain.GitInProgress
import dev.icode.mobile.domain.GitOutcome
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitIgnoreCacheTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `batches visible paths once, caches them, and invalidates on gitignore edit`() = runBlocking {
        val repo = temp.newFolder("repo")
        val gitignore = File(repo, ".gitignore").apply { writeText("build/\n") }
        val src = File(repo, "src").apply { mkdirs() }
        val build = File(repo, "build").apply { mkdirs() }
        val fake = FakeIgnoreGit(mutableSetOf("build"))
        val cache = GitIgnoreCache(fake)

        val first = cache.ignoredFor(repo.path, repo.path, listOf(src.path, build.path))
        assertEquals(setOf(build.path), first)
        assertEquals(1, fake.calls.size)

        val second = cache.ignoredFor(repo.path, repo.path, listOf(src.path, build.path))
        assertEquals(setOf(build.path), second)
        assertEquals(1, fake.calls.size)

        gitignore.writeText("build/\nsrc/\n")
        gitignore.setLastModified(gitignore.lastModified() + 5_000L)
        fake.ignored += "src"
        val after = cache.ignoredFor(repo.path, repo.path, listOf(src.path, build.path))
        assertEquals(setOf(src.path, build.path), after)
        assertEquals(2, fake.calls.size)
    }

    @Test fun `returns empty when not in a git repository`() = runBlocking {
        val fake = FakeIgnoreGit(mutableSetOf("a"))
        val cache = GitIgnoreCache(fake)
        assertTrue(cache.ignoredFor("/w", null, listOf("/w/a")).isEmpty())
        assertTrue(fake.calls.isEmpty())
    }

    private class FakeIgnoreGit(val ignored: MutableSet<String>) : GitWorkspaceOperations {
        val calls = mutableListOf<List<String>>()
        override suspend fun ignoredPaths(workspacePath: String, relativePaths: List<String>): Set<String> {
            calls += relativePaths
            return relativePaths.filter { it in ignored }.toSet()
        }
        override suspend fun isAvailable() = true
        override fun branchOf(workspacePath: String): String? = null
        override fun isRepository(workspacePath: String) = true
        override fun repositoriesIn(workspacePath: String) = emptyList<String>()
        override fun chooseRepository(workspacePath: String, repository: String) = Unit
        override suspend fun provision() = GitOutcome.Success(Unit)
        override suspend fun inspect(workspacePath: String) = GitWorkspaceSnapshot(null, emptyList())
        override suspend fun initialize(workspacePath: String) = Unit
        override suspend fun stage(workspacePath: String, path: String) = Unit
        override suspend fun unstage(workspacePath: String, path: String) = Unit
        override suspend fun stageAll(workspacePath: String) = Unit
        override suspend fun unstageAll(workspacePath: String) = Unit
        override suspend fun commit(workspacePath: String, message: String) = Unit
        override suspend fun switchBranch(workspacePath: String, branch: String) = Unit
        override suspend fun createBranch(workspacePath: String, branch: String) = Unit
        override suspend fun deleteBranch(workspacePath: String, branch: String) = Unit
        override suspend fun checkoutRemote(workspacePath: String, remoteBranch: String) = Unit
        override suspend fun addRemote(workspacePath: String, name: String, url: String) = Unit
        override suspend fun diff(workspacePath: String, path: String, staged: Boolean): GitFileDiff? = null
        override suspend fun compareWithBytes(workspacePath: String, path: String, editorBytes: ByteArray): GitOutcome<GitFileDiff?> = GitOutcome.Success(null)
        override suspend fun discard(workspacePath: String, path: String, status: String) = Unit
        override suspend fun abortInProgress(workspacePath: String, inProgress: GitInProgress) = Unit
        override fun repositoryTopOf(location: String): String? = null
        override fun indexStampOf(top: String): String? = null
        override suspend fun indexVersions(top: String, paths: List<String>) = emptyMap<String, IndexVersion>()
        override suspend fun stageVersion(top: String, path: String, mode: String, bytes: ByteArray) = Unit
    }
}
