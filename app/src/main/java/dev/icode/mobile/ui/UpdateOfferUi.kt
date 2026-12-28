package dev.icode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.BuildConfig
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodeModalSheet
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTag
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.UpdateCheck
import dev.icode.mobile.domain.UpdateOffer
import dev.icode.mobile.domain.UpdateOfferTone
import dev.icode.mobile.domain.UpdateSurfaceRules
import dev.icode.mobile.domain.WebIntent
import dev.icode.mobile.navigation.Route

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

/** Sharp native `3 dp` tag used on `Settings › Application` and the centered update card (#76). */
@Composable
internal fun UpdateBadgePill(offer: UpdateOffer, modifier: Modifier = Modifier) {
    IcodeTag(offer.badgeLabel, updateOfferColor(offer.tone), modifier = modifier)
}

/**
 * Clean centered modal card (Variant 1A) hosted inside [IcodeModalSheet] / [IcodeSheetOverlay]:
 * no "What's new" section, no Android Dialog, and live [IcodeLiquidCard] progress during download.
 */
@Composable
internal fun UpdateOfferModalCard(
    offer: UpdateOffer,
    onSecondary: () -> Unit,
    onPrimary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IcodeCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = IcodeSpacing.Space4)
            .widthIn(max = IcodeSizes.ContentMaxWidth),
        elevated = false,
        borderColor = updateOfferColor(offer.tone).copy(alpha = 0.58f),
        shape = IcodeShapes.Small,
        padding = PaddingValues(IcodeSpacing.Space4),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
            ) {
                Box(
                    Modifier
                        .size(IcodeSizes.BadgeMd)
                        .clip(IcodeShapes.Small)
                        .background(IcodeColors.SurfaceElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    UpdateStateGlyph(offer)
                }
                Column(Modifier.weight(1f)) {
                    Text(offer.title, style = IcodeType.Title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        modalSubtitle(offer),
                        style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                UpdateBadgePill(offer)
            }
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
                    onClick = onSecondary,
                    modifier = Modifier.weight(1f),
                    compact = true,
                )
                PrimaryButton(
                    text = offer.primaryLabel,
                    onClick = onPrimary,
                    modifier = Modifier.weight(1f),
                    compact = true,
                )
            }
        }
    }
}

/** App-wide auto-notify update prompt host rendered inside `IcodeSheetHost` without stacking on busy modals. */
@Composable
internal fun AppUpdatePromptHost(
    snapshot: ICodeSnapshot,
    gateway: ICodeGateway,
    currentRoute: Route,
    resumeGeneration: Int,
    busy: Boolean,
    onOpenDownloads: () -> Unit,
) {
    var snoozedRequiredSession by rememberSaveable { mutableIntStateOf(-1) }
    var promptedReadyVersion by rememberSaveable { mutableStateOf<String?>(null) }
    var watchingDownloadVersion by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(snapshot.web.update) {
        val update = snapshot.web.update
        if (update !is UpdateCheck.Downloading && update !is UpdateCheck.Available) {
            watchingDownloadVersion = null
        }
    }
    val offer = UpdateSurfaceRules.autoPrompt(
        web = snapshot.web,
        promptedReadyVersion = promptedReadyVersion,
        watchingDownloadVersion = watchingDownloadVersion,
        snoozedRequiredSession = snoozedRequiredSession,
        currentSession = resumeGeneration,
    ) ?: return
    if (busy || currentRoute in UPDATE_PROMPT_BLOCKED_ROUTES) return
    val onSecondary: () -> Unit = {
        when (offer.tone) {
            UpdateOfferTone.Optional -> gateway.dispatch(WebIntent.AcknowledgeUpdatePrompt(offer.versionName))
            UpdateOfferTone.Required -> snoozedRequiredSession = resumeGeneration
            UpdateOfferTone.Downloading -> watchingDownloadVersion = null
            UpdateOfferTone.Ready -> promptedReadyVersion = offer.versionName
        }
    }
    val onPrimary: () -> Unit = {
        when (offer.tone) {
            UpdateOfferTone.Optional, UpdateOfferTone.Required -> {
                watchingDownloadVersion = offer.versionName
                gateway.dispatch(WebIntent.DownloadUpdate)
            }
            UpdateOfferTone.Downloading -> {
                watchingDownloadVersion = null
                onOpenDownloads()
            }
            UpdateOfferTone.Ready -> {
                promptedReadyVersion = offer.versionName
                gateway.dispatch(WebIntent.InstallDownloadedUpdate)
            }
        }
    }
    IcodeModalSheet(onClose = onSecondary) {
        UpdateOfferModalCard(offer, onSecondary, onPrimary, Modifier.align(Alignment.Center))
    }
}

private fun modalSubtitle(offer: UpdateOffer): String = when (offer.tone) {
    UpdateOfferTone.Optional, UpdateOfferTone.Required -> "${versionTag(BuildConfig.VERSION_NAME)} → ${versionTag(offer.versionName)}"
    UpdateOfferTone.Downloading -> "Downloading · SHA-256 verified"
    UpdateOfferTone.Ready -> "Verified SHA-256 · Ready to install"
}

private fun versionTag(raw: String): String =
    if (raw.startsWith("v", ignoreCase = true)) raw else "v$raw"

private val UPDATE_PROMPT_BLOCKED_ROUTES = setOf(
    Route.Splash,
    Route.RuntimeInstalling,
    Route.PermissionExplanation,
    Route.DeviceInfoConsent,
)
