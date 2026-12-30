package dev.icode.mobile.designsystem.pear

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.icode.mobile.designsystem.Oklch
import dev.icode.mobile.domain.AccentColorRules
import org.json.JSONArray
import org.json.JSONObject

/*
 * The sums that move the pear: how it stands, the way from one pose to the next, and each movement as a
 * matter of time alone. The numbers are the design's, from assets/pear/pear.json (docs/design-and-navigation.md).
 */

/** An arm or a hand: where its shoulder is, how far it is turned (degrees), and whether it is before the body. */
internal data class PearArm(val piece: String, val x: Float, val y: Float, val turn: Float, val front: Boolean, val move: String?)

/** How the pear stands in one state. Names are those of `pear.json`; null is none. */
internal data class PearPose(
    val left: PearArm?,
    val right: PearArm?,
    val lean: Float,
    val wide: Float,
    val tall: Float,
    val leaf: Float,
    val face: Float,
    val eyes: String,
    val brows: String?,
    val mouth: String?,
    val sign: String?,
    val body: String?,
    val talk: String?,
    val blink: Boolean,
    val glance: Boolean,
    val tear: Boolean,
    val laptop: Boolean,
) {
    /** [share] of the way to [next]: what can be between two poses is, and the rest is [next]'s from the start. */
    fun toward(next: PearPose, share: Float): PearPose = if (share == 1f) next else next.copy(
        left = left.toward(next.left, share),
        right = right.toward(next.right, share),
        lean = between(lean, next.lean, share),
        wide = between(wide, next.wide, share),
        tall = between(tall, next.tall, share),
        leaf = between(leaf, next.leaf, share),
        face = between(face, next.face, share),
    )

    private fun PearArm?.toward(next: PearArm?, share: Float): PearArm? = if (this == null || next == null) next else
        next.copy(x = between(x, next.x, share), y = between(y, next.y, share), turn = between(turn, next.turn, share))

    companion object {
        fun of(state: JSONObject): PearPose {
            val arms = state.optJSONArray("arms")
            return PearPose(
                left = arms?.getJSONObject(0)?.let(::arm),
                right = arms?.getJSONObject(1)?.let(::arm),
                lean = state.number("lean", 0f),
                wide = state.number("wide", 1f),
                tall = state.number("tall", 1f),
                leaf = state.number("leaf", 0f),
                face = state.number("face", 0f),
                eyes = state.getString("eyes"),
                brows = state.name("brows"),
                mouth = state.name("mouth"),
                sign = state.name("sign"),
                body = state.name("body"),
                talk = state.name("talk"),
                blink = state.optBoolean("blink"),
                glance = state.optBoolean("glance"),
                tear = state.optBoolean("tear"),
                laptop = state.optBoolean("laptop"),
            )
        }

        private fun arm(arm: JSONObject) =
            PearArm(arm.getString("piece"), arm.number("x", 0f), arm.number("y", 0f), arm.number("turn", 0f), arm.optBoolean("front"), arm.name("move"))
    }
}

/** From one state to the next: the arms turn for [ms], and the face changes behind a blink, [face] after the start. */
internal class PearChange(val ms: Int, private val ease: Easing, val face: Int, val shut: Float, private val lidEase: Easing) {
    /** How much of the way is gone [since] ms after the start; a little more than all of it just before the end. */
    fun share(since: Long): Float = if (since >= ms) 1f else ease.transform(since.toFloat() / ms)

    /** How open the eyes are [since] ms after the start, of 1. */
    fun lids(since: Long): Float = when {
        since < face -> between(1f, shut, lidEase.transform(since.toFloat() / face))
        since < 2L * face -> between(shut, 1f, lidEase.transform((since - face).toFloat() / face))
        else -> 1f
    }

    companion object {
        fun of(change: JSONObject) =
            PearChange(change.getInt("ms"), change.curve("ease"), change.getInt("face"), change.number("shut", 0f), change.curve("lids"))
    }
}

/** What a movement adds to a pose at one moment: moved, turned (degrees), stretched, and how solid. */
internal data class PearShift(val x: Float = 0f, val y: Float = 0f, val turn: Float = 0f, val wide: Float = 1f, val tall: Float = 1f, val alpha: Float = 1f) {
    /** Only [strength] of it, from 0 (the pose itself) to 1: so a movement can stop anywhere without a jump. */
    fun faded(strength: Float) = PearShift(
        between(0f, x, strength), between(0f, y, strength), between(0f, turn, strength),
        between(1f, wide, strength), between(1f, tall, strength), between(1f, alpha, strength),
    )

    companion object {
        val None = PearShift()
    }
}

/** One movement of the design. [whole] moves the feet along with the body. */
internal class PearMove(val ms: Int, private val times: Int, val whole: Boolean, private val ease: Easing, private val tracks: Map<String, List<Pair<Float, Float>>>) {
    val endless get() = times == 0

    /** How long it goes on, in ms; an [endless] one has no such time. */
    val lasts get() = ms.toLong() * times

    /** Where it is [since] ms after it began. One that has ended leaves the pose itself. */
    fun at(since: Long): PearShift {
        if (!endless && since >= lasts) return PearShift.None
        val time = (since % ms).toFloat() / ms
        return PearShift(value("x", 0f, time), value("y", 0f, time), value("turn", 0f, time), value("wide", 1f, time), value("tall", 1f, time), value("alpha", 1f, time))
    }

    /** As CSS does it, the curve runs anew between each two points. */
    private fun value(track: String, rest: Float, time: Float): Float {
        val points = tracks[track] ?: return rest
        val next = points.indexOfFirst { it.first > time }
        val (from, start) = points[next - 1]
        val (to, end) = points[next]
        return if (start == end) start else between(start, end, ease.transform((time - from) / (to - from)))
    }

    companion object {
        fun of(move: JSONObject) = PearMove(
            ms = move.getInt("ms"),
            times = move.getInt("times"),
            whole = move.optBoolean("whole"),
            ease = move.curve("ease"),
            tracks = move.getJSONObject("tracks").let { all -> all.keys().asSequence().associateWith { points(all.getJSONArray(it)) } },
        )

        private fun points(track: JSONArray) = List(track.length()) { track.getJSONArray(it).run { getDouble(0).toFloat() to getDouble(1).toFloat() } }
    }
}

/**
 * The shades of leaf, letter and signs for the accent the user has: a light one that goes towards yellow, itself, a
 * deep one, as light does on a leaf, and what is drawn on it. An accent close to black or white, which can be typed,
 * is brought to where they can be seen. The same sums as `ramp()` in design/bubble/build.py, which writes what the test
 * expects.
 */
internal fun pearAccent(accent: Int): Map<String, Color> {
    val (own, chroma, hue) = Oklch.lch(accent and 0xFFFFFF)
    val lightness = own.coerceIn(0.45, 0.92)
    val turn = if (chroma > 0.04) ((YELLOW - hue + 180).mod(360.0) - 180).coerceIn(-34.0, 34.0) else 0.0
    val itself = if (lightness == own) Color(AccentColorRules.opaque(accent)) else Oklch.vivid(lightness, chroma, hue)
    return mapOf(
        "glow" to Oklch.vivid((lightness + 0.17).coerceAtMost(0.93), chroma * 0.92, hue + turn),
        "accent" to itself,
        "burn" to Oklch.vivid((lightness - 0.17).coerceAtLeast(0.2), chroma * 0.95, hue - turn * 0.3),
        "mark" to Color(AccentColorRules.onColor(itself.toArgb())),
    )
}

private const val YELLOW = 100

private fun between(from: Float, to: Float, share: Float) = from + (to - from) * share

private fun JSONObject.number(key: String, otherwise: Float) = if (has(key)) getDouble(key).toFloat() else otherwise

private fun JSONObject.name(key: String) = if (has(key)) getString(key) else null

private fun JSONObject.curve(key: String) = getJSONArray(key).run { CubicBezierEasing(getDouble(0).toFloat(), getDouble(1).toFloat(), getDouble(2).toFloat(), getDouble(3).toFloat()) }
