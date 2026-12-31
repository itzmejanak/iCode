package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.DownloadsRules
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeState

/** What a part's installer says, as a tap on its row shows it in the terminal sheet. */
data class SetupOutput(
    val title: String,
    val subtitle: String,
    /** The installer's own words. */
    val said: List<String>,
    /** How the part stands while no installer works on it: it waits, or it is ready. */
    val stands: String? = null,
) {
    val lines: List<String> get() = said + listOfNotNull(stands)

    companion object {
        /**
         * The output of every part of [shown]: what its download says now, as on the Downloads page. An installer
         * forgets its words once it is done; what it said [before] stays, and that it is ready is added.
         */
        fun of(snapshot: ICodeSnapshot, now: Readiness, shown: List<SetupPart>, before: Map<SetupPart, SetupOutput>): Map<SetupPart, SetupOutput> {
            val entries = DownloadsRules.of(snapshot).associateBy { it.id }
            return shown.associateWith { part ->
                val id = when (part) {
                    SetupPart.Linux -> DownloadsRules.RUNTIME
                    SetupPart.Tools -> DownloadsRules.TOOLS
                    SetupPart.Assistant -> now.agent?.let(DownloadsRules::agentId)
                    SetupPart.Listening -> snapshot.setup.wishes.listening?.let(DownloadsRules::voiceId)
                }
                entries[id]?.let { SetupOutput(it.title, it.terminalSubtitle, it.terminalLog) } ?: still(snapshot, now, part, before[part])
            }
        }

        /** Nothing works on [part] now: it waits, or it is done. */
        private fun still(snapshot: ICodeSnapshot, now: Readiness, part: SetupPart, before: SetupOutput?): SetupOutput {
            val name = now.name(part)
            val state = now.of(part)
            val stands = when (state) {
                PartState.Ready -> "✓ Ready"
                is PartState.Coming -> state.words
                is PartState.Failed -> state.words
                is PartState.Missing -> "Not asked for"
            }
            val said = when {
                part == SetupPart.Linux && snapshot.runtime is RuntimeState.Ready -> DownloadsRules.runtimeLog(snapshot.runtime)
                part == SetupPart.Assistant -> now.agent?.let { snapshot.codingAgents.statusOf(it).installJob?.logLines }?.ifEmpty { null } ?: before?.said
                else -> before?.said
            }.orEmpty()
            return SetupOutput(if (state == PartState.Ready) "$name · Ready" else name, before?.subtitle ?: part.title, said, stands)
        }
    }
}
