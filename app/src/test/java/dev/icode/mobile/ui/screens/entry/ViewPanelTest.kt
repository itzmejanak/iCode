package dev.icode.mobile.ui.screens.entry

import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.Crumb
import dev.icode.mobile.domain.files.DuplicateGroup
import dev.icode.mobile.domain.files.ExplorerView
import dev.icode.mobile.domain.files.ExplorerViews
import dev.icode.mobile.domain.files.FilesBrowserState
import dev.icode.mobile.domain.files.FilesLook
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.files.FilesSort
import dev.icode.mobile.domain.files.FilesView
import dev.icode.mobile.domain.files.ScanScope
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.files.TrashRules
import dev.icode.mobile.domain.files.TrashedItem
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure domain rules backing v2 Files: Look sheet toggles, ancestor breadcrumb, Trash detail, and view subtitles. */
class ViewPanelTest {
    @Test fun `v2 Look sheet labels and order match Files Redesign while keeping saved enum names`() {
        assertEquals(listOf("List", "Small", "Grid"), FilesView.entries.map { it.label })
        assertEquals(listOf("Name", "Changed", "Size", "Kind"), FilesLook.SORT_ORDER.map { it.label })
    }

    @Test fun `tapping the active sort turns it around and tapping a new sort uses its own first direction`() {
        val initial = FilesLook(FilesView.Detailed, FilesSort.Date, descending = true)
        assertEquals(FilesLook(FilesView.Detailed, FilesSort.Date, descending = false), initial.tapped(FilesSort.Date))
        assertEquals(FilesLook(FilesView.Detailed, FilesSort.Name, descending = false), initial.tapped(FilesSort.Name))
        assertEquals(FilesLook(FilesView.Detailed, FilesSort.Name, descending = true), initial.tapped(FilesSort.Name).tapped(FilesSort.Name))
        assertEquals(FilesLook(FilesView.Detailed, FilesSort.Size, descending = true), initial.tapped(FilesSort.Size))
    }

    @Test fun `way lists ancestor folders above the current one and trims deeper paths to the last two`() {
        val root = FilesBrowserState(StoragePlace.Private, "/data/w", "/data/w")
        assertEquals(emptyList<Crumb>(), root.way)
        assertEquals(false to emptyList<Crumb>(), root.wayShown)

        val inside = FilesBrowserState(StoragePlace.Private, "/data/w", "/data/w/my-app/src")
        assertEquals(listOf(Crumb("Workspaces", "/data/w"), Crumb("my-app", "/data/w/my-app")), inside.way)
        assertEquals(false to inside.way, inside.wayShown)

        val deep = FilesBrowserState(StoragePlace.Shared, "/sd", "/sd/Projects/RevPlayer/app/src")
        assertEquals(
            listOf(Crumb("This phone", "/sd"), Crumb("Projects", "/sd/Projects"), Crumb("RevPlayer", "/sd/Projects/RevPlayer"), Crumb("app", "/sd/Projects/RevPlayer/app")),
            deep.way,
        )
        assertEquals(
            true to listOf(Crumb("RevPlayer", "/sd/Projects/RevPlayer"), Crumb("app", "/sd/Projects/RevPlayer/app")),
            deep.wayShown,
        )
    }

    @Test fun `Trash row detail shows origin folder and remaining days`() {
        val now = TimeUnit.DAYS.toMillis(100)
        val item = TrashedItem("t1", "token.ts", "/w/app/src/token.ts", "/workspace/app/src/token.ts", "/trash/t1", StoragePlace.Private, deletedAt = now - TimeUnit.DAYS.toMillis(2), folder = false, bytes = 2048, workspace = false)
        assertEquals(28L, TrashRules.daysLeft(item, now))
        assertEquals("app/src, 28 days left", TrashRules.rowDetail(item, now))
        assertEquals(30L, TrashRules.daysLeft(item.copy(deletedAt = now - 1_000L), now))
        assertEquals(0L, TrashRules.daysLeft(item, now + TimeUnit.DAYS.toMillis(40)))
    }

    @Test fun `v2 view subtitles and comma-separated item details format concisely`() {
        val now = TimeUnit.DAYS.toMillis(50)
        val file = BrowsedItem("README.md", "/w/app/README.md", "/workspace/app/README.md", StoragePlace.Private, folder = false, bytes = 2048, changedAt = now)
        assertEquals("2.0 KB, just now", FilesRules.itemDetail(file, now))
        assertEquals("Files you opened", ExplorerViews.subtitle(ExplorerView.Recent, listOf(file)))
        assertEquals("", ExplorerViews.subtitle(ExplorerView.Trash, emptyList()))
        assertEquals("1 item, 2.0 KB", ExplorerViews.subtitle(ExplorerView.Trash, listOf(file)))
        val groups = listOf(DuplicateGroup(bytes = 4096, locations = listOf("/a", "/b", "/c")))
        assertEquals("8.0 KB more than needed", ExplorerViews.subtitle(ExplorerView.Duplicates(ScanScope.All), listOf(file), groups))
    }
}
