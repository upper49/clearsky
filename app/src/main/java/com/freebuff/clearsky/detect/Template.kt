package com.freebuff.clearsky.detect

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One analysis frame. [gray] holds luma values in 0..1 with the overlay tint removed. */
class GrayFrame(val w: Int, val h: Int, val gray: FloatArray, val scale: Float) {
    /** Screen motion since the previous frame, 0..1. */
    var motion: Float = 0f
}

/**
 * A small patch of pixels used for normalized cross-correlation.
 * [values] is zero-mean, [norm] is the length of that zero-mean vector.
 */
class Template(
    val name: String,
    val w: Int,
    val h: Int,
    val values: FloatArray,
    val norm: Float,
    val learned: Boolean,
    /** 1 for the icon pixels that are compared, 0 for background pixels that are ignored. */
    val mask: BooleanArray = BooleanArray(w * h) { true }
)

/**
 * A template that the user taught the app by tapping on the screen.
 * [locX] and [locY] are the tap point as fractions (0..1) of the frame, or -1 when unknown.
 * The detector looks for the icon only near that point.
 */
class LearnedTemplate(
    val id: Long,
    val label: String,
    val created: Long,
    val w: Int,
    val h: Int,
    val template: Template,
    val preview: Bitmap?,
    val locX: Float = -1f,
    val locY: Float = -1f
)

fun makeTemplate(name: String, w: Int, h: Int, raw: FloatArray, learned: Boolean): Template {
    val n = w * h
    // Background color = median of the outer border. Pixels close to it are ignored in the
    // match, so the scene behind the icon does not change the score.
    val border = ArrayList<Float>(2 * (w + h))
    for (x in 0 until w) {
        border.add(raw[x])
        border.add(raw[(h - 1) * w + x])
    }
    for (y in 1 until h - 1) {
        border.add(raw[y * w])
        border.add(raw[y * w + w - 1])
    }
    border.sort()
    val bg = border[border.size / 2]
    val auto = BooleanArray(n)
    var ink = 0
    for (i in 0 until n) {
        if (abs(raw[i] - bg) > 0.07f) {
            auto[i] = true
            ink++
        }
    }
    // When almost nothing stands out (the icon fills the whole box), compare all pixels.
    val mask = if (ink >= max(8, n / 8)) auto else BooleanArray(n) { true }
    var sum = 0f
    var count = 0
    for (i in 0 until n) if (mask[i]) { sum += raw[i]; count++ }
    val mean = sum / count
    val values = FloatArray(n)
    var normSq = 0.0
    for (i in 0 until n) {
        if (!mask[i]) continue
        val v = raw[i] - mean
        values[i] = v
        normSq += v.toDouble() * v
    }
    return Template(name, w, h, values, sqrt(normSq).toFloat().coerceAtLeast(1e-6f), learned, mask)
}

/** Resamples a template to a new size (bilinear) and rebuilds its norm. */
fun scaleTemplate(t: Template, s: Float): Template {
    val nw = max(4, (t.w * s).roundToInt())
    val nh = max(4, (t.h * s).roundToInt())
    val raw = FloatArray(nw * nh)
    for (y in 0 until nh) {
        val sy = (y + 0.5f) / s - 0.5f
        val y0 = sy.toInt().coerceIn(0, t.h - 1)
        val y1 = (y0 + 1).coerceAtMost(t.h - 1)
        val fy = (sy - y0).coerceIn(0f, 1f)
        for (x in 0 until nw) {
            val sx = (x + 0.5f) / s - 0.5f
            val x0 = sx.toInt().coerceIn(0, t.w - 1)
            val x1 = (x0 + 1).coerceAtMost(t.w - 1)
            val fx = (sx - x0).coerceIn(0f, 1f)
            val a = t.values[y0 * t.w + x0] * (1f - fx) + t.values[y0 * t.w + x1] * fx
            val b = t.values[y1 * t.w + x0] * (1f - fx) + t.values[y1 * t.w + x1] * fx
            raw[y * nw + x] = a * (1f - fy) + b * fy
        }
    }
    return makeTemplate(t.name, nw, nh, raw, t.learned)
}

