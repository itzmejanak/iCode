package dev.icode.mobile.domain

/** An edge of the screen as the layout reads it: start is the left in a left-to-right language. */
enum class ScreenEdge {
    Start, End, Top, Bottom;

    /** Docked on the top or the bottom: it lies along the screen's width, and anchors horizontally. */
    val across: Boolean get() = this == Top || this == Bottom
}

/**
 * Where the user put the floating hub: on [edge], [along] it from 0 to 1 — on a side from the
 * bottom up, on the top or the bottom from the start.
 */
data class PillPlace(val edge: ScreenEdge, val along: Float)

/** How the unified floating hub is laid out on screen, where it snaps when dropped, and how its place is kept. */
object PillPlaces {
    /** A top-left corner, from the screen's left and its top. */
    data class Spot(val x: Float, val y: Float)

    /**
     * Where the hub's closed footing ([pillWidth] by [pillHeight]) stands on a [width] by [height]
     * screen. When [place] is null, it stands at the end edge's foot, [foot] up — clear of bottom
     * bars and FABs. Otherwise it stands where the user put it along its edge.
     */
    fun spot(
        pillWidth: Float,
        pillHeight: Float,
        width: Float,
        height: Float,
        place: PillPlace?,
        foot: Float,
        rtl: Boolean,
    ): Spot {
        val edge = place?.edge ?: ScreenEdge.End
        val maxX = (width - pillWidth).coerceAtLeast(0f)
        val maxY = (height - pillHeight).coerceAtLeast(0f)
        return when (sideOf(edge, rtl)) {
            Side.Left -> {
                val fromBottom = place?.along?.let { it * maxY } ?: foot
                Spot(0f, (height - fromBottom - pillHeight).coerceIn(0f, maxY))
            }
            Side.Right -> {
                val fromBottom = place?.along?.let { it * maxY } ?: foot
                Spot(maxX, (height - fromBottom - pillHeight).coerceIn(0f, maxY))
            }
            Side.Top -> {
                val fromStart = place?.along ?: 0.5f
                val x = (if (rtl) 1f - fromStart else fromStart) * maxX
                Spot(x.coerceIn(0f, maxX), 0f)
            }
            Side.Bottom -> {
                val fromStart = place?.along ?: 0.5f
                val x = (if (rtl) 1f - fromStart else fromStart) * maxX
                Spot(x.coerceIn(0f, maxX), maxY)
            }
        }
    }

    /**
     * Where a hub [pillWidth] by [pillHeight], let go with the finger at [x], [y] on a [width] by
     * [height] screen, docks: on the edge nearest the finger — a side's on a tie — its middle at
     * the finger along it.
     */
    fun placeAt(x: Float, y: Float, width: Float, height: Float, pillWidth: Float, pillHeight: Float, rtl: Boolean): PillPlace {
        val left = x
        val right = width - x
        val top = y
        val bottom = height - y
        val nearest = minOf(left, right, top, bottom)
        val side = { onLeft: Boolean -> if (onLeft != rtl) ScreenEdge.Start else ScreenEdge.End }
        return when (nearest) {
            left -> PillPlace(side(true), share(height - y - pillHeight / 2, height - pillHeight))
            right -> PillPlace(side(false), share(height - y - pillHeight / 2, height - pillHeight))
            else -> {
                val fromLeft = share(x - pillWidth / 2, width - pillWidth)
                PillPlace(if (nearest == top) ScreenEdge.Top else ScreenEdge.Bottom, if (rtl) 1f - fromLeft else fromLeft)
            }
        }
    }

    /** Whether a hub at [place] anchors toward the end side of the screen. */
    fun iconAtEnd(place: PillPlace?): Boolean = when (place?.edge) {
        null, ScreenEdge.End -> true
        ScreenEdge.Start -> false
        ScreenEdge.Top, ScreenEdge.Bottom -> place.along > 0.5f
    }

    /** How far along [edge] a footing [pillWidth] by [pillHeight] at [spot] stands, as [PillPlace.along] says. */
    fun alongOf(edge: ScreenEdge, spot: Spot, pillWidth: Float, pillHeight: Float, width: Float, height: Float, rtl: Boolean): Float =
        if (edge.across) {
            share(spot.x, width - pillWidth).let { if (rtl) 1f - it else it }
        } else {
            share(height - spot.y - pillHeight, height - pillHeight)
        }

    /** "Hub=End@0.42": how the unified hub's place is stored. */
    fun encodeHub(place: PillPlace): String = "$HUB_KEY=${place.edge.name}@${place.along}"

    /**
     * Reads [text] for the unified hub's place. Prefers `Hub`, and falls back to legacy `Dock`
     * (then `Bell`) so an existing user's saved placement carries over seamlessly.
     */
    fun decodeHub(text: String?): PillPlace? {
        val entries = text.orEmpty().split(';').mapNotNull { part ->
            val key = part.substringBefore('=')
            val value = part.substringAfter('=', "")
            val edge = ScreenEdge.entries.firstOrNull { it.name == value.substringBefore('@') } ?: return@mapNotNull null
            val along = value.substringAfter('@', "").toFloatOrNull()?.takeIf { it.isFinite() } ?: return@mapNotNull null
            key to PillPlace(edge, along.coerceIn(0f, 1f))
        }.toMap()
        return entries[HUB_KEY] ?: entries[LEGACY_DOCK_KEY] ?: entries[LEGACY_BELL_KEY]
    }

    private enum class Side { Left, Right, Top, Bottom }

    private fun sideOf(edge: ScreenEdge, rtl: Boolean) = when (edge) {
        ScreenEdge.Start -> if (rtl) Side.Right else Side.Left
        ScreenEdge.End -> if (rtl) Side.Left else Side.Right
        ScreenEdge.Top -> Side.Top
        ScreenEdge.Bottom -> Side.Bottom
    }

    private fun share(at: Float, span: Float): Float = if (span <= 0f) 0f else (at / span).coerceIn(0f, 1f)

    private const val HUB_KEY = "Hub"
    private const val LEGACY_DOCK_KEY = "Dock"
    private const val LEGACY_BELL_KEY = "Bell"
}
