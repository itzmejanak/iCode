package dev.icode.mobile.data.files

import dev.icode.mobile.data.tasks.TaskRunner
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.data.workspace.WorkspaceUsage
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.TaskEnd
import dev.icode.mobile.domain.files.FileStep
import dev.icode.mobile.domain.files.FileTask
import dev.icode.mobile.domain.files.FileWords
import dev.icode.mobile.domain.files.SkippedItems
import dev.icode.mobile.domain.jobs.JobStep
import dev.icode.mobile.domain.notices.FileNotices
import dev.icode.mobile.domain.notices.NoticePlaces
import dev.icode.mobile.domain.files.TrashedItem
import dev.icode.mobile.domain.files.paths
import java.io.File

/**
 * The explorers' operations run as tasks (docs/workspaces-and-files.md), off the
 * mutation lock, each with its [FileBatch] over the task's progress. Once one ends — done, stopped
 * or failed — what it did is kept, what it noted said, Trash read again when it changed, and then
 * every explorer.
 */
internal class FileTasks(
    private val stateHolder: ICodeStateHolder,
    private val tasks: TaskRunner,
    private val operator: FileOperator,
    private val questions: FileQuestions,
    private val usage: WorkspaceUsage,
    private val follower: FileFollower,
    private val changes: FileChangeLog,
) {
    /**
     * [work] as a [task] over [paths], [counted] first when it copies; what it did, once it ends, to
     * [keep]. Where it is — the folder of its first path — is read as it starts, for what it
     * stopped short of, told into the folder [into] for a move or a copy. [again] asks for the same after
     * that, and [ends] is what its line says when it is done.
     */
    fun run(
        task: FileTask,
        subject: String,
        paths: List<String>,
        into: String? = null,
        counted: List<String>? = null,
        again: FilesIntent? = null,
        ends: (List<FileStep>) -> TaskEnd? = { null },
        keep: suspend (List<FileStep>) -> Unit,
        work: suspend FileBatch.() -> Unit,
    ) {
        var batch: FileBatch? = null
        val place = placeOf(paths.firstOrNull())
        tasks.start(
            title = task.title,
            subject = subject,
            paths = paths,
            cancellable = true,
            failed = FileNotices.stopped(task, subject, into, place),
            work = { progress ->
                FileBatch(operator, questions, progress, usage::edited).also {
                    batch = it
                    if (counted != null) progress.counted(it.count(counted))
                }.work()
            },
            finished = {
                val steps = batch?.steps?.toList().orEmpty()
                keep(steps)
                batch?.notes?.distinct()?.forEach { stateHolder.tell(FileNotices.headsUp(it, place)) }
                if (steps.any { it is FileStep.Trashed || it is FileStep.Restored }) publishTrash()
                follower.refresh(steps.flatMap { it.paths } + paths)
            },
            shown = { it.copy(running = task.running(subject), stopped = task.stopped(subject), again = again) },
            ends = { ends(batch?.steps?.toList().orEmpty())?.copy(skipped = SkippedItems.merge(batch?.skipped?.toList().orEmpty())) },
        )
    }

    /**
     * What is in the folder [into], called [name], by [steps]: its line says so, with the step after it — a workspace made
     * is opened, [next] otherwise. No folder: each in its own. Null when nothing came.
     */
    fun placed(steps: List<FileStep>, into: String?, name: String?, next: JobStep?): TaskEnd? {
        val came = steps.mapNotNull { (it as? FileStep.Made)?.location ?: (it as? FileStep.Moved)?.to }.filter { into == null || File(it).parent == into }
        if (came.isEmpty()) return null
        val workspace = came.singleOrNull()?.takeIf(follower::isWorkspace)
        return TaskEnd(FileWords.there(came.map { File(it).name }, if (came.all(follower::isWorkspace)) "workspace" else "item"), if (name == null) "Each in its folder" else "In $name", workspace?.let { JobStep("Open", ICodeIntent.OpenWorkspace(it)) } ?: next)
    }

    /** What an operation did, recorded for Recent, Favorites, scans and Notifications. */
    fun kept(line: String): suspend (List<FileStep>) -> Unit = { steps -> changes.record(line, steps) }

    /**
     * Asked first: Trash's [items] gone for good, without Cancel — stopped midway, it would leave half
     * a folder — and not kept to undo, so told: where they were.
     */
    fun deleteForGood(items: List<TrashedItem>) {
        if (items.isEmpty()) return
        val held = items.map { it.heldAt }
        val names = items.map { it.name }
        val subject = FileWords.subject(names)
        val place = placeOf(items.first().from)
        tasks.start(
            title = FileTask.DeleteForGood.title,
            subject = subject,
            paths = held,
            cancellable = false,
            failed = FileNotices.stopped(FileTask.DeleteForGood, subject, into = null, place),
            work = { progress ->
                progress.counted(held.sumOf { countEntries(File(it).toPath()) })
                items.forEach { operator.trash.delete(it, progress::item) }
            },
            finished = { outcome ->
                if (outcome == null) stateHolder.tell(FileNotices.deletedForGood(names, place))
                publishTrash()
            },
            shown = { it.copy(stopped = FileTask.DeleteForGood.stopped(subject)) },
        )
    }

    /** What Trash holds now, into the snapshot. */
    suspend fun publishTrash() {
        val items = runCatching { operator.trash.list() }.getOrDefault(emptyList())
        stateHolder.update { it.copy(explorer = it.explorer.copy(trash = items)) }
    }

    /** What to do first, or what was refused, in the explorer's [words]: where [near] is, when it is about something. */
    suspend fun said(words: String, near: String? = null) = stateHolder.tell(FileNotices.headsUp(words, placeOf(near)))

    private fun placeOf(location: String?) = location?.let { NoticePlaces.of(stateHolder.current, it) }
}
