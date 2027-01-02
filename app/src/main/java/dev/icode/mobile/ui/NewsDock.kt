package dev.icode.mobile.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeDock
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.WorkspaceTool
import dev.icode.mobile.domain.jobs.WorkJobs
import dev.icode.mobile.domain.news.News
import dev.icode.mobile.domain.news.NewsLine
import dev.icode.mobile.domain.news.NewsMark
import dev.icode.mobile.domain.news.NewsRank
import dev.icode.mobile.domain.news.NewsTone
import dev.icode.mobile.domain.news.NewsWay
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.navigation.ToolPanelTab
import dev.icode.mobile.ui.setup.SignInSheet
import dev.icode.mobile.ui.setup.addProvider
import kotlinx.coroutines.delay

/** The news to show now ([News.of]): it goes by itself where its time is up. */
@Composable
internal fun rememberNews(offers: Boolean = true, workspace: String? = null): NewsLine? {
    val snapshot = LocalICodeSnapshot.current
    var tick by remember { mutableIntStateOf(0) }
    val news = remember(snapshot, tick, offers, workspace) { News.of(snapshot, System.currentTimeMillis(), offers, workspace) }
    LaunchedEffect(news?.id, news?.until) {
        val until = news?.until ?: return@LaunchedEffect
        delay((until - System.currentTimeMillis()).coerceAtLeast(0L))
        tick++
    }
    return news
}

/**
 * The one line of news (docs/design-and-navigation.md) at the foot of Home and Files: a tap opens what it tells of,
 * its button does the one thing there is to do. [last] where nothing stands under it.
 */
@Composable
internal fun NewsDock(news: NewsLine?, actions: NavigationActions, last: Boolean = false) {
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    var output by rememberSaveable { mutableStateOf<String?>(null) }
    var skippedJob by rememberSaveable { mutableStateOf<String?>(null) }
    var signing by rememberSaveable { mutableStateOf<CodingAgentKind?>(null) }
    var gitSignIn by remember { mutableStateOf<NewsWay.GitSignIn?>(null) }
    val shown by rememberUpdatedState(news)
    DisposableEffect(gateway) { onDispose { shown?.takeIf { it.passing }?.leave?.let(gateway::dispatch) } }
    fun go(way: NewsWay) = when (way) {
        is NewsWay.Ask -> gateway.dispatch(way.intent)
        is NewsWay.Output -> output = way.job
        is NewsWay.Skipped -> skippedJob = way.job
        is NewsWay.GitSignIn -> gitSignIn = way
        NewsWay.FixClone -> actions.navigate(Route.CloneRepository)
        is NewsWay.SignIn -> signing = way.agent
        is NewsWay.AddProvider -> actions.addProvider(way.provider, gateway::dispatch)
        is NewsWay.Question -> when (val workspace = way.workspace) {
            null -> actions.outside(Route.Assistant)
            snapshot.activeWorkspaceLocation -> actions.show(Route.Assistant)
            else -> gateway.dispatch(ICodeIntent.OpenWorkspace(workspace, WorkspaceTool.Assistant))
        }
        NewsWay.Chat -> actions.navigate(Route.Assistant)
        NewsWay.Setup -> actions.navigate(Route.FirstStart)
        NewsWay.LostText -> actions.navigate(Route.DocumentRecovery)
        NewsWay.Conflicts -> actions.navigate(Route.SourceControl)
        NewsWay.Problems -> actions.openPanel(ToolPanelTab.Problems)
    }
    if (news != null) {
        IcodeDock(
            news.title,
            news.words,
            fraction = news.fraction ?: 1f.takeIf { news.tone != NewsTone.Plain && news.rank != NewsRank.Running },
            tone = news.tone.tone,
            onClick = news.opens?.let { { go(it) } },
            onLeave = news.leave?.let { { gateway.dispatch(it) } },
            last = last,
            lead = { NewsFace(news) },
            end = news.step?.let { step -> { IcodeButton(step.label, { go(step.way) }, tone = if (news.rank == NewsRank.Undo) ButtonTone.Other else ButtonTone.Go, mini = true) } },
        )
    }
    output?.let { id ->
        // The job that ended takes its sheet with it.
        val job = WorkJobs.of(snapshot).firstOrNull { it.id == id }
        if (job == null) LaunchedEffect(id) { output = null } else JobSheet(job) { output = null }
    }
    skippedJob?.let { id ->
        val job = WorkJobs.of(snapshot).firstOrNull { it.id == id && it.skipped != null }
        if (job == null) LaunchedEffect(id) { skippedJob = null } else SkippedItemsSheet(job) { skippedJob = null }
    }
    signing?.let { agent -> SignInSheet(agent, actions) { signing = null } }
    gitSignIn?.let { ask -> GitSignInSheet(ask.host, ask.retry, actions) { gitSignIn = null } }
}

@Composable
private fun NewsFace(news: NewsLine) {
    val face = news.mark.face
    if (face != null) {
        DockFace(face)
    } else {
        val tint = when (news.tone) {
            NewsTone.Amber -> IcodeColors.Amber
            NewsTone.Red -> IcodeColors.Error
            else -> IcodeColors.TextSecondary
        }
        KitIcon(news.mark.icon, tint)
    }
}

private val NewsMark.icon: ImageVector
    get() = when (this) {
        NewsMark.Trash -> Icons.Outlined.Delete
        NewsMark.Done -> Icons.Outlined.Check
        NewsMark.LeftOut -> Icons.Outlined.Schedule
        NewsMark.Account -> Icons.Outlined.Lock
        NewsMark.Update -> Icons.Outlined.Download
        NewsMark.Text -> Icons.Outlined.Description
        NewsMark.Linux -> Icons.Outlined.Terminal
        NewsMark.Tools -> Icons.Outlined.Extension
        NewsMark.Agent -> Icons.Outlined.SmartToy
        NewsMark.Voice -> Icons.Outlined.GraphicEq
        NewsMark.Git -> IcodeIcons.Branch
        NewsMark.Files -> Icons.Outlined.ContentCopy
        else -> Icons.Outlined.WarningAmber
    }

private val NewsTone.tone: IcodeTone
    get() = when (this) {
        NewsTone.Plain, NewsTone.Accent -> IcodeTone.Accent
        NewsTone.Amber -> IcodeTone.Warning
        NewsTone.Red -> IcodeTone.Error
        NewsTone.Green -> IcodeTone.Success
    }

/** The assistant at the start of a bar. */
@Composable
internal fun DockFace(state: PearState) = Pear(state, Modifier.size(IcodeKit.PearDock))
