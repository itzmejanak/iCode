package dev.icode.mobile.data.files

import android.content.Context
import dev.icode.mobile.data.git.GitCheckoutOperations
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.storage.PhoneStorage
import dev.icode.mobile.data.tasks.TaskRunner
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.data.workspace.WorkspaceUsage
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.files.BatchRename
import dev.icode.mobile.domain.files.ExplorerSettings
import dev.icode.mobile.domain.files.Carried
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.jobs.JobStep
import dev.icode.mobile.domain.files.FileSelection
import dev.icode.mobile.domain.files.FileStep
import dev.icode.mobile.domain.files.FileTask
import dev.icode.mobile.domain.files.FileWords
import dev.icode.mobile.domain.files.HeldItem
import dev.icode.mobile.domain.files.RenameRule
import dev.icode.mobile.domain.files.RenameSource
import dev.icode.mobile.domain.files.TrashedItem
import dev.icode.mobile.domain.files.paths
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The explorers' operations on their files (docs/workspaces-and-files.md): the clipboard,
 * paste, Move to, Copy to, Duplicate, rename of many, Delete to Trash, and Trash's own actions.
 * Each is checked whole first under the mutation lock — nothing starts that one of its items would
 * refuse ([FileRefusals]) — then runs as a task, off the lock. The question a name already there
 * asks is answered without the lock. And what the explorers keep beside: their settings, Recent
 * and Favorites.
 */
internal class FileOperationsCoordinator(
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val follower: FileFollower,
    private val changes: FileChangeLog,
    private val operator: FileOperator,
    private val questions: FileQuestions,
    private val refusals: FileRefusals,
    private val tasks: FileTasks,
    private val archives: FileArchives,
    private val passwords: ArchivePasswords,
    private val insights: FileInsightsCoordinator,
    private val shortcuts: FileShortcuts,
) : AssistantFileTrash {
    val places = operator.places
    private val trash = operator.trash
    private val imports = WorkspaceImport(places.workspaces, refusals, passwords, archives, tasks)

    /**
     * At start: what has been in Trash 30 days goes, and what was left there without its record; then
     * Trash, Recent and Favorites are read. The explorers' [settings] are followed as they are kept;
     * hidden files shown or not, every listing is read again.
     */
    fun start(settings: Flow<ExplorerSettings>) {
        insights.start()
        scope.launch {
            runCatching { trash.purge(orphans = true) }
            tasks.publishTrash()
            shortcuts.publish()
        }
        scope.launch {
            settings.distinctUntilChanged().collect { kept ->
                val relist = kept.showHidden != stateHolder.current.explorer.settings.showHidden
                stateHolder.update { it.copy(explorer = it.explorer.copy(settings = kept)) }
                if (relist) stateHolder.mutations.withLock { follower.relist() }
            }
        }
    }

    /** iCode's own change, done, undone or redone: what is learnt of the files, Recent and Favorites follow it. */
    fun follow(steps: List<FileStep>) {
        insights.follow(steps)
        shortcuts.follow(steps)
    }

    fun handle(intent: FilesIntent) {
        when (intent) {
            is FilesIntent.Answer -> questions.answer(intent)
            is FilesIntent.Insight -> insights.handle(intent)
            is FilesIntent.Shortcut -> scope.launch { shortcuts.handle(intent) }
            FilesIntent.ReadTrash -> scope.launch {
                runCatching { trash.purge(orphans = false) }
                tasks.publishTrash()
            }
            else -> scope.launch { stateHolder.mutations.withLock { act(intent) } }
        }
    }

    private suspend fun act(intent: FilesIntent) {
        when (intent) {
            is FilesIntent.Carry -> carry(intent.work, intent.locations)
            is FilesIntent.PlaceHere -> stateHolder.current.explorer.carried?.let { if (place(it, intent.folder)) carrying(null) }
            FilesIntent.PutDown -> carrying(null)
            is FilesIntent.Transfer -> transfer(FileSelection.covering(intent.locations).map(::held), intent.folder, intent.move)
            is FilesIntent.Import -> imports.start(intent)
            is FilesIntent.Duplicate -> duplicate(FileSelection.covering(intent.locations))
            is FilesIntent.RenameMany -> renameMany(intent.locations, intent.rule)
            is FilesIntent.Compress -> archives.compress(FileSelection.covering(intent.locations).map(::held), intent)
            is FilesIntent.Extract -> archives.extract(intent)
            is FilesIntent.Password -> passwords.tried(intent.text)
            FilesIntent.DismissPassword -> passwords.dismiss()
            is FilesIntent.Trash -> trash(FileSelection.covering(intent.locations))
            is FilesIntent.Restore -> restore(intent.ids.mapNotNull(trash::item))
            is FilesIntent.DeleteForGood -> tasks.deleteForGood(intent.ids.mapNotNull(trash::item))
            FilesIntent.EmptyTrash -> tasks.deleteForGood(trash.list())
            FilesIntent.ReadTrash, is FilesIntent.Answer, is FilesIntent.Insight, is FilesIntent.Shortcut -> Unit
        }
    }

    private suspend fun carry(work: CarryWork, locations: List<String>) {
        val items = FileSelection.covering(locations).map(::held)
        items.firstOrNull { !fileExists(it.location) }?.let { return said("${it.name} no longer exists", it.location) }
        carrying(Carried(work, items).takeIf { items.isNotEmpty() })
    }

    /** What is [carried] gets its place in [folder]; false when it was refused, and stays in hand. */
    private suspend fun place(carried: Carried, folder: String): Boolean {
        val locations = carried.items.map { it.location }
        return when (val work = carried.work) {
            CarryWork.Copy, CarryWork.Move -> transfer(carried.items, folder, move = work == CarryWork.Move)
            is CarryWork.Pack -> archives.compress(carried.items, FilesIntent.Compress(locations, work.format, work.name, folder))
            CarryWork.Unpack -> archives.extract(FilesIntent.Extract(locations, folder))
        }
    }

    /** [items] into the folder [into]; false when that was refused. */
    private suspend fun transfer(items: List<HeldItem>, into: String, move: Boolean): Boolean {
        refusals.transfer(items, into, move)?.let { said(it, items.firstOrNull()?.location); return false }
        val names = items.map { it.name }
        val locations = items.map { it.location }
        val crossing = locations.any { operator.transfers.crosses(it, into) }
        tasks.run(
            task = if (move) FileTask.Move else FileTask.Copy,
            subject = FileWords.subject(names),
            paths = locations + names.map { File(into, it).path },
            into = refusals.nameOf(into),
            counted = locations.takeIf { !move || crossing },
            keep = { steps ->
                val line = if (move) FileWords.moved(names, refusals.nameOf(into)) else FileWords.copied(names, refusals.nameOf(into))
                changes.record(line, steps)
            },
            again = FilesIntent.Transfer(locations, into, move),
            ends = { steps -> tasks.placed(steps, into, refusals.nameOf(into), JobStep("Once More", FilesIntent.Carry(CarryWork.Copy, locations)).takeUnless { move }) },
        ) { carry(locations, into, move) }
        return true
    }

    private suspend fun duplicate(locations: List<String>) {
        refusals.copies(locations)?.let { return said(it, locations.firstOrNull()) }
        val names = locations.map { File(it).name }
        tasks.run(FileTask.Duplicate, FileWords.subject(names), locations, counted = locations, keep = tasks.kept(FileWords.duplicated(names))) {
            duplicate(locations)
        }
    }

    /** One rule renaming [locations], all in one folder, checked again here against what the folder holds now. */
    private suspend fun renameMany(locations: List<String>, rule: RenameRule) {
        val folder = locations.map { File(it).parent }.distinct().singleOrNull() ?: return said("Rename items of one folder at a time", locations.firstOrNull())
        refusals.changes(locations)?.let { return said(it, locations.first()) }
        val sources = locations.map { RenameSource(it, File(it).name, Files.isDirectory(File(it).toPath(), LinkOption.NOFOLLOW_LINKS)) }
        val taken = File(folder).list().orEmpty().toSet() - sources.map { it.name }.toSet()
        val previews = BatchRename.preview(sources, rule, taken, ignoreCase = places.storage.contains(folder))
        val problem = previews.firstNotNullOfOrNull { it.problem } ?: refusals.workspaceNames(folder, previews.filter { it.changes }.map { it.to })
        if (problem != null || !BatchRename.ready(previews)) return said(problem ?: "Nothing would change", locations.first())
        val renames = previews.filter { it.changes }.map { it.location to File(folder, it.to).path }
        val words = renames.singleOrNull()?.let { (from, to) -> FileWords.renamed(File(from).name, File(to).name) } ?: FileWords.renamedMany(renames.size)
        tasks.run(FileTask.Rename, FileWords.subject(renames.map { File(it.first).name }), locations, keep = tasks.kept(words)) { rename(renames) }
    }

    private suspend fun trash(locations: List<String>) {
        refusals.changes(locations)?.let { return said(it, locations.firstOrNull()) }
        val names = locations.map { File(it).name }
        tasks.run(FileTask.Trash, FileWords.subject(names), locations, keep = tasks.kept(FileWords.trashed(names))) { trash(locations) }
    }

    private suspend fun restore(items: List<TrashedItem>) {
        if (items.isEmpty()) return said("It is no longer in Trash")
        refusals.restore(items)?.let { return said(it, items.first().from) }
        val names = items.map { it.name }
        tasks.run(FileTask.Restore, FileWords.subject(names), items.map { it.from }, keep = tasks.kept(FileWords.restored(names))) { restore(items) }
    }

    override suspend fun trashDirect(locations: List<String>): List<TrashedItem> {
        val targets = FileSelection.covering(locations)
        stateHolder.mutations.withLock { refusals.changes(targets)?.let { throw IOException(it) } }
        val steps = each(targets, FileWords::trashed, { File(it).name }) { operator.trash(it) }
        return steps.mapNotNull { trash.item(it.id) }
    }

    override suspend fun listTrash(): List<TrashedItem> {
        runCatching { trash.purge(orphans = false) }
        tasks.publishTrash()
        return stateHolder.current.explorer.trash
    }

    override fun inTrash(id: String): TrashedItem? = trash.item(id)

    override suspend fun restoreDirect(ids: List<String>): List<TrashedItem> {
        val items = ids.distinct().map { trash.item(it) ?: throw IOException("Nothing in Trash has the id $it") }
        stateHolder.mutations.withLock {
            refusals.restore(items)?.let { throw IOException(it) }
            items.firstOrNull { fileExists(it.from) }?.let { throw IOException("${it.path} is there already. Move it first") }
        }
        each(items, FileWords::restored, { it.name }) { operator.restore(it, it.from) }
        return items
    }

    /** [act] on each of [items]; whatever ends it, what it did by then is kept as one change, and said. */
    private suspend fun <T, S : FileStep> each(items: List<T>, words: (List<String>) -> String, name: (T) -> String, act: suspend (T) -> S): List<S> {
        val steps = mutableListOf<S>()
        try {
            items.forEach { steps += act(it) }
        } catch (failed: IOException) {
            throw if (steps.isEmpty()) failed else IOException("${words(items.take(steps.size).map(name))}. Then it stopped: ${failed.message}", failed)
        } finally {
            withContext(NonCancellable) {
                stateHolder.mutations.withLock {
                    changes.record(words(items.take(steps.size).map(name)), steps)
                    tasks.publishTrash()
                    follower.refresh(steps.flatMap { it.paths })
                }
            }
        }
        return steps
    }

    private fun carrying(carried: Carried?) = stateHolder.update { it.copy(explorer = it.explorer.copy(carried = carried)) }

    private fun held(location: String) =
        HeldItem(location, File(location).name, Files.isDirectory(File(location).toPath(), LinkOption.NOFOLLOW_LINKS), follower.isWorkspace(location))

    private suspend fun said(words: String, near: String? = null) = tasks.said(words, near)

    companion object {
        fun create(
            context: Context,
            stateHolder: ICodeStateHolder,
            scope: CoroutineScope,
            tasks: TaskRunner,
            layout: RuntimeLayout,
            storage: PhoneStorage,
            git: GitCheckoutOperations,
            usage: WorkspaceUsage,
            follower: FileFollower,
            changes: FileChangeLog,
            shortcuts: FileShortcuts,
        ): FileOperationsCoordinator {
            val places = FilePlaces(layout.workspaces.root, storage)
            val transfers = StorageTransfers(stateHolder, layout.workspaces, git, storage, layout::reserveSpace, layout::allocatableBytes)
            // Shared's in the folder Android gives iCode on phone storage, and removes with it.
            val trash = FileTrash(File(context.filesDir, "trash"), File(storage.root, "Android/media/${context.packageName}/Trash"), storage, layout.workspaces)
            val operator = FileOperator(stateHolder, places, transfers, trash, follower)
            val questions = FileQuestions(stateHolder)
            val refusals = FileRefusals(places, trash, tasks, usage, follower, layout.workspaces.root)
            val operations = FileTasks(stateHolder, tasks, operator, questions, usage, follower, changes)
            val passwords = ArchivePasswords(stateHolder)
            val archives = FileArchives(places, trash, transfers, refusals, operations, changes, passwords)
            val insights = FileInsightsCoordinator(stateHolder, scope, places, follower, StorageScan(places, trash), layout.workspaces)
            return FileOperationsCoordinator(stateHolder, scope, follower, changes, operator, questions, refusals, operations, archives, passwords, insights, shortcuts)
        }
    }
}
