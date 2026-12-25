package dev.icode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.BuildConfig
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.UpdateOffer
import dev.icode.mobile.domain.UpdateOfferTone
import dev.icode.mobile.domain.WebIntent

/** Semantic color for an app-level [UpdateOfferTone] (#76). */
@Composable
internal fun updateOfferColor(tone: UpdateOfferTone): Color = when (tone) {
    UpdateOfferTone.Optional, UpdateOfferTone.Downloading -> IcodeColors.Blue
    UpdateOfferTone.Required -> IcodeColors.Amber
    UpdateOfferTone.Ready -> IcodeColors.Green
}

/** Quiet update dot overlaid on a top-bar Settings gear icon (#76). */
@Composable
internal fun UpdateIndicatorDot(tone: UpdateOfferTone, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(updateOfferColor(tone))
            .border(1.5.dp, IcodeColors.Background, CircleShape),
    )
}

/** Compact tappable update chip inside `HomeStatusBar` (VS Code status-bar idiom, #76). */
@Composable
internal fun UpdateStatusChip(offer: UpdateOffer, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = updateOfferColor(offer.tone)
    Row(
        modifier = modifier
            .padding(end = IcodeSpacing.Space1)
            .height(28.dp)
            .clip(IcodeShapes.Pill)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.34f), IcodeShapes.Pill)
            .clickable(role = Role.Button, onClickLabel = offer.title, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(
            text = offer.chipLabel,
            style = IcodeType.MonoSmall.copy(color = color, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Compact pill badge used on `Settings › Application` when an update is waiting (#76). */
@Composable
internal fun UpdateBadgePill(offer: UpdateOffer, modifier: Modifier = Modifier) {
    val color = updateOfferColor(offer.tone)
    Box(
        modifier
            .clip(IcodeShapes.Pill)
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(offer.badgeLabel, style = IcodeType.MonoSmall.copy(color = color, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

/**
 * Non-blocking VS Code-style update sheet opened from the Home status-bar chip or gear indicator
 * (#76): lets the user download, track in Downloads, install, or dismiss without gating their work.
 */
@Composable
internal fun UpdateOfferSheet(
    offer: UpdateOffer,
    onClose: () -> Unit,
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gateway = LocalICodeGateway.current
    val toneColor = updateOfferColor(offer.tone)
    IcodeBottomSheet(
        title = offer.title,
        subtitle = "Current: ${BuildConfig.VERSION_NAME}",
        onClose = onClose,
        modifier = modifier,
        leading = {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(toneColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.SystemUpdate, contentDescription = null, tint = toneColor, modifier = Modifier.size(IcodeSizes.IconMd))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Gutter, vertical = IcodeSpacing.Space2),
            verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
        ) {
            if (offer.tone == UpdateOfferTone.Downloading) {
                IcodeLiquidCard(progress = offer.progress, modifier = Modifier.fillMaxWidth()) {
                    Text(offer.detail, style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary))
                }
            } else {
                Text(offer.detail, style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                SecondaryButton(
                    text = offer.secondaryLabel,
                    onClick = {
                        if (offer.dismissible) gateway.dispatch(WebIntent.DismissUpdate(offer.versionName))
                        onClose()
                    },
                    modifier = Modifier.weight(1f),
                    compact = true,
                )
                PrimaryButton(
                    text = offer.primaryLabel,
                    onClick = {
                        onClose()
                        when (offer.tone) {
                            UpdateOfferTone.Optional, UpdateOfferTone.Required -> gateway.dispatch(WebIntent.DownloadUpdate)
                            UpdateOfferTone.Downloading -> onOpenDownloads()
                            UpdateOfferTone.Ready -> gateway.dispatch(WebIntent.InstallDownloadedUpdate)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    compact = true,
                )
            }
        }
    }
}
