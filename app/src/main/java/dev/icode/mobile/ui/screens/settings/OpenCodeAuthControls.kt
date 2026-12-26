package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import dev.icode.mobile.designsystem.DangerButton
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeOptionRow
import dev.icode.mobile.designsystem.IcodeTextField
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.SectionLabel
import dev.icode.mobile.designsystem.TwoColumnActions
import dev.icode.mobile.domain.OpenCodeAuthMethod
import dev.icode.mobile.domain.OpenCodeCredential
import dev.icode.mobile.domain.OpenCodeIntegration

/** Method picker and dynamic backend-driven form for one OpenCode integration. */
@Composable
internal fun OpenCodeIntegrationMethodsView(
    integration: OpenCodeIntegration,
    selectedMethodKey: String?,
    apiKey: String,
    accountLabel: String,
    answers: Map<String, String>,
    onSelectMethod: (String, OpenCodeAuthMethod) -> Unit,
    onApiKey: (String) -> Unit,
    onLabel: (String) -> Unit,
    onAnswer: (String, String) -> Unit,
    onStartOAuth: (OpenCodeAuthMethod) -> Unit,
    onSaveKey: () -> Unit,
    onConnectExternal: (OpenCodeAuthMethod) -> Unit,
) {
    integration.needsAuthMessage?.let { msg ->
        NoticeCard(IcodeTone.Warning, Modifier.fillMaxWidth()) { Text(msg, style = IcodeType.Caption) }
    }
    val methods = integration.interactiveMethods
    if (methods.isEmpty()) {
        Text("This provider is configured through environment variables or already connected.", style = IcodeType.Caption)
        return
    }
    val active = methods.firstOrNull { "${it.type}:${it.id}" == selectedMethodKey } ?: methods.first()
    if (methods.size > 1) {
        SectionLabel("Method")
        methods.forEach { method ->
            val key = "${method.type}:${method.id}"
            IcodeCard(Modifier.fillMaxWidth(), borderColor = if (key == "${active.type}:${active.id}") IcodeColors.Accent else null) {
                IcodeOptionRow(
                    title = method.label,
                    description = when (method.type) {
                        "oauth" -> "Browser or device code"
                        "key" -> "Paste API key"
                        else -> "External credential"
                    },
                    selected = key == "${active.type}:${active.id}",
                    onSelect = { onSelectMethod(key, method) },
                )
            }
        }
    }
    active.form.filter { !it.hidden }.forEach { field ->
        SectionLabel(field.title)
        if (field.description.isNotBlank()) Text(field.description, style = IcodeType.Caption)
        if (field.options.isNotEmpty()) {
            field.options.forEach { opt ->
                IcodeCard(Modifier.fillMaxWidth(), borderColor = if (answers[field.key] == opt.value) IcodeColors.Accent else null) {
                    IcodeOptionRow(
                        title = opt.label,
                        description = opt.description.ifBlank { null },
                        selected = answers[field.key] == opt.value,
                        onSelect = { onAnswer(field.key, opt.value) },
                    )
                }
            }
        } else {
            IcodeTextField(
                answers[field.key].orEmpty(),
                { onAnswer(field.key, it) },
                Modifier.fillMaxWidth(),
                placeholder = field.title,
                secret = field.secret,
                literal = true,
            )
        }
    }
    when (active.type) {
        "key" -> {
            IcodeTextField(apiKey, onApiKey, Modifier.fillMaxWidth(), placeholder = "Paste API key…", secret = true, literal = true)
            IcodeTextField(accountLabel, onLabel, Modifier.fillMaxWidth(), placeholder = "Label (optional)")
            PrimaryButton("Save & Connect", onSaveKey, Modifier.fillMaxWidth(), enabled = apiKey.isNotBlank())
        }
        "oauth" -> PrimaryButton(active.label.ifBlank { "Sign in with ${integration.name}" }, { onStartOAuth(active) }, Modifier.fillMaxWidth())
        else -> SecondaryButton(active.label.ifBlank { "Use external credential" }, { onConnectExternal(active) }, Modifier.fillMaxWidth())
    }
}

/** Connected credential card with safe inline 2-step disconnect confirmation. */
@Composable
internal fun OpenCodeCredentialRow(
    cred: OpenCodeCredential,
    name: String,
    confirming: Boolean,
    onAskDisconnect: () -> Unit,
    onCancelDisconnect: () -> Unit,
    onConfirmDisconnect: () -> Unit,
    onActivate: () -> Unit,
) {
    val sub = listOfNotNull(
        cred.label.takeIf { it.isNotBlank() && !it.equals(name, true) },
        cred.type.uppercase().takeIf { it.isNotBlank() },
    ).joinToString(" · ").ifBlank { "Connected credential" }
    IcodeCard(Modifier.fillMaxWidth(), borderColor = if (confirming) IcodeColors.Error else if (cred.active) IcodeColors.Accent else null) {
        Column(Modifier.fillMaxWidth()) {
            Text(name, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
            Text(sub, style = IcodeType.Caption)
        }
        when {
            confirming -> TwoColumnActions(
                left = { SecondaryButton("Cancel", onCancelDisconnect, Modifier.fillMaxWidth()) },
                right = { DangerButton("Disconnect", onConfirmDisconnect, Modifier.fillMaxWidth(), filled = true) },
            )
            !cred.active -> TwoColumnActions(
                left = { SecondaryButton("Use", onActivate, Modifier.fillMaxWidth(), compact = true) },
                right = { DangerButton("Disconnect", onAskDisconnect, Modifier.fillMaxWidth()) },
            )
            else -> DangerButton("Disconnect", onAskDisconnect, Modifier.fillMaxWidth())
        }
    }
}

internal fun seedOpenCodeDefaults(method: OpenCodeAuthMethod): Map<String, String> =
    method.form.mapNotNull { field ->
        val value = field.defaultValue.ifBlank { field.options.firstOrNull()?.value.orEmpty() }
        if (value.isNotBlank()) field.key to value else null
    }.toMap()

internal fun openCodeMethodSummary(item: OpenCodeIntegration): String {
    val types = item.interactiveMethods.map {
        when (it.type) { "oauth" -> "OAuth"; "key" -> "API key"; else -> "External" }
    }.distinct()
    val prefix = if (item.id == "opencode") "OpenCode Go & Console" else null
    return listOfNotNull(prefix, types.joinToString(" · ").ifBlank { null }).joinToString(" · ").ifBlank { "Connected" }
}
