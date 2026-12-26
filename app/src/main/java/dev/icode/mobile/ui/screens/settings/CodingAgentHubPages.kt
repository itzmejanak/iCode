package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import dev.icode.mobile.designsystem.DangerButton
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeOptionRow
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeTextField
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.IndeterminateProgressTrack
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.SegmentedControl
import dev.icode.mobile.designsystem.TwoColumnActions
import dev.icode.mobile.domain.AgentAuthStyle
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.copyText

/** Guided sign-in page inside [CodingAgentHubSheet] handling browser, device-code, paste-code, and API-key flows. */
@Composable
internal fun HubSignInPage(
    kind: CodingAgentKind,
    status: CodingAgentStatus,
    agents: CodingAgentsState,
    modifier: Modifier,
    onBack: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val gateway = LocalICodeGateway.current
    val flow = agents.loginFlow?.takeIf { it.agent == kind }
    var code by rememberSaveable(kind.id, flow?.loginId) { mutableStateOf("") }
    var submitting by rememberSaveable(flow?.loginId, flow?.state) { mutableStateOf(false) }
    var copied by rememberSaveable(flow?.userCode) { mutableStateOf(false) }
    var openedUrl by rememberSaveable(kind.id) { mutableStateOf<String?>(null) }
    var dshEnv by rememberSaveable { mutableStateOf(DSH_KEY_ENVS.first()) }
    var dshKey by rememberSaveable { mutableStateOf("") }
    var dshSaved by rememberSaveable(kind.id) { mutableStateOf(false) }

    // Auto-open browser once for OAuth/pairing URLs; leave Device Code on screen so the user can copy it first.
    LaunchedEffect(flow?.loginId, flow?.url, flow?.state, flow?.userCode) {
        val url = flow?.url
        if (flow?.state == "pending" && !url.isNullOrBlank() && flow.userCode.isNullOrBlank() && openedUrl != url) {
            openedUrl = url
            gateway.dispatch(ICodeIntent.OpenExternalUrl(url))
        }
    }

    val cancelAndBack = {
        if (flow?.state == "pending") gateway.dispatch(CodingAgentIntent.CancelAgentLogin(kind, flow.loginId))
        else if (flow != null) gateway.dispatch(CodingAgentIntent.ClearAgentLoginFlow)
        onBack()
    }

    IcodeBottomSheet(
        title = "Sign in to ${kind.displayName}",
        subtitle = if (!flow?.userCode.isNullOrBlank()) "One-time device verification" else "Account & authentication",
        onBack = cancelAndBack,
        onClose = onClose,
        modifier = modifier,
    ) {
        when {
            flow?.state == "done" -> {
                NoticeCard(IcodeTone.Success, Modifier.fillMaxWidth(), title = "${kind.displayName} is connected", icon = Icons.Outlined.CheckCircle) {
                    Text(status.accountLabel?.let { "Signed in as $it. Models and tools are synced." } ?: "Your account is verified and models are ready.", style = IcodeType.Caption)
                }
                PrimaryButton("Done", { gateway.dispatch(CodingAgentIntent.ClearAgentLoginFlow); onBack() }, Modifier.fillMaxWidth())
                return@IcodeBottomSheet
            }
            flow?.state == "starting" -> {
                IcodeCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                        IndeterminateProgressTrack(Modifier.fillMaxWidth())
                        Text("Preparing sign-in…", style = IcodeType.Body)
                        Text("Starting ${kind.displayName} authentication.", style = IcodeType.Caption)
                    }
                }
                IcodeTextButton("Cancel", cancelAndBack, Modifier.fillMaxWidth(), compact = true)
                return@IcodeBottomSheet
            }
            flow?.state == "error" -> {
                NoticeCard(IcodeTone.Error, Modifier.fillMaxWidth(), title = "Sign-in didn't finish", icon = Icons.Outlined.ErrorOutline) {
                    Text(flow.error ?: "Could not complete sign-in. Try again or use an iCode provider.", style = IcodeType.Caption)
                }
                val retryMethod = flow.method.ifBlank { defaultMethod(kind) }
                val actionUrl = flow.actionUrl
                if (!actionUrl.isNullOrBlank()) {
                    PrimaryButton("Open Verification Link", { gateway.dispatch(ICodeIntent.OpenExternalUrl(actionUrl)) }, Modifier.fillMaxWidth())
                    SecondaryButton("Try again", { gateway.dispatch(CodingAgentIntent.StartAgentLogin(kind, retryMethod)) }, Modifier.fillMaxWidth())
                } else {
                    PrimaryButton("Try again", { gateway.dispatch(CodingAgentIntent.StartAgentLogin(kind, retryMethod)) }, Modifier.fillMaxWidth())
                }
                IcodeTextButton("Back", cancelAndBack, Modifier.fillMaxWidth(), compact = true)
                return@IcodeBottomSheet
            }
        }

        when (kind.capabilities.authStyle) {
            AgentAuthStyle.ApiKey -> {
                SegmentedControl(DSH_KEY_LABELS, DSH_KEY_LABELS[DSH_KEY_ENVS.indexOf(dshEnv).coerceAtLeast(0)], Modifier.fillMaxWidth()) { label ->
                    dshEnv = DSH_KEY_ENVS[DSH_KEY_LABELS.indexOf(label).coerceAtLeast(0)]
                    dshSaved = false
                }
                IcodeTextField(dshKey, { dshKey = it; dshSaved = false }, Modifier.fillMaxWidth(), placeholder = "API key for $dshEnv…", literal = true)
                PrimaryButton(
                    "Save API Key",
                    { gateway.dispatch(CodingAgentIntent.SetDshApiKey(dshEnv, dshKey)); dshKey = ""; dshSaved = true },
                    Modifier.fillMaxWidth(),
                    enabled = dshKey.isNotBlank(),
                )
                if (dshSaved) {
                    NoticeCard(IcodeTone.Success, Modifier.fillMaxWidth(), title = "Key saved", icon = Icons.Outlined.CheckCircle) {
                        Text("Reloaded $dshEnv for ${kind.displayName}.", style = IcodeType.Caption)
                    }
                }
            }
            AgentAuthStyle.OAuthBrowserOrDevice -> {
                val userCode = flow?.userCode
                val url = flow?.url
                when {
                    !userCode.isNullOrBlank() -> DeviceCodeCard(
                        code = userCode,
                        url = url,
                        copied = copied,
                        onCopy = {
                            copyText(context, "${kind.displayName} sign-in code", userCode, "Sign-in code", gateway::dispatch)
                            copied = true
                        },
                        onOpenBrowser = { url?.let { gateway.dispatch(ICodeIntent.OpenExternalUrl(it)) } },
                    )
                    !url.isNullOrBlank() -> {
                        Text("Finish signing in in your browser, then return here.", style = IcodeType.Caption)
                        PrimaryButton("Open Browser", { gateway.dispatch(ICodeIntent.OpenExternalUrl(url)) }, Modifier.fillMaxWidth())
                    }
                    else -> {
                        val opts = kind.capabilities.authOptions
                        opts.firstOrNull()?.let { opt -> PrimaryButton(opt.label, { gateway.dispatch(CodingAgentIntent.StartAgentLogin(kind, opt.method)) }, Modifier.fillMaxWidth()) }
                        opts.drop(1).forEach { opt -> SecondaryButton(opt.label, { gateway.dispatch(CodingAgentIntent.StartAgentLogin(kind, opt.method)) }, Modifier.fillMaxWidth()) }
                    }
                }
            }
            AgentAuthStyle.OAuthBrowserOrCode -> {
                val url = flow?.url
                if (url.isNullOrBlank()) {
                    val opts = kind.capabilities.authOptions
                    opts.firstOrNull()?.let { opt -> PrimaryButton(opt.label, { gateway.dispatch(CodingAgentIntent.StartAgentLogin(kind, opt.method)) }, Modifier.fillMaxWidth()) }
                    opts.drop(1).forEach { opt -> SecondaryButton(opt.label, { gateway.dispatch(CodingAgentIntent.StartAgentLogin(kind, opt.method)) }, Modifier.fillMaxWidth()) }
                } else {
                    Text("Sign in in your browser, copy the authorization code, then paste it below.", style = IcodeType.Caption)
                    SecondaryButton("Open Sign-In Page", { gateway.dispatch(ICodeIntent.OpenExternalUrl(url)) }, Modifier.fillMaxWidth())
                    IcodeTextField(code, { code = it }, Modifier.fillMaxWidth(), placeholder = "Paste authorization code…", literal = true)
                    PrimaryButton(
                        if (submitting) "Verifying…" else "Verify & Connect",
                        { submitting = true; gateway.dispatch(CodingAgentIntent.SubmitAgentLoginCode(kind, flow.loginId, code.trim())) },
                        Modifier.fillMaxWidth(),
                        enabled = code.isNotBlank() && !submitting,
                    )
                }
            }
            AgentAuthStyle.MultiIntegration -> Unit
        }

        if (flow?.state == "pending") {
            if (kind.capabilities.authStyle == AgentAuthStyle.OAuthBrowserOrDevice) {
                IcodeCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                        IndeterminateProgressTrack(Modifier.fillMaxWidth())
                        Text("Waiting for confirmation…", style = IcodeType.Body)
                        Text("Updates automatically once you approve.", style = IcodeType.Caption)
                    }
                }
                IcodeTextButton("Cancel sign-in", cancelAndBack, Modifier.fillMaxWidth(), compact = true)
            } else if (kind.capabilities.authStyle == AgentAuthStyle.OAuthBrowserOrCode) {
                IcodeTextButton("Cancel sign-in", cancelAndBack, Modifier.fillMaxWidth(), compact = true)
            }
        }
    }
}

@Composable
internal fun DeviceCodeCard(code: String, url: String?, copied: Boolean, onCopy: () -> Unit, onOpenBrowser: () -> Unit) {
    Text("1. Copy this one-time code, then open the verification page:", style = IcodeType.Caption)
    IcodeCard(Modifier.fillMaxWidth(), borderColor = IcodeColors.Accent) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
            Text(code, style = IcodeType.Heading, textAlign = TextAlign.Center)
            url?.substringAfter("://")?.substringBefore('?')?.let { Text(it, style = IcodeType.MonoSmall, textAlign = TextAlign.Center) }
        }
    }
    TwoColumnActions(
        left = { SecondaryButton(if (copied) "Copied ✓" else "Copy Code", onCopy, Modifier.fillMaxWidth()) },
        right = { PrimaryButton("Open Browser", onOpenBrowser, Modifier.fillMaxWidth(), enabled = !url.isNullOrBlank()) },
    )
}

/** Explicit confirmation sheet before signing out of a coding agent account. */
@Composable
internal fun HubConfirmSignOutPage(kind: CodingAgentKind, modifier: Modifier, onBack: () -> Unit, onClose: () -> Unit) {
    val gateway = LocalICodeGateway.current
    IcodeBottomSheet(title = "Sign out of ${kind.displayName}?", onBack = onBack, onClose = onClose, modifier = modifier) {
        NoticeCard(IcodeTone.Warning, Modifier.fillMaxWidth()) {
            Text(
                "You'll need to sign in again or use an iCode provider key for new ${kind.displayName} turns. All existing chats and workspace files stay on this phone.",
                style = IcodeType.Body.copy(color = IcodeColors.TextSecondary),
            )
        }
        DangerButton("Yes, sign out", { gateway.dispatch(CodingAgentIntent.LogoutAgent(kind)); onBack() }, Modifier.fillMaxWidth(), filled = true)
        SecondaryButton("Keep signed in", onBack, Modifier.fillMaxWidth())
    }
}

/** Two-option radio confirmation sheet before uninstalling a coding agent. */
@Composable
internal fun HubConfirmRemovePage(kind: CodingAgentKind, modifier: Modifier, onBack: () -> Unit, onClose: () -> Unit) {
    val gateway = LocalICodeGateway.current
    var purgeData by rememberSaveable(kind.id) { mutableStateOf(false) }
    IcodeBottomSheet(title = "Remove ${kind.displayName}?", onBack = onBack, onClose = onClose, modifier = modifier) {
        Text("Choose how much data to delete from this device:", style = IcodeType.Caption)
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
            IcodeCard(Modifier.fillMaxWidth(), borderColor = if (!purgeData) IcodeColors.Accent else null) {
                IcodeOptionRow(
                    title = "Keep account & settings",
                    description = "Removes the CLI binary only. Reinstalling restores your login immediately.",
                    selected = !purgeData,
                    onSelect = { purgeData = false },
                )
            }
            IcodeCard(Modifier.fillMaxWidth(), borderColor = if (purgeData) IcodeColors.Error else null) {
                IcodeOptionRow(
                    title = "Delete everything",
                    description = "Removes binary, saved sign-in, config, and agent session cache.",
                    selected = purgeData,
                    onSelect = { purgeData = true },
                )
            }
        }
        DangerButton(
            if (purgeData) "Delete everything" else "Remove binary",
            { gateway.dispatch(CodingAgentIntent.UninstallAgent(kind, purgeData = purgeData)); onClose() },
            Modifier.fillMaxWidth(),
            filled = true,
        )
        IcodeTextButton("Cancel", onBack, Modifier.fillMaxWidth(), compact = true)
    }
}

private fun defaultMethod(kind: CodingAgentKind): String =
    kind.capabilities.authOptions.firstOrNull()?.method.orEmpty()

private val DSH_KEY_ENVS = listOf("DEEPSEEK_API_KEY", "OPENROUTER_API_KEY", "OPENAI_API_KEY", "ANTHROPIC_API_KEY")
private val DSH_KEY_LABELS = listOf("DeepSeek", "OpenRouter", "OpenAI", "Anthropic")
