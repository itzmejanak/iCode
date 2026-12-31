package dev.icode.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import dev.icode.mobile.designsystem.HubDockDivider
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFloatingHub
import dev.icode.mobile.designsystem.IcodeFloatingHubHost
import dev.icode.mobile.designsystem.IcodeFloors
import dev.icode.mobile.designsystem.IcodeHubDockButton
import dev.icode.mobile.designsystem.IcodeHubTile
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.LocalPillsHidden
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.PillPlace
import dev.icode.mobile.domain.ToolBadge
import dev.icode.mobile.domain.ToolBadges
import dev.icode.mobile.domain.ToolSuggestion
import dev.icode.mobile.domain.WorkspaceTool
import dev.icode.mobile.domain.files.ExplorerView
import dev.icode.mobile.domain.notices.SettingsNotices
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.navigation.ToolPanelTab
import dev.icode.mobile.navigation.home
import dev.icode.mobile.ui.dock.DOCK_ORDER
import dev.icode.mobile.ui.dock.ToolDockState
import dev.icode.mobile.ui.screens.settings.rememberSettingSaver

/**
 * The unified floating hub (Option D compact edge notch -> flush 198dp 3x2 + Notices/Trash panel),
 * shown everywhere while an active workspace is open (`visible` = `inWorkspace && !pageOpen`),
 * hidden cleanly under sheets via [floors].
 */
@Composable
internal fun FloatingControls(
    floors: IcodeFloors,
    visible: Boolean,
    notices: NoticeHostState,
    onAll: () -> Unit,
    dock: ToolDockState,
    navigation: NavigationState,
) {
    val snapshot = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val repository = LocalWorkspacePreferencesRepository.current
    val preferences = LocalWorkspacePreferences.current
    val saver = rememberSettingSaver(preferences, "The hub's place could not be kept")
    val stored = preferences.appearance.hubPlace
    var moved by remember { mutableStateOf<PillPlace?>(null) }

    LaunchedEffect(stored) { if (stored == moved) moved = null }
    LaunchedEffect(saver.error) { saver.error?.let { gateway.dispatch(NoticeIntent.Tell(SettingsNotices.pillNotKept(it))) } }
    LaunchedEffect(visible) { if (!visible) dock.close() }

    IcodeFloatingHubHost(
        floors = floors,
        visible = visible && preferences.loaded,
        open = dock.open,
        place = moved ?: stored,
        onPlaced = { place ->
            moved = place
            saver.save { repository.setHubPlace(place) }
        },
        onOutside = dock.onOutside,
    ) {
        UnifiedWorkspaceHub(dock, notices, onAll, navigation)
    }
}

@Composable
private fun UnifiedWorkspaceHub(
    dock: ToolDockState,
    notices: NoticeHostState,
    onAll: () -> Unit,
    navigation: NavigationState,
) {
    val snapshot = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val model = navigation.model
    val suggestion = dock.suggestions.suggestion
    val previous = model.previousTool
    val onTrash = navigation.current == Route.Workspaces && snapshot.explorer.view == ExplorerView.Trash
    val trashCount = snapshot.explorer.trash.size
    val ring = rememberNoticeRing(notices, snapshot.notices, onAll)

    BackHandler(enabled = dock.open && !LocalPillsHidden.current, onBack = dock.close)

    val goTool: (WorkspaceTool) -> Unit = { tool ->
        dock.close()
        // If Trash is stacked on the current tool and the user switches to a different tool,
        // pop Trash off the current tool first so returning to that tool later shows the tool, not Trash.
        if (onTrash && tool != model.tool && !model.onMainScreen) {
            navigation.back()
        }
        val why = suggestion?.takeIf { it.tool == tool }?.why
        when (why) {
            ToolSuggestion.Why.BuildErrors -> navigation.actions.openPanel(ToolPanelTab.Problems)
            ToolSuggestion.Why.CommandEnded -> {
                suggestion.session?.let { gateway.dispatch(ICodeIntent.SelectTerminalSession(it)) }
                navigation.actions.openPanel(ToolPanelTab.Terminal)
            }
            else -> if (tool == model.tool && !model.onMainScreen) {
                navigation.show(tool.home)
            } else {
                navigation.switchTo(tool)
            }
        }
    }

    val openNotices = {
        dock.close()
        ring.onOpen()
    }

    val openTrash = {
        dock.close()
        gateway.dispatch(FilesIntent.ReadTrash)
        if (!onTrash) {
            gateway.dispatch(ICodeIntent.BrowseView(ExplorerView.Trash))
            navigation.actions.navigate(Route.Workspaces)
        }
    }

    val badges = DOCK_ORDER.associateWith { ToolBadges.of(it, snapshot) }
    val noticeTint = ring.tone?.tint
    val suggestionTint = suggestion?.why?.tone?.tint
    val wakeIsNotice = ring.awake
    val wakeTone = if (wakeIsNotice) noticeTint else (noticeTint ?: suggestionTint)
    // Only add a secondary pip when a second distinct signal is present alongside the tinted grip bar.
    val pips = listOfNotNull(suggestionTint?.takeIf { noticeTint != null && ring.unreadCount > 0 && it != noticeTint })
    val description = listOfNotNull(
        "Workspace hub",
        ring.toldTitle.takeIf { ring.awake },
        "${ring.unreadCount} unread notifications".takeIf { ring.unreadCount > 0 },
        suggestion?.let { "suggested: ${it.tool.label}, ${it.why.said}" },
    ).joinToString(", ")

    val a11yActions = buildList {
        previous?.let { add(CustomAccessibilityAction("Switch to ${it.label}") { goTool(it); true }) }
        DOCK_ORDER.forEach { tool ->
            add(CustomAccessibilityAction(toolSpoken(tool, badges.getValue(tool), suggestion)) { goTool(tool); true })
        }
        add(CustomAccessibilityAction("Notifications, ${ring.unreadCount} unread") { openNotices(); true })
        add(CustomAccessibilityAction("Trash, $trashCount items") { openTrash(); true })
    }

    IcodeFloatingHub(
        open = dock.open,
        onOpen = { if (it) dock.show() else dock.close() },
        description = description,
        awake = ring.awake || suggestion != null,
        wakeTone = wakeTone,
        wakeBadge = ring.unreadCount.takeIf { it > 0 },
        wakeIsNotice = wakeIsNotice,
        ringDegrees = ring.ringDegrees,
        pips = pips,
        actions = a11yActions,
        closeAfterMillis = OPEN_MILLIS,
        toolsContent = {
            Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                DOCK_ORDER.chunked(GRID_COLUMNS).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                        row.forEach { tool ->
                            val badge = badges.getValue(tool)
                            val active = tool == model.tool && !onTrash
                            val suggested = suggestion?.takeIf { it.tool == tool }?.why?.tone?.tint
                            val tint = when {
                                active -> IcodeColors.Accent
                                suggested != null -> suggested
                                else -> badge.tint ?: IcodeColors.TextSecondary
                            }
                            IcodeHubTile(
                                icon = tool.icon,
                                description = toolSpoken(tool, badge, suggestion),
                                tint = tint,
                                active = active,
                                suggestedTint = suggested,
                                previous = tool == previous,
                                badge = badge.count.takeIf { it > 0 },
                                workingTint = badge.dot,
                                onClick = { goTool(tool) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        },
        dockContent = {
            val bellColor = noticeTint ?: IcodeColors.TextPrimary
            val noticeBadgeBg = noticeTint ?: IcodeColors.SurfaceTrack
            val noticeBadgeFg = if (noticeTint != null) IcodeColors.BackgroundDeep else IcodeColors.TextPrimary
            IcodeHubDockButton(
                icon = Icons.Outlined.Notifications,
                label = "Notices",
                description = "Notifications, ${ring.unreadCount} unread",
                tint = bellColor,
                count = ring.unreadCount.takeIf { it > 0 },
                countBg = noticeBadgeBg,
                countFg = noticeBadgeFg,
                onClick = openNotices,
                iconModifier = Modifier.graphicsLayer {
                    rotationZ = ring.ringDegrees
                    transformOrigin = TransformOrigin(0.5f, 0f)
                },
            )
            HubDockDivider()
            val trashColor = if (onTrash) IcodeColors.Accent else IcodeColors.TextPrimary
            val trashBadgeBg = if (onTrash) IcodeColors.AccentFill.copy(alpha = TRASH_BADGE_TINT) else IcodeColors.SurfaceTrack
            val trashBadgeFg = if (onTrash) IcodeColors.Accent else IcodeColors.TextPrimary
            IcodeHubDockButton(
                icon = Icons.Outlined.DeleteOutline,
                label = "Trash",
                description = "Trash, $trashCount items",
                tint = trashColor,
                count = trashCount.takeIf { it > 0 },
                countBg = trashBadgeBg,
                countFg = trashBadgeFg,
                onClick = openTrash,
            )
        },
    )
}

private fun toolSpoken(tool: WorkspaceTool, badge: ToolBadge, suggestion: ToolSuggestion?): String = listOfNotNull(
    badge.spoken(tool),
    suggestion?.takeIf { it.tool == tool }?.let { "suggested: ${it.why.said}" },
).joinToString(", ")

private const val GRID_COLUMNS = 3
private const val OPEN_MILLIS = 6_000L
private const val TRASH_BADGE_TINT = 0.22f
