package dev.icode.mobile.data.files

import dev.icode.mobile.data.io.tallyTree
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.files.FileTask
import dev.icode.mobile.domain.files.FileWords
import dev.icode.mobile.domain.files.StoragePlace
import java.io.File

/**
 * Folders and packed files of the phone become workspaces (docs/workspaces-and-files.md): one job with Stop and Retry,
 * however many they are. Each is made aside and put in its place once it is whole; what had to stay out is kept by name.
 */
internal class WorkspaceImport(
    private val workspaces: File,
    private val refusals: FileRefusals,
    private val passwords: ArchivePasswords,
    private val archives: FileArchives,
    private val tasks: FileTasks,
) {
    suspend fun start(asked: FilesIntent.Import) {
        val near = asked.items.firstOrNull()?.location ?: return
        refusals.import(asked.items)?.let { return tasks.said(it, near) }
        val packed = asked.items.map { it.location }.filterNot { File(it).isDirectory }
        passwords.open(packed) { opened ->
            val late = refusals.import(asked.items)
            if (late != null) tasks.said(late, near) else run(asked, packed, opened)
        }
    }

    private fun run(asked: FilesIntent.Import, packed: List<String>, opened: Map<String, CharArray>) {
        val targets = asked.items.associate { it.location to File(workspaces, it.name).path }
        val folders = targets.keys - packed.toSet()
        val names = asked.items.map { it.name }
        val place = StoragePlace.Private.label
        var size: String? = null
        tasks.run(
            task = if (folders.isEmpty()) FileTask.Extract else FileTask.Copy,
            subject = FileWords.subject(names),
            paths = (targets.keys + targets.values).toList(),
            into = place,
            again = asked,
            ends = { steps -> tasks.placed(steps, workspaces.path, place, next = null)?.let { it.copy(words = size ?: it.words) } },
            keep = tasks.kept(FileWords.copied(names, place)),
        ) {
            archives.count(packed, opened)?.let { progress.counted(it + count(folders)) }
            asked.items.forEach { item ->
                if (item.location in folders) copy(item.location, targets.getValue(item.location))
                else archives.unpack(this, item.location, workspaces.path, opened[item.location], item.name)
            }
            val came = targets.values.map { tallyTree(File(it)) }
            size = "${ByteSize.format(came.sumOf { it.bytes ?: 0L })}, ${countOf(came.sumOf { it.files }, "file")}"
        }
    }
}
