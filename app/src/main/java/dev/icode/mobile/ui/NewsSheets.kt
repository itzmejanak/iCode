package dev.icode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.GitProvider
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.jobs.WorkJob
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route

/**
 * Lists the named entries left out of a completed copy or unpack (design/v2/entry/Import and Clone
 * Redesign.html), up to 200 items plus any overflow count, with Copy the List and the job's next step.
 */
@Composable
internal fun SkippedItemsSheet(job: WorkJob, onClose: () -> Unit) {
    val skipped = job.skipped ?: return
    val gateway = LocalICodeGateway.current
    val context = LocalContext.current
    val text = skipped.asText()
    IcodeAskSheet(
        title = skipped.summary(),
        words = skipped.why(),
        onClose = onClose,
        face = { KitIcon(Icons.Outlined.Schedule, IcodeColors.Amber) },
    ) {
        IcodeAskList {
            Text(
                text,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IcodeColors.Background, IcodeKit.Card)
                    .padding(IcodeSpacing.CardPadding),
                style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary),
            )
        }
        job.next?.let { step ->
            IcodeButton(
                if (step.intent is ICodeIntent.OpenWorkspace) "${step.label} ${step.intent.path.substringAfterLast('/')}" else step.label,
                {
                    gateway.dispatch(step.intent)
                    job.putAway?.let(gateway::dispatch)
                    onClose()
                },
                Modifier.fillMaxWidth(),
            )
        }
        IcodeButton(
            "Copy the List",
            { copyText(context, "Skipped items", text, "List copied", gateway::dispatch) },
            Modifier.fillMaxWidth(),
            tone = ButtonTone.Other,
        )
    }
}

/**
 * Inline Git account recovery when a clone asks for credentials (design/v2/entry/Import and Clone
 * Redesign.html): saves the token and continues the exact same clone without retyping.
 */
@Composable
internal fun GitSignInSheet(
    host: String,
    retry: ICodeIntent.TransferIntent,
    actions: NavigationActions,
    onClose: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val provider = GitProvider.at(host)
    var username by rememberSaveable(host) { mutableStateOf("") }
    // A secret is not kept in saved state, which Android may write down.
    var token by remember(host) { mutableStateOf("") }
    IcodeAskSheet(
        title = "$host wants an account",
        words = "It is private, or the address is wrong",
        onClose = onClose,
        face = { KitIcon(Icons.Outlined.Lock, IcodeColors.Amber) },
    ) {
        if (!provider.tokenAlone) IcodeField("Username", username, { username = it }, literal = true)
        IcodeField("Token", token, { token = it }, placeholder = "ghp_…".takeIf { provider == GitProvider.GitHub }, secret = true, literal = true)
        provider.tokenUrl?.let { page ->
            IcodeChoice(
                Icons.AutoMirrored.Outlined.OpenInNew,
                "Where do I get one?",
                if (provider.tokenAlone) "On $host, with the right boxes" else "On $host",
                onClick = { gateway.dispatch(ICodeIntent.OpenExternalUrl(page)) },
            ) { Chevron() }
        }
        IcodeButton(
            "Sign In and Clone",
            {
                gateway.dispatch(ICodeIntent.SaveGitToken(host, username.trim().ifEmpty { GitProvider.TOKEN_ALONE }, token.trim(), retry = retry))
                onClose()
            },
            Modifier.fillMaxWidth(),
            enabled = token.isNotBlank() && (provider.tokenAlone || username.isNotBlank()),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeKit.RowGap)) {
            IcodeButton(
                "Change Address",
                {
                    onClose()
                    actions.navigate(Route.CloneRepository)
                },
                Modifier.weight(1f),
                tone = ButtonTone.Other,
            )
            IcodeButton(
                "Use SSH",
                {
                    onClose()
                    actions.navigate(Route.GitAuth)
                },
                Modifier.weight(1f),
                tone = ButtonTone.Other,
            )
        }
    }
}
