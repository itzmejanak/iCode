package dev.icode.mobile.data.workspace

import dev.icode.mobile.domain.files.FilesBrowserState
import dev.icode.mobile.domain.files.StoragePlace
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * One place a user goes through folders from (docs/workspaces-and-files.md): the explorer, or a page that chooses a folder.
 * [list] reads a folder, told whether it was the one shown; an older listing still running stops, and is never
 * [publish]ed after a newer one.
 */
internal class FolderBrowser(
    private val scope: CoroutineScope,
    private val list: (path: String, shown: Boolean) -> FilesBrowserState,
    private val publish: (FilesBrowserState?) -> Unit,
) {
    /** Where it goes next, decided as each request arrives; null: it is not open. */
    @Volatile var at: String? = null
        private set
    private var job: Job? = null
    private val lastIn = ConcurrentHashMap<StoragePlace, String>()

    /** Where it was last in [place]. */
    fun lastIn(place: StoragePlace): String? = lastIn[place]

    fun go(path: String) = read(path, shown = false)

    /** The folder shown, read again. */
    fun again() {
        at?.let { read(it, shown = true) }
    }

    @Synchronized fun close() {
        at = null
        job?.cancel()
        publish(null)
    }

    @Synchronized private fun read(path: String, shown: Boolean) {
        at = path
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            val listed = list(path, shown)
            synchronized(this@FolderBrowser) {
                if (!isActive) return@launch
                at = listed.path
                if (!listed.gone) lastIn[listed.place] = listed.path
                publish(listed)
            }
        }
    }
}
