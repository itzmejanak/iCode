package dev.icode.mobile.domain

import dev.icode.mobile.domain.setup.SetupTools
import dev.icode.mobile.domain.setup.SetupWords
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState

/** Category of an entry shown on iCode's unified Downloads page. */
enum class DownloadKind { Runtime, Tools, CodingAgent, Voice, AppUpdate, Git, Transfer }

/** Lifecycle status of an entry on the Downloads page. */
enum class DownloadStatus { Active, Ready, Failed }

/**
 * One unified download or background install item projected from [ICodeSnapshot] for
 * [dev.icode.mobile.ui.screens.entry.DownloadsScreen] and the Launcher status-bar badge.
 */
data class DownloadEntry(
    val id: String,
    val kind: DownloadKind,
    val status: DownloadStatus,
    val title: String,
    val subtitle: String,
    /** Normalized `0f..1f` progress when measurable; null when indeterminate. */
    val fraction: Float? = null,
    /** Short right-hand readout such as `"52%"`, `"5 / 9"`, `"Ready"`, or `"Failed"`. */
    val readout: String,
    val cancelIntent: ICodeIntent? = null,
    val actionLabel: String? = null,
    val actionIntent: ICodeIntent? = null,
    /** Optional place to open full details for this entry. */
    val openPlace: BackgroundPlace? = null,
    /** Live or error output lines for the Terminal Output Sheet; empty when none. */
    val terminalLog: List<String> = emptyList(),
    val terminalSubtitle: String = "",
)

object DownloadsRules {
    const val RUNTIME = "runtime"
    const val TOOLS = "runtime-tools"

    fun voiceId(modelId: String): String = "voice:$modelId"

    fun agentId(kind: CodingAgentKind): String = "coding-agent:${kind.id}"

    /** Every active, ready-to-install, or failed download/install currently tracked in [snapshot]. */
    fun of(snapshot: ICodeSnapshot): List<DownloadEntry> = buildList {
        runtimeEntry(snapshot)?.let(::add)
        runtimeToolsEntry(SetupTools.work(snapshot))?.let(::add)
        codingAgentEntries(snapshot.codingAgents).forEach(::add)
        snapshot.voice.localModels.downloads.mapNotNull(::voiceEntry).forEach(::add)
        appUpdateEntry(snapshot.web.update)?.let(::add)
        gitEntry(snapshot)?.let(::add)
        snapshot.tasks.filterNot { it.quiet }.forEach { add(taskEntry(it)) }
    }

    /** Number of currently running downloads/installs shown as a subtle badge on the Launcher bar. */
    fun activeCount(snapshot: ICodeSnapshot): Int = of(snapshot).count { it.status == DownloadStatus.Active }

    private fun runtimeEntry(snapshot: ICodeSnapshot): DownloadEntry? {
        val actionWord = when (snapshot.runtimeInstallReason) {
            RuntimeInstallReason.Initial -> "Installing"
            RuntimeInstallReason.Repair -> "Repairing"
            RuntimeInstallReason.Reset -> "Resetting"
        }
        return when (val rt = snapshot.runtime) {
            is RuntimeState.Downloading -> DownloadEntry(
                id = RUNTIME,
                kind = DownloadKind.Runtime,
                status = DownloadStatus.Active,
                title = "$actionWord Linux Runtime",
                subtitle = "${rt.label} · ${rt.transferred}",
                fraction = rt.fraction,
                readout = rt.fraction?.let(::percentOf) ?: "…",
                openPlace = BackgroundPlace.Runtime,
                terminalLog = runtimeLog(rt),
                terminalSubtitle = "Ubuntu 24.04 · ARM64",
            )
            is RuntimeState.Installing -> DownloadEntry(
                id = RUNTIME,
                kind = DownloadKind.Runtime,
                status = DownloadStatus.Active,
                title = "$actionWord Linux Runtime",
                subtitle = listOfNotNull(rt.label, rt.counts?.let { "$it files" }).joinToString(" · "),
                fraction = rt.fraction,
                readout = rt.fraction?.let(::percentOf) ?: rt.step.name,
                openPlace = BackgroundPlace.Runtime,
                terminalLog = runtimeLog(rt),
                terminalSubtitle = "Ubuntu 24.04 · ARM64",
            )
            is RuntimeState.Failed -> DownloadEntry(
                id = RUNTIME,
                kind = DownloadKind.Runtime,
                status = DownloadStatus.Failed,
                title = "Linux Runtime failed",
                subtitle = rt.reason,
                fraction = 1f,
                readout = "Failed",
                actionLabel = if (rt.recoverable) "Retry" else null,
                actionIntent = if (rt.recoverable) snapshot.runtimeInstallReason.intent else null,
                openPlace = BackgroundPlace.Runtime,
                terminalLog = runtimeLog(rt),
                terminalSubtitle = "Ubuntu 24.04 · Failed",
            )
            else -> null
        }
    }

    /** What installing Linux says, step by step, for the terminal sheet. */
    fun runtimeLog(runtime: RuntimeState): List<String> = buildList {
        add("$ icode-runtime install --base ubuntu-24.04-arm64")
        when (runtime) {
            is RuntimeState.Downloading -> {
                add(runtime.label)
                add("Transferred: ${runtime.transferred}")
            }
            is RuntimeState.Installing -> {
                add("✓ archive SHA-256 verified")
                add(runtime.label)
                runtime.counts?.let { add("Progress: $it files") }
            }
            is RuntimeState.Failed -> add("Error: ${runtime.reason}")
            is RuntimeState.Ready -> add("✓ ${runtime.release}")
            is RuntimeState.NotInstalled -> add(runtime.reason)
            RuntimeState.Unknown -> add("Checking runtime state…")
        }
    }

    private fun runtimeToolsEntry(work: RuntimeToolWork?): DownloadEntry? {
        work ?: return null
        val failure = work.failure
        val detail = failure ?: listOfNotNull(work.step, work.item).joinToString(" · ").ifEmpty { "Working…" }
        val pct = work.overallFraction?.let(::percentOf) ?: work.counts ?: "…"
        return DownloadEntry(
            id = TOOLS,
            kind = DownloadKind.Tools,
            status = if (failure != null) DownloadStatus.Failed else DownloadStatus.Active,
            title = if (failure != null) "${work.activeTool?.name ?: "Runtime tools"} failed" else work.headline,
            subtitle = detail,
            fraction = if (failure != null) 1f else work.overallFraction,
            readout = if (failure != null) "Failed" else pct,
            cancelIntent = ICodeIntent.CancelRuntimeTools.takeIf { work.cancellable },
            actionLabel = if (failure != null) "Dismiss" else null,
            actionIntent = if (failure != null) ICodeIntent.DismissRuntimeTools else null,
            openPlace = BackgroundPlace.RuntimeTools,
            terminalLog = work.log.ifEmpty { listOf(detail) },
            terminalSubtitle = "Ubuntu 24.04 · Package Installer",
        )
    }

    private fun codingAgentEntries(state: CodingAgentsState): List<DownloadEntry> =
        state.statuses.values.mapNotNull { status ->
            val job = status.installJob ?: return@mapNotNull null
            val failed = !job.running && job.exitCode != null && job.exitCode != 0
            if (!job.running && !failed) return@mapNotNull null
            val verb = when (job.kind) {
                "update" -> "Updating"
                "uninstall", "remove" -> "Removing"
                else -> "Installing"
            }
            val detail = SetupWords.job(job)
            DownloadEntry(
                id = agentId(status.kind),
                kind = DownloadKind.CodingAgent,
                status = if (failed) DownloadStatus.Failed else DownloadStatus.Active,
                title = if (failed) "${status.kind.displayName} ${job.kind} failed" else "$verb ${status.kind.displayName}",
                subtitle = detail,
                fraction = if (failed) 1f else job.fraction,
                readout = when {
                    failed -> "Failed"
                    job.fraction != null -> percentOf(job.fraction)
                    else -> "…"
                },
                actionLabel = if (failed && job.kind != "uninstall" && job.kind != "remove") "Retry" else null,
                actionIntent = if (failed && job.kind != "uninstall" && job.kind != "remove") {
                    CodingAgentIntent.InstallAgent(status.kind, update = job.kind == "update")
                } else {
                    null
                },
                openPlace = BackgroundPlace.CodingAgents,
                terminalLog = job.logLines.ifEmpty { listOf(job.phase.ifBlank { detail }) },
                terminalSubtitle = "${status.kind.displayName} · Agent Installer",
            )
        }

    private fun voiceEntry(download: LocalModelDownloadState): DownloadEntry? {
        val spec = LocalModelCatalog.byId(download.modelId) ?: return null
        val failure = download.error
        return DownloadEntry(
            id = voiceId(spec.id),
            kind = DownloadKind.Voice,
            status = if (failure != null) DownloadStatus.Failed else DownloadStatus.Active,
            title = if (failure != null) "${spec.name} failed" else "Downloading ${spec.name}",
            subtitle = failure ?: download.words,
            fraction = if (failure != null) 1f else download.progress,
            readout = if (failure != null) "Failed" else download.progress?.let(::percentOf) ?: "…",
            cancelIntent = LocalModelIntent.CancelDownload(spec.id),
            actionLabel = if (failure != null) "Retry" else null,
            actionIntent = if (failure != null) LocalModelIntent.Download(spec.id) else null,
            openPlace = BackgroundPlace.Voice,
            terminalLog = LocalModelCatalog.partsOf(spec).map { "${it.name} · ${ByteSize.fromMegabytes(it.sizeMb)}" } + (failure?.let { "Error: $it" } ?: download.words),
            terminalSubtitle = "Voice · On this phone",
        )
    }

    private fun appUpdateEntry(update: UpdateCheck): DownloadEntry? = when (update) {
        is UpdateCheck.Downloading -> DownloadEntry(
            id = "app-update",
            kind = DownloadKind.AppUpdate,
            status = DownloadStatus.Active,
            title = "iCode ${update.versionName} Update",
            subtitle = "${update.transferred} · SHA-256",
            fraction = update.fraction,
            readout = update.fraction?.let(::percentOf) ?: "…",
            cancelIntent = WebIntent.CancelUpdateDownload,
        )
        is UpdateCheck.ReadyToInstall -> DownloadEntry(
            id = "app-update",
            kind = DownloadKind.AppUpdate,
            status = DownloadStatus.Ready,
            title = "iCode ${update.versionName} Update",
            subtitle = "Downloaded · SHA-256 verified",
            fraction = 1f,
            readout = "Ready",
            actionLabel = "Install APK",
            actionIntent = WebIntent.InstallDownloadedUpdate,
        )
        else -> null
    }

    private fun gitEntry(snapshot: ICodeSnapshot): DownloadEntry? {
        val op = snapshot.gitOperation
        return when (op) {
            is GitOperationState.Running -> {
                if (op.label !in GitTransferLabel.ALL) return null
                val clone = op.label == GitTransferLabel.CLONING
                val name = if (clone) snapshot.cloneName else snapshot.activeWorkspace
                val phase = op.progress?.phase ?: "Contacting remote…"
                DownloadEntry(
                    id = "git",
                    kind = DownloadKind.Git,
                    status = DownloadStatus.Active,
                    title = listOfNotNull(op.label, name.ifBlank { null }).joinToString(" "),
                    subtitle = phase,
                    fraction = op.fraction,
                    readout = op.fraction?.let(::percentOf) ?: "…",
                    cancelIntent = ICodeIntent.CancelGitTransfer,
                    openPlace = if (clone) BackgroundPlace.Clone else BackgroundPlace.Sync,
                    terminalLog = op.transcript.ifEmpty { listOf("$ git ${op.label.lowercase()}…") },
                    terminalSubtitle = name.ifBlank { "Git transfer" },
                )
            }
            is GitOperationState.Failed -> {
                if (op.label !in GitTransferLabel.ALL) return null
                DownloadEntry(
                    id = "git",
                    kind = DownloadKind.Git,
                    status = DownloadStatus.Failed,
                    title = "${op.label} failed",
                    subtitle = op.reason,
                    fraction = 1f,
                    readout = "Failed",
                    terminalLog = op.transcript.ifEmpty { listOf(op.reason) },
                    terminalSubtitle = "Git error",
                )
            }
            else -> null
        }
    }

    private fun taskEntry(task: WorkTask): DownloadEntry {
        val failure = task.failure
        val frac = task.fraction
        val counts = task.counts
        return DownloadEntry(
            id = "task:${task.id}",
            kind = DownloadKind.Transfer,
            status = if (failure != null) DownloadStatus.Failed else DownloadStatus.Active,
            title = task.title,
            subtitle = failure ?: task.currentItem ?: task.subject,
            fraction = if (failure != null) 1f else frac,
            readout = when {
                failure != null -> "Failed"
                frac != null -> percentOf(frac)
                counts != null -> counts
                else -> "…"
            },
            cancelIntent = ICodeIntent.CancelTask(task.id).takeIf { failure == null && task.cancellable },
            actionLabel = if (failure != null) "Dismiss" else null,
            actionIntent = if (failure != null) ICodeIntent.DismissTask(task.id) else null,
            openPlace = BackgroundPlace.Task(task.id),
        )
    }
}
