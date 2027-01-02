package dev.icode.mobile.designsystem

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role

/**
 * Ancestor path segments under a folder's title (design/v2/entry/Files Redesign.html):
 * "Workspaces › my-app", or "… › my-app › src" when [trimmed]. Each segment goes directly there
 * ([onCrumb], by its index in [labels]). A long path scrolls with its end in view.
 */
@Composable
fun IcodeBreadcrumb(labels: List<String>, onCrumb: (Int) -> Unit, modifier: Modifier = Modifier, trimmed: Boolean = false) {
    val scroll = rememberScrollState()
    LaunchedEffect(labels, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
        if (trimmed) Text("… › ", style = IcodeType.PageWords.copy(color = IcodeColors.TextMuted))
        labels.forEachIndexed { index, label ->
            if (index > 0) Text(" › ", style = IcodeType.PageWords.copy(color = IcodeColors.TextMuted))
            Text(
                label,
                style = IcodeType.PageWords.copy(color = IcodeColors.Accent),
                modifier = Modifier.clip(IcodeShapes.Small).clickable(role = Role.Button) { onCrumb(index) },
            )
        }
    }
}
