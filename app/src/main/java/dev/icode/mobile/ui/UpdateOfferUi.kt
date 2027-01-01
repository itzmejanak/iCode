package dev.icode.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeTag
import dev.icode.mobile.domain.UpdateOffer
import dev.icode.mobile.domain.UpdateOfferTone

/** The colour of an [UpdateOffer]: its tag in Settings and the dot on the gear. */
@Composable
internal fun updateOfferColor(tone: UpdateOfferTone): Color = when (tone) {
    UpdateOfferTone.Optional, UpdateOfferTone.Downloading -> IcodeColors.Blue
    UpdateOfferTone.Required -> IcodeColors.Amber
    UpdateOfferTone.Ready -> IcodeColors.Green
}

/** The tag beside About in Settings (#76). */
@Composable
internal fun UpdateBadgePill(offer: UpdateOffer, modifier: Modifier = Modifier) {
    IcodeTag(offer.badgeLabel, updateOfferColor(offer.tone), modifier = modifier)
}
