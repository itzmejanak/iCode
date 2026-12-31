package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.tools.bounded
import dev.icode.mobile.data.git.CliGitService
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.AssistantCommitMessage
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CommitMessageIntent
import dev.icode.mobile.domain.CommitMessageRules
import dev.icode.mobile.domain.ModelInUse
import dev.icode.mobile.domain.notices.AssistantNotices
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Commit messages written by the model from the staged changes (docs/assistant-and-mcp.md):
 * read from the repository Git works in for the workspace, as Commit reads it, and written by the
 * model Settings › Source Control names, else the chat's ([ModelChoices]): a provider's, or a coding
 * agent's. Each is its own job; nothing of a diff or a message reaches the log.
 */
internal class AssistantCommitMessages(
    private val scope: CoroutineScope,
    private val engine: AssistantEngine,
    private val providers: AssistantProviderStore,
    private val writer: () -> ModelInUse?,
    /** A coding agent's answer, outside every chat. */
    private val agent: suspend (CodingAgentKind, model: String?, prompt: String) -> String,
    private val page: AssistantPage,
    /** Git, for a workspace, in the repository it works in. */
    private val git: suspend (workspace: String, arguments: List<String>) -> CliGitService.CommandResult,
) {
    private var writing: Job? = null

    /** Which writing is the latest: an earlier one, stopped or not, never shows its result. */
    private val latest = AtomicLong()

    /** [workspace]: the one open, null without one. */
    fun handle(intent: CommitMessageIntent, workspace: String?) = when (intent) {
        CommitMessageIntent.Write -> if (workspace != null) write(workspace) else page.tell(AssistantNotices.openWorkspaceFirst())
        CommitMessageIntent.Stop -> stop()
        CommitMessageIntent.Taken -> taken()
    }

    /** [workspace]'s staged changes described; the one being written before is stopped. */
    private fun write(workspace: String) {
        writing?.cancel()
        val id = latest.incrementAndGet()
        page.state { it.copy(commitMessage = AssistantCommitMessage(workspace)) }
        writing = scope.launch {
            val written = try {
                AssistantCommitMessage(workspace, message = written(workspace))
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (refused: AssistantTurnException) {
                AssistantCommitMessage(workspace, failure = refused.message)
            } catch (unexpected: Exception) {
                // Its type only: a message can quote the diff.
                BackendLog.w(TAG, "Unable to write a commit message (${unexpected.javaClass.simpleName})")
                AssistantCommitMessage(workspace, failure = "The commit message could not be written — try again")
            }
            page.state { if (latest.get() == id) it.copy(commitMessage = written) else it }
        }
    }

    /** A message that was written before the stop came stays: it is on its way into the field. */
    private fun stop() {
        writing?.cancel()
        latest.incrementAndGet()
        page.state { it.copy(commitMessage = it.commitMessage?.takeUnless { message -> message.writing }) }
    }

    /** The message is in the commit field, or its failure was read: it is not offered again. */
    private fun taken() = page.state { it.copy(commitMessage = it.commitMessage?.takeIf { message -> message.writing }) }

    private suspend fun written(workspace: String): String {
        val writer = writer() ?: throw AssistantTurnException(NOT_SET_UP)
        val files = read(workspace, listOf("diff", "--cached", "--numstat", "--find-renames"))
        if (files.isBlank()) throw AssistantTurnException("Nothing is staged: stage the changes to describe first")
        val diff = read(workspace, listOf("diff", "--cached", "--find-renames", "--no-color", "--no-ext-diff"))
        // A repository without commits has no log; its first commit follows no style.
        val log = git(workspace, listOf("log", "-n", SUBJECTS.toString(), "--no-merges", "--format=%s"))
        val subjects = if (log.succeeded) log.stdout.lines().filter { it.isNotBlank() } else emptyList()
        val request = CommitMessageRules.request(subjects, bounded(files, MAX_FILES), bounded(diff, MAX_DIFF))
        val answer = when (writer) {
            is ModelInUse.Own -> {
                val connection = providers.connection(writer.provider.id) ?: throw AssistantTurnException(NOT_SET_UP)
                engine.answer(connection, writer.model, CommitMessageRules.INSTRUCTIONS, request)
            }
            is ModelInUse.Agent -> agent(writer.kind, writer.model, CommitMessageRules.forAgent(request))
        }
        return CommitMessageRules.cleaned(answer)
            .ifEmpty { throw AssistantTurnException("The model sent an empty answer — try again") }
    }

    private suspend fun read(workspace: String, arguments: List<String>): String {
        val result = git(workspace, arguments)
        if (!result.succeeded) throw AssistantTurnException(result.errorMessage)
        return result.stdout
    }

    private companion object {
        const val TAG = "AssistantCommitMessages"
        const val NOT_SET_UP = "Choose a model first, in Settings › Source Control › Commit Message Model"
        const val SUBJECTS = 10
        /** Lines added and removed per file: whole for all but the largest change. */
        const val MAX_FILES = 8_000
        /** The diff's head and tail: what the model needs to say what a change does. */
        const val MAX_DIFF = 24_000
    }
}
