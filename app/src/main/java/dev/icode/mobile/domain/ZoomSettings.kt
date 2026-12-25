package dev.icode.mobile.domain

import kotlin.math.roundToInt

/**
 * Scale-based content surfaces whose pinch zoom persists across navigation, process death, and
 * restart (#74). Editor and Terminal persist directly through [EditorSettings.fontSizeSp] and
 * [TerminalSettings.fontSizeSp]; keys are stored in DataStore — do not rename.
 */
enum class ZoomSurface(val key: String) {
    Chat("zoom_chat"),
    Diff("zoom_diff"),
    Markdown("zoom_markdown"),
    FloatingChat("zoom_floating_chat"),
}

/** Persisted pinch-zoom scales per content surface; 1.0f means the surface's default size. */
data class ZoomSettings(
    val chat: Float = 1f,
    val diff: Float = 1f,
    val markdown: Float = 1f,
    val floatingChat: Float = 1f,
) {
    fun of(surface: ZoomSurface): Float = when (surface) {
        ZoomSurface.Chat -> chat
        ZoomSurface.Diff -> diff
        ZoomSurface.Markdown -> markdown
        ZoomSurface.FloatingChat -> floatingChat
    }

    fun with(surface: ZoomSurface, scale: Float): ZoomSettings {
        val clean = snapped(surface, scale)
        return when (surface) {
            ZoomSurface.Chat -> copy(chat = clean)
            ZoomSurface.Diff -> copy(diff = clean)
            ZoomSurface.Markdown -> copy(markdown = clean)
            ZoomSurface.FloatingChat -> copy(floatingChat = clean)
        }
    }

    companion object {
        const val MIN_SCALE = 0.6f
        const val MAX_SCALE = 2.5f
        const val FLOATING_MIN_SCALE = 0.75f
        const val FLOATING_MAX_SCALE = 1.8f

        fun range(surface: ZoomSurface): ClosedFloatingPointRange<Float> = when (surface) {
            ZoomSurface.FloatingChat -> FLOATING_MIN_SCALE..FLOATING_MAX_SCALE
            ZoomSurface.Chat, ZoomSurface.Diff, ZoomSurface.Markdown -> MIN_SCALE..MAX_SCALE
        }

        fun clamp(surface: ZoomSurface, scale: Float): Float {
            if (!scale.isFinite()) return 1f
            val bounds = range(surface)
            return scale.coerceIn(bounds.start, bounds.endInclusive)
        }

        /** Clamps [scale] and rounds to 2 decimal places so stored preferences stay clean. */
        fun snapped(surface: ZoomSurface, scale: Float): Float =
            (clamp(surface, scale) * 100f).roundToInt() / 100f
    }
}

/** Shared step calculation when pinching any terminal surface into [SettingLimits.fontSizesSp] (#74). */
object TerminalZoomRules {
    fun stepFontSizeSp(currentSp: Int, factor: Float): Int {
        val base = currentSp.coerceIn(SettingLimits.fontSizesSp)
        if (!factor.isFinite() || factor == 1f) return base
        val step = if (factor > 1f) 1 else -1
        val scaled = (base * factor).roundToInt()
        val candidate = if (scaled == base) base + step else scaled
        return candidate.coerceIn(SettingLimits.fontSizesSp)
    }
}
