package dev.icode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.icode.mobile.BuildConfig
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTag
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

/**
 * Unified 24 dp Upgrade Ring (`↑`) glyph shared across all 4 update states (#76):
 * - Optional: crisp Blue outline ring + upward arrow
 * - Required: Amber ring + subtle amber tint + upward arrow
 * - Downloading: live Blue progress ring + same upward arrow
 * - Ready: complete Green ring + soft green wash + same upward arrow
 */
@Composable
internal fun UpdateStateGlyph(offer: UpdateOffer, modifier: Modifier = Modifier) {
    val color = updateOfferColor(offer.tone)
    Box(modifier.size(IcodeSizes.IconXl), contentAlignment = Alignment.Center) {
        if (offer.tone == UpdateOfferTone.Downloading) {
            val fraction = offer.progress?.coerceIn(0f, 1f)
            if (fraction != null) {
                CircularProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxSize(),
                    color = color,
                    strokeWidth = 2.dp,
                    trackColor = IcodeColors.Outline,
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.fillMaxSize(),
                    color = color,
                    strokeWidth = 2.dp,
                    trackColor = IcodeColors.Outline,
                    strokeCap = StrokeCap.Round,
                )
            }
        } else {
            val fill = when (offer.tone) {
                UpdateOfferTone.Required -> color.copy(alpha = 0.15f)
                UpdateOfferTone.Ready -> color.copy(alpha = 0.18f)
                else -> Color.Transparent
            }
            val stroke = if (offer.tone == UpdateOfferTone.Ready) 2.1.dp else 1.85.dp
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(fill)
                    .border(stroke, color, CircleShape),
            )
        }
        Icon(
            imageVector = Icons.Outlined.ArrowUpward,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(14.dp),
        )
    }
}

/** Icon-only top-bar update action placed beside Settings on Home (#76). */
@Composable
internal fun UpdateTopBarAction(offer: UpdateOffer, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = offer.title },
    ) {
        UpdateStateGlyph(offer)
    }
}

/** Sharp native `3 dp` tag used on `Settings › Application` when an update is waiting (#76). */
@Composable
internal fun UpdateBadgePill(offer: UpdateOffer, modifier: Modifier = Modifier) {
    IcodeTag(offer.badgeLabel, updateOfferColor(offer.tone), modifier = modifier)
}

/**
 * Non-blocking update sheet opened from the Home top-bar update icon (#76): lets the user download,
 * track in Downloads, install, or dismiss without gating their work.
 */
@Composable
internal fun UpdateOfferSheet(
    offer: UpdateOffer,
    onClose: () -> Unit,
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gateway = LocalICodeGateway.current
    IcodeBottomSheet(
        title = offer.title,
        subtitle = "Current: ${BuildConfig.VERSION_NAME}",
        onClose = onClose,
        modifier = modifier,
        leading = {
            Box(
                Modifier.size(IcodeSizes.BadgeSm).clip(IcodeShapes.Small).background(IcodeColors.SurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                UpdateStateGlyph(offer)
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
