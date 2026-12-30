package dev.icode.mobile.designsystem.pear

import android.content.Context
import android.graphics.Picture
import com.caverock.androidsvg.SVG
import androidx.compose.ui.graphics.toArgb
import dev.icode.mobile.domain.AccentColorRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The pear ready to be drawn in one accent: AndroidSVG, which draws iCode's file icons, turns each piece into a
 * [Picture] once, off the main thread. After that only positions change ([Pear]).
 */
internal class PearArt private constructor(val drawing: PearDrawing, private val pictures: Map<String, Picture>) {
    fun picture(piece: String): Picture = pictures.getValue(piece)

    companion object {
        /** The room round each piece, so that nothing it draws is cut: its box starts at -[ROOM]. */
        const val ROOM = 60f
        private const val SIDE = 360
        private const val FILE = "pear/pear.json"
        private const val MAX_ACCENTS = 3
        private val made = LinkedHashMap<Int, PearArt>()
        private val making = Mutex()

        /** The pear in [accent], if it has been made. */
        fun ready(accent: Int): PearArt? = synchronized(made) { made[accent] }

        suspend fun of(context: Context, accent: Int): PearArt = ready(accent) ?: making.withLock {
            ready(accent) ?: withContext(Dispatchers.Default) { make(context, accent) }.also { art ->
                synchronized(made) {
                    if (made.size >= MAX_ACCENTS) made.remove(made.keys.first())
                    made[accent] = art
                }
            }
        }

        private fun make(context: Context, accent: Int): PearArt {
            val drawing = synchronized(made) { made.values.firstOrNull() }?.drawing
                ?: PearDrawing(JSONObject(context.assets.open(FILE).bufferedReader().use { it.readText() }))
            val colours = drawing.colours + pearAccent(accent).mapValues { AccentColorRules.hex(it.value.toArgb()) }
            return PearArt(drawing, drawing.pieces.mapValues { (_, svg) ->
                SVG.getFromString(COLOUR.replace(svg) { colours.getValue(it.groupValues[1]) }).renderToPicture(SIDE, SIDE)
            })
        }

        private val COLOUR = Regex("@(\\w+)@")
    }
}
