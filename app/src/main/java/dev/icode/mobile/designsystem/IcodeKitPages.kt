package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.PearState

// The kit's whole pages (design/v2/entry/First Start and Setup.html).

/** One short page of a few: how far along on top, its [content], and its [foot], which stays in reach. [centred]: a page that only says something. */
@Composable
fun IcodeStepPage(step: Int, of: Int, foot: @Composable () -> Unit, centred: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = IcodeKit.Edge, end = IcodeKit.Edge, top = IcodeKit.Edge).clearAndSetSemantics { contentDescription = "Page $step of $of" },
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            for (each in 1..of) {
                val color = if (each == step) IcodeColors.AccentFill else if (each < step) IcodeColors.AccentFill.copy(alpha = 0.45f) else IcodeColors.SurfaceTrack
                Box(Modifier.weight(1f).height(3.dp).background(color, IcodeShapes.Track))
            }
        }
        IcodeStateBody(Modifier.weight(1f), centred, content)
        foot()
    }
}

/** What a page of the kit holds, [IcodeKit.Gap] apart; it scrolls where the phone is small or the text large. */
@Composable
fun IcodeStateBody(modifier: Modifier = Modifier, centred: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = IcodeKit.Edge, end = IcodeKit.Edge, top = IcodeKit.Edge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(IcodeKit.Gap, if (centred) Alignment.CenterVertically else Alignment.Top),
        content = content,
    )
}

/** A page with nothing to show: the pear, why, and the [way] out of it where there is one. */
@Composable
fun IcodeEmpty(title: String, words: String, state: PearState, modifier: Modifier = Modifier, way: (@Composable () -> Unit)? = null) = Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 30.dp, vertical = IcodeKit.Edge),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
) {
    Pear(state, Modifier.size(IcodeKit.PearEmpty))
    Text(title, style = IcodeType.StateTitle, textAlign = TextAlign.Center)
    Text(words, style = IcodeType.Body.copy(color = IcodeColors.TextSecondary), textAlign = TextAlign.Center)
    way?.invoke()
}

/** The head of a page: a face, and under it what the page is about. */
@Composable
fun IcodeStateHead(title: String, words: String, face: @Composable () -> Unit) {
    face()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = IcodeType.StateTitle, textAlign = TextAlign.Center)
        Text(words, style = IcodeType.Body.copy(color = IcodeColors.TextSecondary), textAlign = TextAlign.Center)
    }
}
