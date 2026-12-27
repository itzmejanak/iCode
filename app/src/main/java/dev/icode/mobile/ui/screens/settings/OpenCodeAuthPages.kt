package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeTextField
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.IndeterminateProgressTrack
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.SectionLabel
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.OpenCodeAuthRules
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.copyText

/**
 * Dynamic OpenCode Accounts & Subscriptions page backed by `/api/integration` and `/api/credential`.
 * Supports OpenCode Go/Console, ChatGPT, Claude, Copilot, and API keys inside one cohesive sheet.
 */
@Composable
internal fun OpenCodeAccountsPage(
    status: CodingAgentStatus,
    agents: CodingAgentsState,
    modifier: Modifier,
    onBack: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val gateway = LocalICodeGateway.current
    val kind = status.kind
    val flow = agents.loginFlow?.takeIf { it.agent == kind }
    val integrations = agents.integrationsOf(kind)
    val credentials = agents.credentialsOf(kind)
    val loadingAuth = agents.isLoadingIntegrations(kind)
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedMethodKey by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var confirmDisconnectId by rememberSaveable { mutableStateOf<String?>(null) }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var accountLabel by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var submitting by rememberSaveable(flow?.loginId, flow?.state, flow?.error) { mutableStateOf(false) }
    var copied by rememberSaveable(flow?.userCode) { mutableStateOf(false) }
    var openedUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var answers by rememberSaveable(stateSaver = ANSWERS_SAVER) { mutableStateOf(emptyMap()) }

    val selected = remember(integrations, selectedId) {
        selectedId?.let { id -> integrations.firstOrNull { it.id == id } }
    }
    LaunchedEffect(kind) { gateway.dispatch(CodingAgentIntent.LoadOpenCodeIntegrations(kind)) }
    LaunchedEffect(flow?.loginId, flow?.url, flow?.state, flow?.userCode) {
        val url = flow?.url
        if (flow?.state == "pending" && !url.isNullOrBlank() && flow.userCode.isNullOrBlank() && openedUrl != url) {
            openedUrl = url
            gateway.dispatch(ICodeIntent.OpenExternalUrl(url))
        }
    }

    val handleBack = {
        when {
            flow?.state == "pending" -> gateway.dispatch(CodingAgentIntent.CancelAgentLogin(kind, flow.loginId))
            flow != null -> gateway.dispatch(CodingAgentIntent.ClearAgentLoginFlow)
            selected != null -> { selectedId = null; selectedMethodKey = null; apiKey = ""; accountLabel = ""; answers = emptyMap() }
            else -> onBack()
        }
    }
    val sheetTitle = when {
        flow != null -> "Sign in to ${integrations.firstOrNull { it.id == flow.integrationId }?.name ?: kind.displayName}"
        selected != null -> selected.name
        else -> "${kind.displayName} Accounts"
    }
    val sheetSub = when {
        !flow?.userCode.isNullOrBlank() -> "One-time device verification"
        flow != null -> "Account & authentication"
        selected != null -> "Choose a sign-in method"
        else -> "Subscriptions & built-in providers"
    }

    IcodeBottomSheet(title = sheetTitle, subtitle = sheetSub, onBack = handleBack, onClose = onClose, modifier = modifier) {
        if (flow != null) {
            when (flow.state) {
                "done" -> {
                    NoticeCard(IcodeTone.Success, Modifier.fillMaxWidth(), title = "Account connected", icon = Icons.Outlined.CheckCircle) {
                        Text(status.accountLabel?.let { "Connected as $it. Models refreshed." } ?: "Verified and saved. Models are refreshing.", style = IcodeType.Caption)
                    }
                    PrimaryButton("Done", { gateway.dispatch(CodingAgentIntent.ClearAgentLoginFlow); selectedId = null; selectedMethodKey = null }, Modifier.fillMaxWidth())
                }
                "starting" -> {
                    IcodeCard(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                            IndeterminateProgressTrack(Modifier.fillMaxWidth())
                            Text("Preparing sign-in…", style = IcodeType.Body)
                        }
                    }
                    IcodeTextButton("Cancel", handleBack, Modifier.fillMaxWidth(), compact = true)
                }
                "error" -> {
                    NoticeCard(IcodeTone.Error, Modifier.fillMaxWidth(), title = "Sign-in didn't finish", icon = Icons.Outlined.ErrorOutline) {
                        Text(flow.error ?: "Could not complete sign-in. Try again.", style = IcodeType.Caption)
                    }
                    val actionUrl = flow.actionUrl
                    if (!actionUrl.isNullOrBlank()) {
                        PrimaryButton("Open Verification Link", { gateway.dispatch(ICodeIntent.OpenExternalUrl(actionUrl)) }, Modifier.fillMaxWidth())
                        SecondaryButton("Try again", { gateway.dispatch(CodingAgentIntent.ClearAgentLoginFlow) }, Modifier.fillMaxWidth())
                    } else {
                        PrimaryButton("Try again", { gateway.dispatch(CodingAgentIntent.ClearAgentLoginFlow) }, Modifier.fillMaxWidth())
                    }
                    IcodeTextButton("Back", handleBack, Modifier.fillMaxWidth(), compact = true)
                }
                else -> {
                    val userCode = flow.userCode
                    val url = flow.url
                    when {
                        !userCode.isNullOrBlank() -> {
                            DeviceCodeCard(
                                code = userCode, url = url, copied = copied,
                                onCopy = { copyText(context, "${kind.displayName} sign-in code", userCode, "Sign-in code", gateway::dispatch); copied = true },
                                onOpenBrowser = { url?.let { gateway.dispatch(ICodeIntent.OpenExternalUrl(it)) } },
                            )
                            OpenCodeAuthRules.extraInstruction(flow.instructions, userCode)?.let { Text(it, style = IcodeType.Caption) }
                        }
                        !url.isNullOrBlank() -> {
                            Text(flow.instructions?.ifBlank { null } ?: "Finish signing in in your browser, then return here.", style = IcodeType.Caption)
                            SecondaryButton("Open Sign-In Page", { gateway.dispatch(ICodeIntent.OpenExternalUrl(url)) }, Modifier.fillMaxWidth())
                        }
                    }
                    if (flow.mode == "code" || flow.allowPaste) {
                        IcodeTextField(code, { code = it; submitting = false }, Modifier.fillMaxWidth(), placeholder = "Paste code or callback URL…", literal = true)
                        PrimaryButton(
                            if (submitting) "Verifying…" else "Verify & Connect",
                            { submitting = true; gateway.dispatch(CodingAgentIntent.SubmitAgentLoginCode(kind, flow.loginId, code)); code = "" },
                            Modifier.fillMaxWidth(),
                            enabled = code.isNotBlank() && !submitting,
                        )
                    }
                    IcodeCard(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                            IndeterminateProgressTrack(Modifier.fillMaxWidth())
                            Text("Waiting for confirmation…", style = IcodeType.Body)
                            Text("Updates automatically once you approve.", style = IcodeType.Caption)
                        }
                    }
                    IcodeTextButton("Cancel sign-in", handleBack, Modifier.fillMaxWidth())
                }
            }
            return@IcodeBottomSheet
        }

        if (selected != null) {
            OpenCodeIntegrationMethodsView(
                integration = selected, selectedMethodKey = selectedMethodKey,
                apiKey = apiKey, accountLabel = accountLabel, answers = answers,
                onSelectMethod = { key, method -> selectedMethodKey = key; answers = seedOpenCodeDefaults(method) },
                onApiKey = { apiKey = it }, onLabel = { accountLabel = it },
                onAnswer = { k, v -> answers = answers + (k to v) },
                onStartOAuth = { m -> gateway.dispatch(CodingAgentIntent.StartOpenCodeOAuth(selected.id, m.id, answers, accountLabel, kind)); openedUrl = null },
                onSaveKey = { gateway.dispatch(CodingAgentIntent.ConnectOpenCodeKey(selected.id, apiKey, answers, accountLabel, kind)); apiKey = "" },
                onConnectExternal = { m -> gateway.dispatch(CodingAgentIntent.ConnectOpenCodeExternal(selected.id, m.id, answers, accountLabel, kind)) },
            )
            return@IcodeBottomSheet
        }

        if (credentials.isNotEmpty()) {
            SectionLabel("Connected Accounts")
            credentials.forEach { cred ->
                val name = integrations.firstOrNull { it.id == cred.integrationId }?.name
                    ?: OpenCodeAuthRules.accountSummary(listOf(cred)) ?: cred.integrationId
                OpenCodeCredentialRow(
                    cred, name, confirming = confirmDisconnectId == cred.id,
                    onAskDisconnect = { confirmDisconnectId = cred.id },
                    onCancelDisconnect = { confirmDisconnectId = null },
                    onConfirmDisconnect = { confirmDisconnectId = null; gateway.dispatch(CodingAgentIntent.DisconnectOpenCodeCredential(cred.id, kind)) },
                    onActivate = { gateway.dispatch(CodingAgentIntent.ActivateOpenCodeCredential(cred.id, kind)) },
                )
            }
        }

        SectionLabel("Connect Subscription or Provider")
        IcodeTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = "Search OpenCode, ChatGPT, Claude…", leadingIcon = Icons.Outlined.Search, literal = true)
        val ranked = remember(integrations, query) { OpenCodeAuthRules.rankAndFilter(integrations, query) }
        val visible = remember(ranked, query) { if (query.isBlank()) ranked.take(DEFAULT_VISIBLE_LIMIT) else ranked }
        when {
            loadingAuth && integrations.isEmpty() -> {
                IcodeCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                        IndeterminateProgressTrack(Modifier.fillMaxWidth())
                        Text("Loading ${kind.displayName} integrations…", style = IcodeType.Caption)
                    }
                }
            }
            visible.isEmpty() -> Text(
                if (query.isBlank()) "No integrations available yet. Ensure ${kind.displayName} is running and try again."
                else "No provider matches \"${query.trim()}\".",
                style = IcodeType.Caption,
            )
            else -> {
                visible.forEach { item ->
                    IcodeCard(
                        Modifier.fillMaxWidth(),
                        borderColor = if (item.connectedCount > 0) IcodeColors.Accent else null,
                        onClick = {
                            selectedId = item.id
                            val first = item.interactiveMethods.firstOrNull()
                            selectedMethodKey = first?.let { "${it.type}:${it.id}" }
                            answers = first?.let(::seedOpenCodeDefaults).orEmpty()
                        },
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                                Text(openCodeMethodSummary(item), style = IcodeType.Caption)
                            }
                            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconMd))
                        }
                    }
                }
                if (query.isBlank() && ranked.size > visible.size) {
                    Text("Showing ${visible.size} of ${ranked.size} providers — search to find any other.", style = IcodeType.Caption)
                }
            }
        }
    }
}

private const val DEFAULT_VISIBLE_LIMIT = 40
private val ANSWERS_SAVER = listSaver<Map<String, String>, String>(
    save = { map -> map.flatMap { listOf(it.key, it.value) } },
    restore = { list -> list.chunked(2).filter { it.size == 2 }.associate { it[0] to it[1] } },
)
