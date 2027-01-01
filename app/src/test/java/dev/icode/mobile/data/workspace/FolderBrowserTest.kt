package dev.icode.mobile.data.workspace

import dev.icode.mobile.domain.files.FilesBrowserState
import dev.icode.mobile.domain.files.StoragePlace
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Going through folders (docs/workspaces-and-files.md): the newest asked for is the one shown, and a folder that went says so. */
class FolderBrowserTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val published = Collections.synchronizedList(mutableListOf<FilesBrowserState?>())
    private val asked = Collections.synchronizedList(mutableListOf<Pair<String, Boolean>>())
    private val slow = CountDownLatch(1)
    private val deleted = mutableSetOf<String>()

    private val browser = FolderBrowser(scope, { path, shown ->
        asked += path to shown
        if (path == "/w/slow") slow.await(5, TimeUnit.SECONDS)
        FilesBrowserState(StoragePlace.Private, "/w", path, gone = path in deleted)
    }) { published += it }

    @After fun stop() {
        slow.countDown()
        scope.cancel()
    }

    private fun until(condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            assertTrue("waited too long: $published", System.nanoTime() < end)
            Thread.sleep(5)
        }
    }

    @Test fun `a slow listing never comes after a newer one`() {
        browser.go("/w/slow")
        until { asked.isNotEmpty() }
        browser.go("/w/app")
        until { published.isNotEmpty() }
        slow.countDown()
        Thread.sleep(50)
        assertEquals(listOf("/w/app"), published.map { it?.path })
        assertEquals("/w/app", browser.at)
    }

    @Test fun `read again it knows it was shown, and a folder that went is not gone back to`() {
        browser.go("/w/app")
        until { published.size == 1 }
        browser.go("/w/app/src")
        until { published.size == 2 }
        deleted += "/w/app/src"
        browser.again()
        until { published.size == 3 }
        assertEquals("/w/app/src" to true, asked.last())
        assertEquals(true, published.last()?.gone)
        deleted += "/w/other"
        browser.go("/w/other")
        until { published.size == 4 }
        assertEquals("/w/app/src", browser.lastIn(StoragePlace.Private))
    }

    @Test fun `closed it reads nothing more`() {
        browser.go("/w/app")
        until { published.size == 1 }
        browser.close()
        assertNull(published.last())
        browser.again()
        assertEquals(1, asked.size)
    }
}
