package dev.icode.mobile.data.agents

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Linux carries the coding agents: they are looked for once it is there and one is meant — in use, asked for,
 * or any while the user never chose — and what was known of them goes when Linux goes.
 */
internal suspend fun followLinux(stateHolder: ICodeStateHolder, choiceMade: Boolean, update: ((CodingAgentsState) -> CodingAgentsState) -> Unit, refresh: suspend () -> Unit) {
    fun meant(snapshot: ICodeSnapshot): Boolean? = when (snapshot.runtime) {
        RuntimeState.Unknown -> null
        is RuntimeState.Ready -> !choiceMade || snapshot.codingAgents.activeAgent != null || snapshot.setup.wishes.agent != null
        else -> false
    }
    stateHolder.snapshot.map { meant(it) to (it.runtime is RuntimeState.Ready) }.distinctUntilChanged().collect { (meant, linux) ->
        if (meant == true) {
            try {
                refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                update { it.copy(checking = false, hostError = failed.message ?: "The coding agents could not be started") }
            }
        } else if (meant == false && !linux) {
            update { state -> state.copy(checked = false, hostError = null, statuses = state.statuses.mapValues { (_, status) -> status.copy(installed = false, running = false, starting = false, version = null, installJob = null) }) }
        }
    }
}
