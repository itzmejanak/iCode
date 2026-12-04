package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.ui.AiIconBadge

/**
 * State 5: Inline Model picker inside the bottom panel (replaces the panel content cleanly).
 */
@Composable
internal fun InlineModelPicker(
    state: AssistantState,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    val providers = state.settings.providers
    val current = state.settings.choice
    val selectedFill = IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FloatingIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Back", onClick = onBack)
            Text(
                text = "Model",
                style = floatingText(17f, FontWeight.SemiBold),
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(PhonePanelTokens.IconButtonSize))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            val allModels = providers.flatMap { provider -> provider.models.map { provider to it } }
            if (allModels.isEmpty()) {
                Text(
                    text = "No models yet. Add a provider in Settings.",
                    style = floatingText(14f, color = IcodeColors.TextSecondary),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            } else {
                allModels.forEach { (provider, model) ->
                    val chosen = current == AssistantChoice(provider.id, model.id)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (chosen) selectedFill else Color.Transparent)
                            .clickable(role = Role.Button) {
                                actions.dispatch(ICodeIntent.ChooseAssistantModel(provider.id, model.id))
                                onBack()
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        AiIconBadge(
                            iconId = AiIconResolver.resolveModel(model.id, provider),
                            highlighted = chosen,
                            size = IcodeSizes.BadgeSm,
                            iconSize = IcodeSizes.IconMd,
                            shape = CircleShape,
                            background = IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_TILE),
                            fallback = Icons.Outlined.AutoAwesome,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = model.id,
                                style = floatingText(16f, FontWeight.Medium),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = provider.name,
                                style = floatingText(13f, color = IcodeColors.TextSecondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (chosen) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = "Chosen",
                                tint = IcodeColors.Accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }

        Text(
            text = "Every chat uses it. Add providers in Settings.",
            style = floatingText(13f, color = IcodeColors.TextSecondary),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button) {
                    onBack()
                    actions.providers()
                }
                .padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}
