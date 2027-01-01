package dev.icode.mobile.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** iCode's own icons, drawn as Material's are (a 24-unit square, tinted where used), for what Material has none of. */
object IcodeIcons {
    /**
     * The assistant, wherever a small icon stands for it: its pear in one colour, as `design/bubble/build.py` draws it
     * (docs/design-and-navigation.md). `IcodeIconsTest` holds it to that drawing.
     */
    val Assistant: ImageVector by lazy {
        ImageVector.Builder("Assistant", 24.dp, 24.dp, 24f, 24f)
            .line(
                "M11.6 7.2C13.4 7.2 14.9 8.4 15.6 9.7C16.5 11.2 17.2 12.7 17.8 14.4C18.2 15.5 18.2 16.8 17.6 17.9C16.5 20 13.8 21.1 11.4 21.1" +
                    "C8.3 21.1 4.7 19.2 4.4 16.2C4.2 14.4 5.2 12.8 6.3 11.2C7 10.1 7.8 8.9 8.9 8.1C9.7 7.5 10.7 7.2 11.6 7.2Z",
                width = 1.9f,
                cap = StrokeCap.Butt,
            )
            .line("M11.900 7C11.900 5.300 11.500 4.300 10.300 3.500", width = 1.7f)
            .addPath(
                addPathNodes(
                    "M13.3 7C13.1 6.2 14.1 5.7 15.2 5.6C17.3 5.4 18.5 4.6 19.2 3.3C19.6 2.5 19.8 1.8 19.9 1.2C20 0.7 19.7 0.6 19.2 0.6" +
                        "C18.6 0.5 17.9 0.5 17.4 0.6C15.2 0.9 13.9 1.8 13.3 3.1C12.8 4.3 13 5.1 13.2 5.8C13.4 6.2 13.3 6.6 13.1 7Z",
                ),
                fill = SolidColor(Color.Black),
            )
            .line("M8.900 13V14.600M13.500 13V14.600", width = 2.1f)
            .build()
    }

    /** The files of a workspace: one sheet over another. */
    val Files: ImageVector by lazy { ImageVector.Builder("Files", 24.dp, 24.dp, 24f, 24f).line("M9 3h7l4 4v10H9ZM16 3v4h4M9 7H5v14h11v-4", width = 1.9f).build() }

    /** Git, and a branch of it. */
    val Branch: ImageVector by lazy {
        ImageVector.Builder("Branch", 24.dp, 24.dp, 24f, 24f)
            .line(ring(7f, 6f) + ring(7f, 18f) + ring(17f, 9f) + "M7 8.300v7.400M17 11.300c0 3-4 2.700-8 4.700", width = 1.9f).build()
    }

    /** Closes every open folder. */
    val CloseAll: ImageVector by lazy { ImageVector.Builder("CloseAll", 24.dp, 24.dp, 24f, 24f).line("M8 8V5h11v11h-3M5 8h11v11H5ZM8 13.500h5", width = 1.9f).build() }

    private fun ring(x: Float, y: Float) = "M${x - 2.3f} ${y}a2.300 2.300 0 1 0 4.600 0a2.300 2.300 0 1 0-4.600 0Z"

    /** A model or a provider iCode has no logo for: a plain block. */
    val Model: ImageVector by lazy {
        ImageVector.Builder("Model", 24.dp, 24.dp, 24f, 24f).line("M12 3l8 4.500v9L12 21l-8-4.500v-9zM4 7.500l8 4.500 8-4.500M12 12v9", width = 2f).build()
    }

    /** Two corners pulled apart, ┌ above ┘ (owner's picture, 2026-10-22): opens the whole of what it stands beside. */
    val Expand: ImageVector by lazy {
        ImageVector.Builder("Expand", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(5f, 5f)
                horizontalLineTo(13f)
                verticalLineTo(7f)
                horizontalLineTo(7f)
                verticalLineTo(13f)
                horizontalLineTo(5f)
                close()
                moveTo(19f, 19f)
                horizontalLineTo(11f)
                verticalLineTo(17f)
                horizontalLineTo(17f)
                verticalLineTo(11f)
                horizontalLineTo(19f)
                close()
            }
        }.build()
    }

    /** The Linux runtime, wherever it is meant: a rounded hexagon, as `design/v1/Onboarding Screens Redesign.html` draws it. */
    val Runtime: ImageVector by lazy {
        ImageVector.Builder("Runtime", 24.dp, 24.dp, 24f, 24f)
            .line("M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z", width = 2f)
            .build()
    }

    private fun ImageVector.Builder.line(path: String, width: Float, cap: StrokeCap = StrokeCap.Round): ImageVector.Builder =
        addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = cap, strokeLineJoin = StrokeJoin.Round)
}
