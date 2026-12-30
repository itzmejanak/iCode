package dev.icode.mobile.domain.phone

/** What the agent does to an element of the screen (docs/voice-and-phone-control.md). */
sealed interface PhoneAct {
    /** A tap; a long press when [hold], or a double tap when [doubleTap]. */
    data class Tap(val hold: Boolean = false, val doubleTap: Boolean = false) : PhoneAct

    /** [text] into a field — in place of what it holds, or after it — then its keyboard's action when [submit]. */
    data class Type(val text: String, val replace: Boolean = true, val submit: Boolean = false) : PhoneAct

    data class Scroll(
        val direction: PhoneDirection,
        val distance: PhoneScrollDistance = PhoneScrollDistance.Medium,
        val count: Int = 1,
    ) : PhoneAct

    /** Sets a slider / range input (`<input type="range">`, `SeekBar`) to normalized [fraction] in `0f..1f`. */
    data class Progress(val fraction: Float) : PhoneAct
}

enum class PhoneDirection {
    Up, Down, Left, Right;

    val back: PhoneDirection get() = when (this) { Up -> Down; Down -> Up; Left -> Right; Right -> Left }
}

/** Scroll/swipe reach & velocity: [Small] for precise 1-2 tick wheel/picker nudges, [Large] for fast traversal. */
enum class PhoneScrollDistance(val word: String) {
    Small("small"),
    Medium("medium"),
    Large("large"),
}

/** Android global navigation keys (`global = true`) and editor/browser keys (`global = false`). */
enum class PhoneKey(val word: String, val global: Boolean = true) {
    Back("back"),
    Home("home"),
    Recents("recents"),
    Notifications("notifications"),
    QuickSettings("quick settings"),
    Enter("enter", global = false),
    Tab("tab", global = false),
    Escape("escape", global = false),
    Backspace("backspace", global = false),
    SelectAll("select all", global = false),
    Copy("copy", global = false),
    Paste("paste", global = false),
    Up("up", global = false),
    Down("down", global = false),
    Left("left", global = false),
    Right("right", global = false),
    Refresh("refresh", global = false),
    AddressBar("address bar", global = false),
}

/** A picture of the screen, as the model sees it: JPEG at the phone's aspect, its longest side at most [MAX_SIDE]. */
class PhoneShot(val jpeg: ByteArray, val width: Int, val height: Int, /** Picture pixels per screen pixel. */ val scale: Float) {
    /** A point of the picture, ([x], [y]), on the screen. */
    fun onScreen(x: Int, y: Int): Pair<Int, Int> = (x / scale).toInt() to (y / scale).toInt()

    override fun toString(): String = "PhoneShot(${width}x$height, ${jpeg.size} bytes)"

    companion object {
        const val MAX_SIDE = 1280
        const val MAX_SIDE_DETAIL = 1600

        /** JPEG quality: text on the screen stays readable to the model at a fifth of PNG's size. */
        const val QUALITY = 75
        const val QUALITY_DETAIL = 85

        /** The scale that brings a screen of [width] × [height] within [maxSide]; never above 1. */
        fun scaleFor(width: Int, height: Int, maxSide: Int = MAX_SIDE): Float = minOf(1f, maxSide.toFloat() / maxOf(width, height, 1))
    }
}

/** What stopped an act on the phone, in the words the model reads: it can look again, or hand over. */
open class PhoneException(message: String) : Exception(message)
