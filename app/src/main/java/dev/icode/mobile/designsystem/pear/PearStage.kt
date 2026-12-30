package dev.icode.mobile.designsystem.pear

import dev.icode.mobile.domain.phone.BubbleState
import org.json.JSONArray
import org.json.JSONObject

/** One piece of a sign, the laptop or the tear: where it stands, how it moves round its [middle], and how far [ahead] of the others. */
internal class PearPart(val piece: String, val move: PearMove?, val x: Float, val y: Float, val turn: Float, val middle: PearSpot, val ahead: Long)

internal data class PearSpot(val x: Float, val y: Float)

/** `pear.json` as the drawing needs it, all but the pictures. */
internal class PearDrawing(file: JSONObject) {
    private val moves = file.getJSONObject("moves").map { PearMove.of(getJSONObject(it)) }
    private val places = file.getJSONObject("places")
    private val upright = file.getJSONObject("upright")
    val change = PearChange.of(file.getJSONObject("change"))
    val poses = file.getJSONObject("states").let { all -> BubbleState.entries.associateWith { PearPose.of(all.getJSONObject(it.name.lowercase())) } }
    val pieces = file.getJSONObject("pieces").map(JSONObject::getString)
    val colours = file.getJSONObject("colours").map(JSONObject::getString)
    /** Left and right: the eye, and what of it looks about. */
    val eyes = file.getJSONObject("eyes").map { eyes -> List(2) { getJSONArray(eyes).getJSONObject(it).run { getString("piece") to optString("look").ifEmpty { null } } } }
    val brows = file.getJSONObject("brows").map { brows -> List(2) { getJSONArray(brows).getJSONObject(it).getString("piece") } }
    val mouths = file.getJSONObject("mouths").map { getJSONObject(it).getString("piece") }
    val signs = file.getJSONObject("signs").map { parts(getJSONArray(it)) }
    val keys = file.getJSONObject("keys").map { parts(getJSONArray(it)) }
    val laptop = parts(file.getJSONArray("laptop"))
    val tear = parts(file.getJSONArray("tear"))
    /** How much of a turned face's shift each part of it takes. */
    val shares = file.getJSONObject("shares").map { getDouble(it).toFloat() }
    val eyesAt = places.getJSONArray("eyes").let { at -> List(2) { spot(at.getJSONArray(it)) } }
    val mouthAt = spot(places.getJSONArray("mouth"))
    val lidsAt = spot(places.getJSONArray("lids"))
    val leafAt = spot(places.getJSONArray("leaf"))
    val feetAt = spot(places.getJSONArray("feet"))
    /** What stays readable where the pear is mirrored, by the middle it is turned back round. */
    val uprightLetter = upright.getDouble("letter").toFloat()
    val uprightLaptop = upright.getDouble("laptop").toFloat()
    val uprightKey = upright.getDouble("key").toFloat()
    val uprightSigns = upright.getJSONObject("signs").map { getDouble(it).toFloat() }
    val leafMove = move("leaf")
    val blinkMove = move("blink")
    val glanceMove = move("glance")

    fun move(name: String): PearMove = moves.getValue(name)

    private fun parts(all: JSONArray) = List(all.length()) { i ->
        val part = all.getJSONObject(i)
        PearPart(
            part.getString("piece"), part.optString("move").ifEmpty { null }?.let(::move),
            part.optDouble("x", 0.0).toFloat(), part.optDouble("y", 0.0).toFloat(), part.optDouble("turn", 0.0).toFloat(),
            part.optJSONArray("round")?.let(::spot) ?: PearSpot(0f, 0f), part.optLong("ahead"),
        )
    }

    private fun spot(at: JSONArray) = PearSpot(at.getDouble(0).toFloat(), at.getDouble(1).toFloat())

    private fun <T> JSONObject.map(value: JSONObject.(String) -> T): Map<String, T> = keys().asSequence().associateWith { value(it) }
}

/** What changes behind the blink, worn [since] a moment. */
internal class PearFace(val pose: PearPose, val key: String?, val since: Long)

/**
 * The pear on its way through the states: at any moment, its pose, its face, and how each thing moves.
 * Time comes from outside, in ms, so nothing here waits or runs by itself. It begins idle, long ago.
 */
internal class PearStage(val drawing: PearDrawing) {
    private val change = drawing.change
    private val lasts = maxOf(change.ms, 2 * change.face).toLong()
    private var from = drawing.poses.getValue(BubbleState.Idle)
    private var to = from
    private var changedAt = -lasts
    private var face = PearFace(to, null, changedAt)
    private var lastFace = face
    private var resting = false
    private var restChangedAt = changedAt
    private var strengthThen = 1f

    val body = PearMotion(change.ms)
    val left = PearMotion(change.ms)
    val right = PearMotion(change.ms)
    val talk = PearMotion(change.ms)
    /** The hop where it was let go: on top of all else, the feet too. */
    val landing = PearMotion(change.ms)

    init {
        moveAs(to, changedAt)
    }

    /** To [state], pressing [key], from wherever it is at [now]. */
    fun go(state: BubbleState, key: String?, now: Long) {
        val next = drawing.poses.getValue(state)
        if (next === to && key == face.key) return
        from = pose(now)
        lastFace = face(now)
        to = next
        changedAt = now
        face = PearFace(next, key, now + change.face)
        moveAs(next, now)
    }

    /** To [state] with no way there, for a phone whose animations are off. */
    fun stand(state: BubbleState, key: String?, now: Long) {
        go(state, key, now - LONG_AGO)
        from = to
        lastFace = face
        resting = true
        strengthThen = 0f
        restChangedAt = now
    }

    /** It lands at [at], with a hop. */
    fun land(at: Long) = landing.go(drawing.move("hop"), at)

    /** Movement fades out, or in again. */
    fun rest(rest: Boolean, now: Long) {
        if (rest == resting) return
        strengthThen = strength(now)
        restChangedAt = now
        resting = rest
    }

    fun pose(now: Long): PearPose = from.toward(to, change.share(now - changedAt))

    /** The face it wears: the old one until the eyes are shut. */
    fun face(now: Long): PearFace = if (now >= face.since) face else lastFace

    fun lids(now: Long): Float = change.lids(now - changedAt)

    /** How much of each movement shows, of 1. */
    fun strength(now: Long): Float {
        val share = ((now - restChangedAt).toFloat() / change.ms).coerceIn(0f, 1f)
        return strengthThen + ((if (resting) 0f else 1f) - strengthThen) * share
    }

    /** Something still moves after [now]: the next frame is another one. What has begun, a sign's pop too, is brought to its end. */
    fun moves(now: Long): Boolean = !resting || strength(now) > 0f || now - changedAt < lasts || now - face.since < pops(face)

    private fun pops(face: PearFace): Long =
        (face.pose.sign?.let(drawing.signs::getValue).orEmpty() + face.key?.let(drawing.keys::get).orEmpty()).maxOfOrNull { part -> part.move?.takeIf { !it.endless }?.lasts ?: 0L } ?: 0L

    private fun moveAs(pose: PearPose, now: Long) {
        body.go(pose.body?.let(drawing::move), now)
        left.go(pose.left?.move?.let(drawing::move), now)
        right.go(pose.right?.move?.let(drawing::move), now)
        talk.go(pose.talk?.let(drawing::move), now)
    }

    private companion object {
        /** All that was begun then has ended. */
        const val LONG_AGO = 60_000L
    }
}

/** How one thing moves: a new movement fades in over [fadeMs] while the one before it fades out, so neither jumps. */
internal class PearMotion(private val fadeMs: Int) {
    private var now: PearMove? = null
    private var since = 0L
    private var before: PearMove? = null
    private var beforeSince = 0L

    /** The feet go along: it hops, or shakes. */
    val whole get() = now?.whole == true

    /** One without an end goes on where the next state has the same; one with an end is played again. */
    fun go(move: PearMove?, at: Long) {
        if (move === now && move?.endless != false) return
        before = now
        beforeSince = since
        now = move
        since = at
    }

    fun at(time: Long): PearShift {
        val shown = ((time - since).toFloat() / fadeMs).coerceIn(0f, 1f)
        val new = now?.let { it.at((time - since).coerceAtLeast(0)).faded(if (it.endless) shown else 1f) } ?: PearShift.None
        val old = before?.takeIf { shown < 1f }?.at((time - beforeSince).coerceAtLeast(0))?.faded(1f - shown) ?: return new
        return PearShift(new.x + old.x, new.y + old.y, new.turn + old.turn, new.wide * old.wide, new.tall * old.tall, new.alpha * old.alpha)
    }
}
