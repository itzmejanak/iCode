package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.CodingAgentKind

/** What the setup's rows and bars say: one line each. The whole output is a tap away ([SetupOutput]), and on the Downloads page. */
internal object SetupWords {
    const val STOPPED = "It was stopped"
    const val NOT_STARTED = "It could not be started"

    /** An agent's download as "116 of 243 MB": as its installer counts it, or by the share it says; else the step it is at. */
    fun download(job: AgentInstallJob, agent: CodingAgentKind): String {
        val last = job.logLines.lastOrNull()
        if (last != null && COUNTED in last) counted(job, agent)?.let { (done, all) -> return "$done of ${ByteSize.fromMegabytes(all)}" }
        val fraction = job.fraction
        val total = SetupDefaults.offer(agent).mb
        if (fraction != null && fraction < 1f && (last == null || '%' in last)) return "${(fraction * total).toInt()} of ${ByteSize.fromMegabytes(total)}"
        return job.phase.trim().ifEmpty { "Installing…" }
    }

    /** How much of the agent is here, over all its files. */
    fun share(job: AgentInstallJob, agent: CodingAgentKind): Float? = counted(job, agent)?.let { (done, all) -> done.toFloat() / all } ?: job.fraction

    /** The MB that came, of all: an installer counts each file from 0, and Codex, for one, comes as two. */
    private fun counted(job: AgentInstallJob, agent: CodingAgentKind): Pair<Int, Int>? {
        val counts = job.logLines.mapNotNull(COUNTED::find).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        val (done, size) = counts.lastOrNull() ?: return null
        val before = counts.zipWithNext().sumOf { (one, next) -> if (next.second != one.second || next.first < one.first) one.second else 0 }
        return before + done to maxOf(before + size, SetupDefaults.offer(agent).mb)
    }

    /** An agent's job on its card and on Downloads: the step it is at, or why it stopped, short where that is known. */
    fun job(job: AgentInstallJob): String {
        val said = job.phase.ifBlank { job.logLines.lastOrNull().orEmpty() }.ifBlank { "Working…" }
        val failed = !job.running && job.exitCode != null && job.exitCode != 0
        return if (failed) reason(said) ?: said else said
    }

    /** Why a part stopped, from [raw]: what the installer said last. */
    fun failure(raw: String?): String = reason(raw) ?: "It could not be installed"

    /** Why, in a few words where that is known, else as it was said. */
    fun short(raw: String): String = reason(raw) ?: raw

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

    /** "  48% (58 / 122 MB)", "58 of 63 MB". */
    private val COUNTED = Regex("(\\d+) (?:/|of) (\\d+) MB")

    private val NO_ROOM = listOf("free up", "no space left", "enospc", "free space", "not enough space", "mb needed", "gb needed")
    private val OFFLINE = listOf("no such host", "unable to resolve", "temporary failure resolving", "temporary failure in name", "network is unreachable", "unknownhost", "no internet")
    private val UNTRUSTED = listOf("x509", "certificate", "tls: ")
    private val CUT_OFF = listOf("download", "connection", "timeout", "timed out", "reset by peer", "eof", "fetch", "stream", "http ")
}
