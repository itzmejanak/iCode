package dev.icode.mobile.data.files

import dev.icode.mobile.data.io.Archives
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.files.ArchiveFormat
import dev.icode.mobile.domain.files.ArchiveFormats
import dev.icode.mobile.domain.files.PasswordAsk
import java.io.File

/**
 * The passwords of locked archives (docs/workspaces-and-files.md), asked for one after another before anything is
 * unpacked. Each is tried at once, so a wrong one is said where it is typed; they are kept only here, and only until what
 * waits on them goes on.
 */
internal class ArchivePasswords(private val stateHolder: ICodeStateHolder) {
    private class Waiting(val locked: List<String>, val opened: Map<String, CharArray>, val goOn: suspend (Map<String, CharArray>) -> Unit)

    private var waiting: Waiting? = null

    /** [goOn] with the password of each of [archives] that is locked: at once when none is. */
    suspend fun open(archives: List<String>, goOn: suspend (Map<String, CharArray>) -> Unit) =
        next(Waiting(archives.filter { ArchiveFormats.of(File(it).name) == ArchiveFormat.SevenZ && Archives.locked(File(it)) }, emptyMap(), goOn))

    /** [password] for the archive asked about: it opens, and the next is asked for, or it is asked for again. */
    suspend fun tried(password: String) {
        val now = waiting ?: return
        val archive = now.locked.first()
        val text = password.toCharArray()
        if (Archives.opens(File(archive), text)) next(Waiting(now.locked.drop(1), now.opened + (archive to text), now.goOn))
        else ask(PasswordAsk(archive, tries = (stateHolder.current.explorer.password?.tries ?: 0) + 1))
    }

    fun dismiss() {
        waiting = null
        ask(null)
    }

    private suspend fun next(now: Waiting) {
        val archive = now.locked.firstOrNull()
        waiting = now.takeIf { archive != null }
        ask(archive?.let { PasswordAsk(it) })
        if (archive == null) now.goOn(now.opened)
    }

    private fun ask(password: PasswordAsk?) = stateHolder.update { it.copy(explorer = it.explorer.copy(password = password)) }
}
