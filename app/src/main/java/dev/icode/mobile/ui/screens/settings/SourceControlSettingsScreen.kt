package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSheetOverlay
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.SettingRow
import dev.icode.mobile.designsystem.behindSheet
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.ModelChoices
import dev.icode.mobile.domain.ModelInUse
import dev.icode.mobile.domain.ModelPurpose
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.AiIconBadge
import dev.icode.mobile.ui.CodingAgentBadge
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.screens.tools.AssistantModelCommandSheet

/**
 * Source Control's settings: Git's credentials, and the model that writes commit messages
 * (docs/source-control.md) — the chat's, unless another is chosen here.
 */
@Composable
fun SourceControlSettingsScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val state = LocalICodeSnapshot.current.assistant
    val agents = LocalICodeSnapshot.current.codingAgents
    var picking by rememberSaveable { mutableStateOf(false) }
    val writer = ModelChoices.commitWriter(state.settings, agents)
    // An agent's model has its name only in the agent's own list.
    val writing = (writer as? ModelInUse.Agent)?.kind
    LaunchedEffect(writing) {
        if (writing != null && agents.models[writing].isNullOrEmpty() && writing !in agents.loadingCatalog) {
            gateway.dispatch(CodingAgentIntent.RefreshAgentCatalog(writing))
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().behindSheet(picking)) {
            IcodeTopBar("Source Control", subtitle = settingsSubtitle(Route.SourceControlSettings), onBack = actions.back)
            IcodePageColumn(Modifier.weight(1f)) {
                IcodeSection {
                    SettingRow(
                        "Git Credentials",
                        Modifier.fillMaxWidth(),
                        subtitle = "Commit identity, token and SSH key",
                        leadingIcon = Icons.Outlined.AccountTree,
                        onClick = { actions.navigate(Route.GitAuth) },
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = IcodeColors.TextSecondary)
                    }
                    SettingRow(
                        "Commit Message Model",
                        Modifier.fillMaxWidth(),
                        subtitle = ModelChoices.commitLabel(state.settings, agents) ?: "Choose a model",
                        leading = {
                            if (writer is ModelInUse.Agent) {
                                CodingAgentBadge(writer.kind, highlighted = true)
                            } else {
                                val own = writer as? ModelInUse.Own
                                AiIconBadge(
                                    AiIconResolver.resolveModel(own?.model?.id, own?.provider),
                                    highlighted = own != null,
                                    fallback = Icons.Outlined.AutoAwesome,
                                )
                            }
                        },
                        onClick = { picking = true },
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = IcodeColors.TextSecondary)
                    }
                }
            }
        }
        if (picking) {
            val close = { picking = false }
            IcodeSheetOverlay(onClose = close) {
                AssistantModelCommandSheet(
                    state,
                    agents,
                    Modifier.align(Alignment.BottomCenter),
                    onClose = close,
                    onProviders = { actions.navigate(Route.AssistantProviders) },
                    onAgents = { actions.navigate(Route.CodingAgents) },
                    onOpenAgentHub = { close(); actions.navigate(Route.CodingAgents) },
                    purpose = ModelPurpose.Commits,
                )
            }
        }
    }
}
