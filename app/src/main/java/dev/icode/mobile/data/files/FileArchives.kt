package dev.icode.mobile.data.files

import dev.icode.mobile.data.io.ArchiveLinks
import dev.icode.mobile.data.io.ArchiveWriting
import dev.icode.mobile.data.io.Archives
import dev.icode.mobile.data.io.Unpacking
import dev.icode.mobile.data.io.deleteTree
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.WorkspaceNameRules
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.files.ArchiveFormats
import dev.icode.mobile.domain.files.Carried
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.CompressFormat
import dev.icode.mobile.domain.files.FileStep
import dev.icode.mobile.domain.files.FileTask
import dev.icode.mobile.domain.files.FileWords
import dev.icode.mobile.domain.files.HeldItem
import dev.icode.mobile.domain.files.SkippedItems
import dev.icode.mobile.domain.jobs.JobStep
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.apache.commons.compress.PasswordRequiredException

/**
 * Extract and Compress (docs/workspaces-and-files.md), inside their task. An archive is unpacked
 * into a folder staged on its destination's own volume ([FileTrash.staging]) — counted first from
 * its own index where it has one, and room made for it — then put in place as one folder or file:
 * the one folder all its entries sit in, else a folder named after it; a name already there is asked
 * about. In Private a link is made only pointing inside what was unpacked; on phone storage none is,
 * nor a name that differs from another only in case; what was left out is said. Compress writes its
 * archive the same way, then puts it in the folder under a free name. Stopped or failed, nothing
 * staged is left; what was put in place is kept, as made, to undo. Each is checked whole first, as
 * every operation is ([FileRefusals]); locked ones wait on their passwords ([ArchivePasswords]).
 */
internal class FileArchives(
    private val places: FilePlaces,
    private val trash: FileTrash,
    private val transfers: StorageTransfers,
    private val refusals: FileRefusals,
    private val tasks: FileTasks,
    private val changes: FileChangeLog,
    private val passwords: ArchivePasswords,
) {
    /** [items], of one folder, into one archive there or where [asked] says: named as asked, or after the one item or the folder. False when refused. */
    suspend fun compress(items: List<HeldItem>, asked: FilesIntent.Compress): Boolean {
        val locations = items.map { it.location }
        val format = asked.format
        val from = locations.map { File(it).parent }.distinct().singleOrNull() ?: return refused("Pack items of one folder at a time", locations.firstOrNull())
        // Among the workspaces only folders stand: packed there, it goes to the phone's Download.
        val folder = asked.into ?: from.takeUnless { it == places.workspaces.path } ?: File(places.storage.root, "Download").path
        val only = items.singleOrNull()?.let { it.name to it.folder }
        val archive = asked.name?.trim()?.takeIf { it.isNotEmpty() } ?: ArchiveFormats.archiveName(only, File(from).name.takeUnless { refusals.isPlaceTop(from) })
        refusals.packing(Carried(CarryWork.Pack(format, archive), items), folder)?.let { return refused(it, locations.first()) }
        WorkspaceNameRules.fileValidationError(archive + format.extension)?.let { return refused(it, locations.first()) }
        val names = items.map { it.name }
        val shown = JobStep("Show", ICodeIntent.ShowInFiles(folder)).takeIf { folder != from }
        tasks.run(FileTask.Compress, FileWords.subject(names), locations + File(folder, archive + format.extension).path, again = asked, ends = { tasks.placed(it, folder, refusals.nameOf(folder), shown) }, keep = { steps ->
            val made = (steps.firstOrNull() as? FileStep.Made)?.location?.let { File(it).name } ?: (archive + format.extension)
            changes.record(FileWords.compressed(names, made), steps)
        }) { compress(this, locations, folder, format, archive) }
        return true
    }

    /** What each archive holds, into the folder asked or its own, once every locked one is opened. False when refused. */
    suspend fun extract(asked: FilesIntent.Extract): Boolean {
        val goals = asked.locations.associateWith { asked.folder ?: File(it).parent.orEmpty() }
        refusal(goals)?.let { return refused(it, asked.locations.firstOrNull()) }
        passwords.open(asked.locations) { opened ->
            val late = refusal(goals)
            if (late != null) tasks.said(late, asked.locations.firstOrNull()) else unpack(asked, goals, opened)
        }
        return true
    }

    private fun refusal(goals: Map<String, String>): String? = goals.entries.firstNotNullOfOrNull { (archive, into) -> refusals.extraction(archive, into) }

    private fun unpack(asked: FilesIntent.Extract, goals: Map<String, String>, opened: Map<String, CharArray>) {
        val subject = FileWords.subject(asked.locations.map { File(it).name })
        val into = goals.values.distinct().singleOrNull()
        tasks.run(
            FileTask.Extract, subject,
            paths = goals.flatMap { (archive, folder) -> listOf(archive, File(folder, ArchiveFormats.stem(File(archive).name)).path) },
            again = asked,
            ends = { tasks.placed(it, into, into?.let(refusals::nameOf), next = null) },
            keep = tasks.kept(FileWords.extracted(subject)),
        ) {
            count(asked.locations, opened)?.let(progress::counted)
            goals.forEach { (archive, folder) -> unpack(this, archive, folder, opened[archive]) }
        }
    }

    private suspend fun refused(words: String, near: String?): Boolean {
        tasks.said(words, near)
        return false
    }

    /** How many entries [archives] hold together, where each says so: refused here, before any is written, when there is no room for them. */
    fun count(archives: List<String>, opened: Map<String, CharArray>): Long? {
        val indexes = archives.map { archive ->
            val source = File(archive)
            reading(source, opened[archive]) { Archives.index(source, formatOf(source), opened[archive]) }
        }
        transfers.roomRefusal(indexes.sumOf { it?.bytes ?: 0L })?.let { throw IOException(it) }
        return if (null in indexes) null else indexes.sumOf { it?.entries ?: 0L }
    }

    /** What [archive] holds into the folder [into]: under the name it gives itself, asked about where one is there, or as [name]. */
    suspend fun unpack(batch: FileBatch, archive: String, into: String, password: CharArray?, name: String? = null) {
        val source = File(archive)
        val format = formatOf(source)
        val shared = places.storage.contains(into)
        val staged = trash.staging(into)
        try {
            val unpacked = File(staged, UNPACKED)
            val links = if (shared) ArchiveLinks.None else ArchiveLinks.Inside
            val result = reading(source, password) { Archives.unpack(source, format, unpacked, Unpacking(links, shared, password, onEntry = batch.progress::item)) }
            if (result.skipped > 0) {
                val out = SkippedItems(if (shared) SkippedItems.NOT_ON_THE_PHONE else SkippedItems.LINKS_OUT, result.skippedItems, result.skipped, if (shared) "item" else "link")
                batch.notes += "${out.summary()} of ${source.name}. ${out.why()}"
                batch.skipped += out
            }
            val held = unpacked.listFiles().orEmpty()
            val top = if (format.single || (held.size == 1 && Files.isDirectory(held.single().toPath(), LinkOption.NOFOLLOW_LINKS))) held.single() else unpacked
            val called = name ?: if (top == unpacked) ArchiveFormats.stem(source.name) else top.name
            // Of its own beside what was unpacked, so a folder in it called "unpacked" is in no one's way.
            val made = File(File(staged, NAMED).apply { mkdirs() }, called).also { Files.move(top.toPath(), it.toPath()) }
            batch.settle(made.path, into, asking = name == null)
        } finally {
            withContext(NonCancellable) { runCatching { deleteTree(staged) } }
        }
    }

    private fun formatOf(archive: File) = ArchiveFormats.of(archive.name) ?: throw IOException("${archive.name} is not an archive iCode opens")

    /** [sources], of one folder, into one archive of [format] named [name] in [into], under a free name. */
    private suspend fun compress(batch: FileBatch, sources: List<String>, into: String, format: CompressFormat, name: String) {
        val staged = trash.staging(into)
        try {
            batch.progress.counted(sources.sumOf { countEntries(File(it).toPath()) })
            val archive = File(staged, name + format.extension)
            val packed = ArchiveWriting.pack(sources.map(::File), archive, format, batch.progress::item)
            if (packed.skippedLinks > 0) batch.notes += "${archive.name} was made without ${countOf(packed.skippedLinks, "link")}: a 7z cannot hold one"
            batch.settle(archive.path, into, asking = false)
        } finally {
            withContext(NonCancellable) { runCatching { deleteTree(staged) } }
        }
    }

    /**
     * [read] of [source], its failures said in the archive's words: a 7z read with the wrong
     * [password] decodes to nonsense, which its own checks refuse.
     */
    private fun <T> reading(source: File, password: CharArray?, read: () -> T): T = try {
        read()
    } catch (locked: PasswordRequiredException) {
        throw IOException("${source.name} needs its password")
    } catch (failed: IOException) {
        throw if (password != null) IOException("The password for ${source.name} is wrong, or the archive is damaged") else failed
    }

    private companion object {
        /** What is unpacked goes here first, so what the archive held is known before it is named. */
        const val UNPACKED = "unpacked"
        const val NAMED = "named"
    }
}
