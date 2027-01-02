package dev.icode.mobile.domain.files

import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.FileType
import dev.icode.mobile.domain.FileTypes
import dev.icode.mobile.domain.RelativeTime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One line of Details (docs/workspaces-and-files.md): what it says; a [path] has Copy beside it. */
data class PropertyRow(val label: String, val value: String, val path: Boolean = false)

object FileProperties {
    /** What [facts] are about, under their name: "Workspace", "Link to ../lib", "Code, .kt"; many, how many of each. */
    fun kind(facts: FileFacts, name: String): String = when (facts.kind) {
        null -> FileSelection.counted(facts.folders, facts.locations.size - facts.folders)
        FactKind.Folder -> "Folder"
        FactKind.Workspace -> "Workspace"
        FactKind.Link -> facts.linkTarget?.let { "Link to $it" } ?: "Link"
        FactKind.File -> kindOf(facts.type ?: FileTypes.of(name), name)
    }

    /**
     * Details of [facts]: a workspace's [branch], the size — what is inside apart, where it is a folder or many —
     * whether a file in Workspaces may run, when it changed, and its place, [path]; none for many a view gathered
     * from more than one folder. No creation time: Android keeps none.
     */
    fun rows(facts: FileFacts, path: String?, branch: String?, zone: ZoneId = ZoneId.systemDefault()): List<PropertyRow> {
        val single = facts.kind == FactKind.File || facts.kind == FactKind.Link
        val measured = facts.measured
        return listOfNotNull(
            branch?.let { PropertyRow("Branch", it) },
            PropertyRow("Size", if (measured == null) "Measuring…" else size(measured.bytes, single)),
            measured?.takeUnless { single }?.let { PropertyRow("Inside", "${counted(it.files, "file")}, ${counted(it.folders, "folder")}") },
            facts.executable?.let { PropertyRow("May run", if (it) "Yes" else "No") },
            facts.modifiedAt?.let { PropertyRow("Changed", TIME.withZone(zone).format(Instant.ofEpochMilli(it))) },
            path?.let { PropertyRow("Place", it, path = true) },
        )
    }

    /** Details of what Trash holds: when it was deleted, until when it stays, and its size. */
    fun trashed(item: TrashedItem, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<PropertyRow> {
        val deleted = Instant.ofEpochMilli(item.deletedAt)
        val day = RelativeTime.day(item.deletedAt, now, zone)?.replaceFirstChar(Char::uppercase) ?: "Today"
        return listOf(
            PropertyRow("Deleted", "$day, ${CLOCK.withZone(zone).format(deleted)}"),
            PropertyRow("Stays until", DAY.withZone(zone).format(Instant.ofEpochMilli(TrashRules.removedAt(item)))),
            PropertyRow("Size", size(item.bytes, single = !item.folder)),
        )
    }

    private fun kindOf(type: FileType, name: String): String {
        val one = FileCategories.of(type, name).one
        val ending = FilesRules.extension(name)
        return if (ending.isEmpty()) one else "$one, .$ending"
    }

    /** One file's "1.2 MB (1,234,567 bytes)"; else "340 MB". */
    private fun size(bytes: Long?, single: Boolean) = when {
        bytes == null -> "A folder could not be read"
        single -> "${ByteSize.format(bytes)} (${"%,d".format(Locale.ENGLISH, bytes)} bytes)"
        else -> ByteSize.format(bytes)
    }

    /** "1,234 files". */
    private fun counted(count: Long, one: String) = "${"%,d".format(Locale.ENGLISH, count)} ${if (count == 1L) one else one + "s"}"

    private val TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)
    private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
}
