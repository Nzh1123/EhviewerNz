package com.hippo.ehviewer.translation.engine

import android.graphics.Paint
import android.graphics.Rect

/** Canvas has no vertical layout, and font glyphs are drawn for horizontal lines. Set the marks of
 * a vertical column by hand: turn them, or move their ink to where a vertical font draws it. */
internal object VerticalPunctuation {
    private const val BRACKETS = "（）()［］[]｛｝{}「」『』《》〈〉【】〔〕〖〗"
    private const val DASHES = "ー—–―…‥～〜~"
    private const val STOPS = "，。、．"
    private const val CENTERED = "！？：；"
    private val quotes = mapOf('“' to '『', '”' to '』', '‘' to '「', '’' to '」')

    /** Vertical text has no curly quotes. An apostrophe inside a Latin word stays one. */
    fun normalize(text: String): String = buildString(text.length) {
        for ((index, char) in text.withIndex()) {
            val apostrophe = char == '’' && index > 0 && text[index - 1] in '!'..'~'
            append(if (apostrophe) char else quotes[char] ?: char)
        }
    }

    /** One cell centered on ([centerX], [centerY]), drawn with a centered alignment. */
    fun place(cell: String, centerX: Float, centerY: Float, size: Float, paint: Paint): Renderer.Glyph {
        val metrics = paint.fontMetrics
        val baseline = centerY - (metrics.ascent + metrics.descent) / 2
        val width = paint.measureText(cell)
        val scale = minOf(1f, size / width.coerceAtLeast(1f))
        val mark = cell.singleOrNull()
        fun glyph(x: Float = centerX, y: Float = baseline, rotation: Float = 0f) =
            Renderer.Glyph(cell, x, y, scale, rotation, centerX, centerY)
        if (mark == null || mark !in BRACKETS && mark !in DASHES && mark !in STOPS && mark !in CENTERED) return glyph()
        if (mark in BRACKETS) return glyph(rotation = 90f)
        val ink = Rect().also { paint.getTextBounds(cell, 0, cell.length, it) }
        val inkX = ink.exactCenterX() - width / 2
        val inkY = baseline + ink.exactCenterY() - centerY
        return when (mark) {
            in CENTERED -> glyph(centerX - inkX)
            // Dots sit on the baseline in many fonts; a turned line has to run along the column's center.
            in DASHES -> glyph(centerX - inkX, baseline - inkY, 90f)
            // The lower left corner of a horizontal cell becomes the upper right one. Fonts which
            // center their stops, as Traditional Chinese ones do, stay centered.
            else -> glyph(centerX - 2 * inkX, baseline - 2 * inkY)
        }
    }
}
