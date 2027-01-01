package dev.icode.mobile.ui

import androidx.compose.runtime.Composable
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.jobs.JobState
import dev.icode.mobile.domain.jobs.WorkJob

/** What [job] does, live, in the terminal sheet: from Downloads and from the line of news. */
@Composable
internal fun JobSheet(job: WorkJob, onClose: () -> Unit) {
    val gateway = LocalICodeGateway.current
    TerminalOutputSheet(
        title = job.title,
        words = job.words,
        lines = job.output,
        onClose = onClose,
        tone = when (job.state) {
            JobState.Running, JobState.Waiting -> IcodeTone.Neutral
            JobState.Ready, JobState.Done -> IcodeTone.Success
            JobState.Failed -> IcodeTone.Error
        },
        fraction = job.fraction,
        onOpenTerminal = { gateway.dispatch(ICodeIntent.OpenOutputInTerminal(job.id, job.title, job.output)) }.takeIf { LocalICodeSnapshot.current.runtimeHealthy },
    )
}
