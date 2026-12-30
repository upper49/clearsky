package com.freebuff.clearsky.detect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Built-in exit-button shapes: X glyphs, words like "Skip", "Skip Ad", "Close",
 * and the circled skip/next symbol (triangle + bar) that many video ads use as
 * their close button. They are drawn with the system fonts and Canvas at
 * analysis scale, so the app ships no image assets and needs no model download.
 */
object Builtins {
    fun build(): List<Template> {
        val out = ArrayList<Template>()
        for (glyph in listOf("\u2715", "\u00D7", "X")) {
            for (size in listOf(18, 24, 30)) {
                render(glyph, "x:$glyph@$size", size)?.let { out += it }
            }
        }
        for (word in listOf("Skip", "Skip Ad", "Close")) {
            for (size in listOf(13, 18)) {
                render(word, "word:$word@$size", size)?.let { out += it }
            }
        }
        // Video-ad skip/close button: bright triangle + bar inside a faint outlined
        // circle (sizes are the glyph height in analysis pixels).
        for (h in 6..10) {
            skipGlyph("skip@$h", h.toFloat(), 0.72f, 0.12f, 0.19f, 1.43f, ringed = true)?.let { out += it }
        }
        // Same skip button with a dark filled disc behind the glyph instead of an outline.
        for (h in 8..10) {
            skipGlyph("skipd@$h", h.toFloat(), 0.76f, 0.00f, 0.17f, 1.30f, ringed = false)?.let { out += it }
        }
        // Dark disc with a wider triangle and a thin bar.
        skipGlyph("skipd@9w", 9f, 0.84f, 0.00f, 0.13f, 1.30f, ringed = false)?.let { out += it }
        // Small round dark badge used by Meta video ads (top-right skip ▶|): tight disc, small glyph.
        for (h in listOf(8.5f, 9f, 9.5f)) {
            skipGlyph("skipm@$h", h, 0.76f, 0.00f, 0.17f, 1.12f, ringed = false)?.let { out += it }
        }
        // Tighter ring around the glyph (AppLovin top-corner skip button: the ring is only
        // about twice the glyph height across, not three times).
        for (h in listOf(7f, 7.5f, 8f)) {
            skipGlyph("skipr@$h", h, 0.72f, 0.12f, 0.19f, 1.05f, ringed = true)?.let { out += it }
        }
        // Tight crop of the dark pill with "Skip ▶|" as used by Meta video ads: no pill edges and
        // almost no background, so bright video behind the translucent pill lowers the match less.
        skipPillTight("word:Skip tight@10", textPx = 10f, weight = 600, glyphH = 9.5f, wordGap = 6f, pad = 2.5f)?.let { out += it }
        skipPillTight("word:Skip tight@10.5", textPx = 10.5f, weight = 500, glyphH = 10f, wordGap = 6f, pad = 2.5f)?.let { out += it }
        return out
    }

    private fun render(text: String, name: String, sizePx: Int): Template? {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = sizePx.toFloat()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bounds = Rect()
        paint.getTextBounds(text, 0, text.length, bounds)
        val w = bounds.width() + 4
        val h = bounds.height() + 4
        if (w < 6 || h < 6 || w > 160) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawText(text, 2f - bounds.left, 2f - bounds.top, paint)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        val raw = FloatArray(w * h) { Color.alpha(px[it]) / 255f }
        return makeTemplate(name, w, h, raw, learned = false)
    }

    /**
     * Tight "Skip" + triangle-bar control at analysis scale. The canvas holds only the
     * bright label and glyph plus [pad] pixels of background, so the match does not
     * depend on the pill shape or on the video behind it.
     */
    private fun skipPillTight(
        name: String,
        textPx: Float,
        weight: Int,
        glyphH: Float,
        wordGap: Float,
        pad: Float
    ): Template? {
        // Measure the label ink to get its size.
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = textPx
            typeface = if (weight >= 600) {
                Typeface.create("sans-serif", Typeface.BOLD)
            } else {
                Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        }
        val b = Rect()
        textPaint.getTextBounds("Skip", 0, 4, b)
        val wordW = b.width().toFloat()

        val triW = 0.61f * glyphH
        val gap = 0.11f * glyphH
        val barW = 0.15f * glyphH
        val gx = pad + wordW + wordGap
        val totalW = gx + triW + gap + barW
        val totalH = max(pad + b.height(), pad + glyphH)
        val w = ceil(totalW + pad).toInt()
        val ht = ceil(totalH + pad).toInt()
        if (w < 6 || ht < 6 || w > 160) return null

        val bmp = Bitmap.createBitmap(w, ht, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val grayBg = (255f * 0.025f).roundToInt()
        canvas.drawColor(Color.rgb(grayBg, grayBg, grayBg))
        canvas.drawText("Skip", pad - b.left, pad - b.top, textPaint)

        val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val tri = Path().apply {
            moveTo(gx, pad)
            lineTo(gx, pad + glyphH)
            lineTo(gx + triW, pad + glyphH / 2f)
            close()
        }
        canvas.drawPath(tri, glyph)
        val bx = gx + triW + gap
        canvas.drawRect(bx, pad, bx + barW, pad + glyphH, glyph)

        val px = IntArray(w * ht)
        bmp.getPixels(px, 0, w, 0, 0, w, ht)
        bmp.recycle()
        val raw = FloatArray(w * ht) { Color.red(px[it]) / 255f }
        return makeTemplate(name, w, ht, raw, learned = false)
    }

    /**
     * Draws the skip/next glyph at analysis scale. [h] is the glyph height in pixels.
     * With [ringed] the badge is a faint outline circle; without it the badge is a
     * dark filled disc on a slightly lighter background.
     */
    private fun skipGlyph(
        name: String,
        h: Float,
        triFactor: Float,
        gapFactor: Float,
        barFactor: Float,
        radiusFactor: Float,
        ringed: Boolean
    ): Template? {
        val hf = h
        val triW = triFactor * hf
        val barW = barFactor * hf
        val gap = gapFactor * hf
        val glyphW = triW + gap + barW
        val r = radiusFactor * hf + 2f
        val w = max(4, ceil(glyphW + 2f * r).toInt())
        val ht = max(4, ceil(hf + 2f * r).toInt())
        val bmp = Bitmap.createBitmap(w, ht, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = w / 2f
        val cy = ht / 2f

        if (ringed) {
            canvas.drawColor(Color.BLACK)
            val ringGray = (255f * 0.15f).roundToInt()
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 0.75f
                color = Color.rgb(ringGray, ringGray, ringGray)
            }
            canvas.drawCircle(cx, cy, r, ring)
        } else {
            val bgGray = (255f * 0.09f).roundToInt()
            canvas.drawColor(Color.rgb(bgGray, bgGray, bgGray))
            val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.BLACK
            }
            canvas.drawCircle(cx, cy, r, disc)
        }

        // Bright triangle followed by a vertical bar.
        val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val x0 = r
        val y0 = r
        val tri = Path().apply {
            moveTo(x0, y0)
            lineTo(x0, y0 + hf)
            lineTo(x0 + triW, y0 + hf / 2f)
            close()
        }
        canvas.drawPath(tri, glyph)
        val bx = x0 + triW + gap
        canvas.drawRect(bx, y0, bx + barW, y0 + hf, glyph)

        val px = IntArray(w * ht)
        bmp.getPixels(px, 0, w, 0, 0, w, ht)
        bmp.recycle()
        val raw = FloatArray(w * ht) { Color.red(px[it]) / 255f }
        return makeTemplate(name, w, ht, raw, learned = false)
    }
}
