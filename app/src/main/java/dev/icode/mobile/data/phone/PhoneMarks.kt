package dev.icode.mobile.data.phone

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneShot
import java.io.ByteArrayOutputStream

/**
 * In-memory Set-of-Mark (SoM) screenshot annotator for vision-capable models
 * (docs/voice-and-phone-control.md): draws crisp numbered boxes matching [PhoneScreen.elements]
 * onto the downscaled bitmap copy sent to the model — never shown on the phone screen and never
 * written to disk — so small buttons, icons, custom JS divs, and canvas controls stay grounded.
 */
internal object PhoneMarks {
    fun draw(bitmap: Bitmap, screen: PhoneScreen, scale: Float) {
        if (!bitmap.isMutable || scale <= 0f || screen.elements.isEmpty()) return
        val canvas = Canvas(bitmap)
        val width = bitmap.width.toFloat()
        val height = bitmap.height.toFloat()
        val maxArea = width * height * MAX_ELEMENT_SCREEN_SHARE
        val candidates = screen.elements.filter { el -> shouldMark(el, scale, maxArea) }
            .sortedByDescending { if (it.abilities.isNotEmpty()) 1 else 0 }
            .take(MAX_MARKS)
        if (candidates.isEmpty()) return

        val interactiveStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.rgb(255, 87, 34)
        }
        val webCandidateStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.75f
            color = Color.rgb(0, 150, 136)
        }
        val tagFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(225, 24, 24, 28)
        }
        val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }
        val placedTags = mutableListOf<RectF>()

        candidates.forEach { el ->
            val left = (el.bounds.left * scale).coerceIn(0f, width - 1f)
            val top = (el.bounds.top * scale).coerceIn(0f, height - 1f)
            val right = (el.bounds.right * scale).coerceIn(left + 1f, width)
            val bottom = (el.bounds.bottom * scale).coerceIn(top + 1f, height)
            val box = RectF(left, top, right, bottom)
            canvas.drawRect(box, if (el.abilities.isNotEmpty()) interactiveStroke else webCandidateStroke)

            val label = el.number.toString()
            val textW = tagText.measureText(label)
            val tagW = textW + TAG_PAD_X * 2f
            val tagH = TAG_HEIGHT
            var tagLeft = left.coerceIn(0f, (width - tagW).coerceAtLeast(0f))
            var tagTop = (top - tagH).let { if (it < 0f) top else it }.coerceIn(0f, (height - tagH).coerceAtLeast(0f))
            var tagRect = RectF(tagLeft, tagTop, tagLeft + tagW, tagTop + tagH)
            if (placedTags.any { RectF.intersects(it, tagRect) }) {
                val altTop = (bottom - tagH).coerceIn(0f, (height - tagH).coerceAtLeast(0f))
                val altLeft = (right - tagW).coerceIn(0f, (width - tagW).coerceAtLeast(0f))
                tagRect = RectF(altLeft, altTop, altLeft + tagW, altTop + tagH)
            }
            placedTags += tagRect
            canvas.drawRoundRect(tagRect, 4f, 4f, tagFill)
            canvas.drawText(label, tagRect.left + TAG_PAD_X, tagRect.bottom - TAG_BASELINE_OFFSET, tagText)
        }
    }

    /** Decodes [shot] (e.g. from Shizuku fallback), draws Set-of-Mark overlays, and re-encodes JPEG. */
    fun annotateShot(shot: PhoneShot, screen: PhoneScreen): PhoneShot {
        val options = BitmapFactory.Options().apply { inMutable = true }
        val bitmap = BitmapFactory.decodeByteArray(shot.jpeg, 0, shot.jpeg.size, options) ?: return shot
        return try {
            draw(bitmap, screen, shot.scale)
            val jpeg = ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, PhoneShot.QUALITY, out)
                out.toByteArray()
            }
            PhoneShot(jpeg, bitmap.width, bitmap.height, shot.scale)
        } finally {
            bitmap.recycle()
        }
    }

    private fun shouldMark(element: PhoneElement, scale: Float, maxArea: Float): Boolean {
        if (element.bounds.empty) return false
        val area = (element.bounds.width * scale) * (element.bounds.height * scale)
        if (area < MIN_AREA || area > maxArea) return false
        if (element.role == "web page" || element.role == "list") return false
        return element.abilities.isNotEmpty() || (element.inWeb && (element.role == "image" || element.label.length <= MAX_WEB_CANDIDATE_LABEL))
    }

    private const val MAX_MARKS = 90
    private const val MAX_ELEMENT_SCREEN_SHARE = 0.7f
    private const val MIN_AREA = 80f
    private const val MAX_WEB_CANDIDATE_LABEL = 60
    private const val TAG_PAD_X = 5f
    private const val TAG_HEIGHT = 22f
    private const val TAG_BASELINE_OFFSET = 5f
}
