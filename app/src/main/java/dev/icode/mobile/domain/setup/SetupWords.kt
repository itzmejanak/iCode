package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.CodingAgentKind

/** What the setup's rows and bars say: one line each. The whole output stays on the Downloads page. */
internal object SetupWords {
    const val STOPPED = "It was stopped"
    const val NOT_STARTED = "It could not be started"

    /** An agent's download as "122 of 255 MB" where it can be counted, else the step it is at. */
    fun download(job: AgentInstallJob, agent: CodingAgentKind): String {
        val total = SetupDefaults.sizeMb(agent)
        val fraction = job.fraction
        if (total != null && fraction != null && fraction < 1f) return "${(fraction * total).toInt()} of ${ByteSize.fromMegabytes(total)}"
        return job.phase.trim().ifEmpty { "Installing…" }
    }

    /** An agent's job on its card and on Downloads: the step it is at, or why it stopped, short where that is known. */
    fun job(job: AgentInstallJob): String {
        val said = job.phase.ifBlank { job.logLines.lastOrNull().orEmpty() }.ifBlank { "Working…" }
        val failed = !job.running && job.exitCode != null && job.exitCode != 0
        return if (failed) reason(said) ?: said else said
    }

    /** Why a part stopped, from [raw]: what the installer said last. */
    fun failure(raw: String?): String = reason(raw) ?: "It could not be installed"

    private fun reason(raw: String?): String? {
        val said = raw.orEmpty().lowercase()
        return when {
            NO_ROOM.any { it in said } -> "Not enough free space"
            OFFLINE.any { it in said } -> "No internet"
            UNTRUSTED.any { it in said } -> "No secure connection"
            CUT_OFF.any { it in said } -> "The download was cut off"
            "checksum" in said || "sha-256" in said -> "The download was damaged"
            "does not start" in said -> "It does not start on this phone"
            else -> null
        }
    }

    private val NO_ROOM = listOf("no space left", "enospc", "free space", "not enough space", "mb needed", "gb needed")
    private val OFFLINE = listOf("no such host", "unable to resolve", "temporary failure resolving", "temporary failure in name", "network is unreachable", "unknownhost", "no internet")
    private val UNTRUSTED = listOf("x509", "certificate", "tls: ")
    private val CUT_OFF = listOf("download", "connection", "timeout", "timed out", "reset by peer", "eof", "fetch", "stream", "http ")
}
