package dev.icode.mobile.designsystem.pear

import android.animation.ValueAnimator
import android.graphics.Canvas
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import dev.icode.mobile.designsystem.FaceShown
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.PhoneKey

/**
 * The assistant's face (docs/design-and-navigation.md): [state], with the [key] it presses while it acts, looking to the
 * left, or [mirrored] to the right. It moves while the state goes on, and otherwise comes to rest after ten seconds;
 * not [moving], and with Android's animations off, it stands still. Each time [landings] grows it hops, as it does where
 * it was let go. Moving only draws again: nothing is laid out or composed for a frame.
 */
@Composable
internal fun Pear(state: PearState, modifier: Modifier = Modifier, key: PhoneKey? = null, mirrored: Boolean = false, moving: Boolean = true, landings: Int = 0) {
    FaceShown()
    val art = pearArt()
    val flip = animateFloatAsState(if (mirrored) -1f else 1f, tween(FLIP_MILLIS, easing = FastOutSlowInEasing), label = "pear flip")
    if (art == null) Spacer(modifier) else Drawn(art, state, key?.name, moving, landings, flip::value, modifier)
}

/**
 * The assistant beside what it says, [tall] high: small, so without arms and sign, which could not be read, and still,
 * for a chat shows many.
 */
@Composable
internal fun PearHead(tall: Dp, modifier: Modifier = Modifier) {
    val art = pearArt()
    val stage = remember(art) { art?.let { made -> PearStage(made.drawing).apply { stand(PearState.Idle, null, 0L) } } }
    Spacer(
        modifier.size(tall * (HEAD_WIDE / HEAD_TALL), tall).drawBehind {
            if (art == null || stage == null) return@drawBehind
            drawIntoCanvas {
                it.nativeCanvas.keep {
                    scale(size.height / HEAD_TALL, size.height / HEAD_TALL)
                    translate(-HEAD_LEFT, -HEAD_TOP)
                    PearPen(this, art, stage, 0L, mirrored = false).draw(arms = false)
                }
            }
        },
    )
}

/** The pictures in the accent of now; null until they are made. */
@Composable
private fun pearArt(): PearArt? {
    val context = LocalContext.current.applicationContext
    val accent = IcodeColors.AccentFill.toArgb()
    var art by remember { mutableStateOf(PearArt.ready(accent)) }
    LaunchedEffect(accent) { art = PearArt.of(context, accent) }
    return art
}

@Composable
private fun Drawn(art: PearArt, state: PearState, key: String?, moving: Boolean, landings: Int, flip: () -> Float, modifier: Modifier) {
    val stage = remember(art.drawing) { PearStage(art.drawing) }
    var time by remember { mutableLongStateOf(0L) }
    var landed by remember { mutableIntStateOf(landings) }
    LaunchedEffect(stage, state, key, moving, landings) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            withFrameMillis { stage.stand(state, key, it); time = it }
            return@LaunchedEffect
        }
        var restAt = 0L
        withFrameMillis {
            stage.go(state, key, it)
            stage.rest(!moving, it)
            if (landed != landings) stage.land(it + LANDS_AFTER_MILLIS)
            landed = landings
            restAt = if (state.goesOn) Long.MAX_VALUE else it + REST_AFTER_MILLIS
            time = it
        }
        while (stage.moves(time)) withFrameMillis {
            if (it >= restAt) stage.rest(true, it)
            time = it
        }
    }
    Spacer(
        modifier.drawBehind {
            val at = time
            drawIntoCanvas {
                val canvas = it.nativeCanvas
                canvas.keep {
                    scale(size.width / BOX, size.height / BOX)
                    scale(flip(), 1f, BOX / 2, 0f)
                    PearPen(this, art, stage, at, mirrored = flip() < 0f).draw()
                }
            }
        },
    )
}

/** Draws one moment of the pear, in the design's box of 240 by 240 with the feet at the bottom. */
private class PearPen(private val canvas: Canvas, private val art: PearArt, private val stage: PearStage, private val at: Long, private val mirrored: Boolean) {
    private val drawing = art.drawing
    private val pose = stage.pose(at)
    private val worn = stage.face(at)
    private val strength = stage.strength(at)

    fun draw(arms: Boolean = true) {
        val whole = stage.body.whole
        val body = stage.body.at(at).faded(strength)
        canvas.keep {
            shift(stage.landing.at(at).faded(strength), drawing.feetAt)
            if (whole) shift(body, drawing.feetAt)
            piece("feet")
            if (!whole) shift(body, drawing.feetAt)
            shift(PearShift(turn = pose.lean, wide = pose.wide, tall = pose.tall), drawing.feetAt)
            if (arms) arms(front = false)
            keep {
                shift(PearShift(turn = pose.leaf), drawing.leafAt)
                shift(drawing.leafMove.at(at).faded(strength), drawing.leafAt)
                piece("sprout")
            }
            piece("torso")
            if (!worn.pose.laptop) keep {
                translate(pose.face * drawing.shares.getValue("letter"), 0f)
                upright(drawing.uprightLetter)
                piece("letter")
            }
            face()
            if (arms) arms(front = true)
        }
        if (worn.pose.laptop) parts(drawing.laptop, drawing.uprightLaptop)
        worn.pose.sign?.let { parts(drawing.signs.getValue(it), drawing.uprightSigns[it]) }
        worn.key?.let(drawing.keys::get)?.let { parts(it, drawing.uprightKey) }
    }

    private fun arms(front: Boolean) {
        pose.left?.takeIf { it.front == front }?.let { arm(it, stage.left) }
        pose.right?.takeIf { it.front == front }?.let { arm(it, stage.right) }
    }

    private fun arm(arm: PearArm, motion: PearMotion) = canvas.keep {
        translate(arm.x, arm.y)
        rotate(arm.turn)
        shift(motion.at(at).faded(strength))
        piece(arm.piece)
    }

    private fun face() {
        for ((side, share) in CHEEKS) canvas.keep {
            translate(pose.face * drawing.shares.getValue(share), 0f)
            piece(side)
        }
        canvas.keep {
            shift(PearShift(tall = stage.lids(at)), drawing.lidsAt)
            EYES.forEachIndexed { i, share -> keep { eye(i, pose.face * drawing.shares.getValue(share)) } }
        }
        if (worn.pose.tear) parts(drawing.tear, null)
        val mouth = worn.pose.mouth ?: return
        canvas.keep {
            translate(drawing.mouthAt.x + pose.face * drawing.shares.getValue("mouth"), drawing.mouthAt.y)
            shift(stage.talk.at(at).faded(strength))
            piece(drawing.mouths.getValue(mouth))
        }
    }

    private fun eye(i: Int, turned: Float) {
        val (eye, look) = drawing.eyes.getValue(worn.pose.eyes)[i]
        canvas.translate(drawing.eyesAt[i].x + turned, drawing.eyesAt[i].y)
        canvas.keep {
            if (worn.pose.blink) shift(drawing.blinkMove.at(at).faded(strength))
            piece(eye)
            if (worn.pose.glance) shift(drawing.glanceMove.at(at).faded(strength))
            if (look != null) piece(look)
        }
        worn.pose.brows?.let { canvas.piece(drawing.brows.getValue(it)[i]) }
    }

    private fun parts(parts: List<PearPart>, upright: Float?) = canvas.keep {
        if (upright != null) upright(upright)
        for (part in parts) {
            val since = (at - worn.since).coerceAtLeast(0) + part.ahead
            val moved = part.move?.run { at(since) }?.let { if (part.move.endless) it.faded(strength) else it } ?: PearShift.None
            if (moved.alpha <= 0f) continue
            keep {
                if (moved.alpha < 1f) saveLayerAlpha(-PearArt.ROOM, -PearArt.ROOM, BOX + PearArt.ROOM, BOX + PearArt.ROOM, (moved.alpha * OPAQUE).toInt())
                translate(part.x, part.y)
                rotate(part.turn)
                shift(moved, part.middle)
                piece(part.piece)
            }
        }
    }

    /** Turned back where the pear is mirrored, round [middle], so that it can be read. */
    private fun Canvas.upright(middle: Float) {
        if (mirrored) scale(-1f, 1f, middle, 0f)
    }

    private fun Canvas.piece(name: String) = keep {
        translate(-PearArt.ROOM, -PearArt.ROOM)
        drawPicture(art.picture(name))
    }

    private fun Canvas.shift(by: PearShift, middle: PearSpot = ORIGIN) {
        translate(middle.x + by.x, middle.y + by.y)
        rotate(by.turn)
        scale(by.wide, by.tall)
        translate(-middle.x, -middle.y)
    }

    private companion object {
        val ORIGIN = PearSpot(0f, 0f)
        val CHEEKS = listOf("cheek-l" to "cheek_l", "cheek-r" to "cheek_r")
        val EYES = listOf("l", "r")
        const val OPAQUE = 255
    }
}

private inline fun Canvas.keep(draw: Canvas.() -> Unit) {
    val before = save()
    draw()
    restoreToCount(before)
}

private const val BOX = 240f
/** What of the box [PearHead] shows: the pear without its arms, from the leaf to the feet. */
private const val HEAD_LEFT = 37f
private const val HEAD_TOP = 12f
private const val HEAD_WIDE = 170f
private const val HEAD_TALL = 224f
private const val FLIP_MILLIS = 240
private const val REST_AFTER_MILLIS = 10_000L
/** Let go, it is still on its way to the edge. */
private const val LANDS_AFTER_MILLIS = 300L
