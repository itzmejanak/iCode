package dev.icode.mobile.designsystem

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.icode.mobile.R

/**
 * The in-app brand mark shares the launcher icon's artwork and background.
 * The art ships per density at the largest size drawn (`IcodeSizes.Tile`, 74 dp),
 * from `design/brand/icon-with-background.png`.
 */
@Composable
fun IcodeBrandMark(modifier: Modifier = Modifier, contentDescription: String? = null) {
    Box(
        modifier = modifier
            .clip(IcodeShapes.AppIcon)
            .background(colorResource(R.color.ic_launcher_background)),
    ) {
        Image(
            painter = painterResource(R.drawable.icode_launcher_art),
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** The logo in one colour, at an icon's size: the drawing the notifications have, traced to stay clear when small. */
@Composable
fun IcodeMark(contentDescription: String?, tint: Color, modifier: Modifier = Modifier) {
    Icon(painterResource(R.drawable.ic_notification), contentDescription, modifier.size(IcodeSizes.IconXl), tint)
}

/**
 * The logo as a letterpress where a page has nothing else, as VS Code marks an empty editor: faint enough to read as
 * texture in every palette. Nothing to tap, nothing for a screen reader, and never behind something one reads.
 */
@Composable
fun IcodeWatermark(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.ic_notification),
        contentDescription = null,
        colorFilter = ColorFilter.tint(IcodeColors.TextPrimary.copy(alpha = WATERMARK_ALPHA)),
        modifier = modifier.padding(end = 4.dp, bottom = 38.dp).size(IcodeSizes.Watermark),
    )
}

private const val WATERMARK_ALPHA = 0.05f
