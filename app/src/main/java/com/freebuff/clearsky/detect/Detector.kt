package com.freebuff.clearsky.detect

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A place on the analysis frame where an exit icon was found. cx/cy are the center.
 * [tiny] is true for learned templates smaller than 16 px in one size; they are too small
 * to be trusted at the normal confidence level.
 */
data class Hit(
    val cx: Float,
    val cy: Float,
    val score: Float,
    val label: String,
    val builtin: Boolean = false,
    val tiny: Boolean = false
)

/** A circle (in analysis frame coordinates) that must never be clicked, e.g. our own train button. */
data class Exclude(val cx: Float, val cy: Float, val radius: Float)

/**
 * On-device visual matcher. It slides each template over the frame and scores
 * every position with normalized cross-correlation. Learned templates are
 * searched over the whole frame and at several sizes. Built-in shapes are
 * searched only near the screen corners, where exit buttons usually sit.
 */
class Detector(private val builtins: List<Template>) {

    // Corner bands: top-right, top-left, bottom-right, bottom-left (fractions of the frame).
    private val zones = listOf(
        floatArrayOf(0.42f, 0.00f, 1.00f, 0.24f),
        floatArrayOf(0.00f, 0.00f, 0.36f, 0.24f),
        floatArrayOf(0.52f, 0.82f, 1.00f, 1.00f),
        floatArrayOf(0.00f, 0.82f, 0.48f, 1.00f)
    )

    fun findBest(
        frame: GrayFrame,
        learned: List<LearnedTemplate>,
        builtinsOn: Boolean,
        threshold: Float,
        exclude: Exclude?
    ): Hit? {
        var best: Hit? = null

        for (lt in learned) {
            val tpl = lt.template
            if (tpl.w > frame.w || tpl.h > frame.h) continue
            // Tiny learned cut-outs (under 16 px) match many look-alike spots, such as
            // "Open Website" buttons and preview X marks. They are kept on the phone but
            // never used for auto-tap.
            if (min(tpl.w, tpl.h) < 16) continue
            var h = searchLearned(frame, tpl, lt, exclude, threshold)
            if (h != null && h.score < threshold) {
                for (s in floatArrayOf(0.8f, 0.9f, 1.12f, 1.25f)) {
                    val st = scaleTemplate(tpl, s)
                    if (st.w > frame.w || st.h > frame.h) continue
                    val hs = searchLearned(frame, st, lt, exclude, threshold)
                    if (hs != null && (h == null || hs.score > h.score)) h = hs
                }
            }
            // searchLearned() already maps the hit to the point the user taught.
            if (h != null && (best == null || h.score > best.score)) best = h
        }

        if (builtinsOn) {
            val hb = bestBuiltin(frame, exclude)
            if (hb != null && (best == null || hb.score > best.score)) best = hb
        }
        return best
    }

    /** Best match among the built-in shapes only (no learned templates), optionally by name prefix. */
    fun bestBuiltin(frame: GrayFrame, exclude: Exclude?, prefix: String? = null): Hit? {
        var best: Hit? = null
        for (b in builtins) {
            if (prefix != null && !b.name.startsWith(prefix)) continue
            if (b.w > frame.w || b.h > frame.h) continue
            for (z in zones) {
                val x0 = (z[0] * frame.w).toInt().coerceIn(0, frame.w - b.w)
                val y0 = (z[1] * frame.h).toInt().coerceIn(0, frame.h - b.h)
                val x1 = (z[2] * frame.w).toInt().coerceIn(0, frame.w - b.w)
                val y1 = (z[3] * frame.h).toInt().coerceIn(0, frame.h - b.h)
                if (x1 < x0 || y1 < y0) continue
                val h = search(frame, b, x0, y0, x1, y1, exclude, b.name)?.copy(builtin = true)
                if (h != null && (best == null || h.score > best.score)) best = h
            }
        }
        return best
    }

    /**
     * Searches a learned template only around the coordinates the user taught.
     * Old templates without a saved point are searched over the whole frame.
     */
    private fun searchLearned(
        frame: GrayFrame,
        tpl: Template,
        lt: LearnedTemplate,
        exclude: Exclude?,
        threshold: Float
    ): Hit? {
        val fx1 = frame.w - tpl.w
        val fy1 = frame.h - tpl.h
        var x0 = 0
        var y0 = 0
        var x1 = fx1
        var y1 = fy1
        if (lt.locX >= 0f && lt.locY >= 0f) {
            val cx = lt.locX * frame.w
            val cy = lt.locY * frame.h
            val r = 0.16f * frame.w
            x0 = (cx - tpl.w * 0.5f - r).toInt()
            x1 = (cx - tpl.w * 0.5f + r).toInt()
            y0 = (cy - tpl.h * 0.5f - r).toInt()
            y1 = (cy - tpl.h * 0.5f + r).toInt()
        }
        // Keep the window inside the frame, without forcing it on screen when it is far away.
        if (x1 < 0 || y1 < 0 || x0 > fx1 || y0 > fy1) return null
        x0 = x0.coerceIn(0, fx1)
        y0 = y0.coerceIn(0, fy1)
        x1 = x1.coerceIn(0, fx1)
        y1 = y1.coerceIn(0, fy1)
        val h = search(frame, tpl, x0, y0, x1, y1, exclude, lt.label) ?: return null
        if (lt.locX >= 0f && lt.locY >= 0f) {
            val tx = lt.locX * frame.w
            val ty = lt.locY * frame.h
            // The user taught the icon at this point. A match far from that point is
            // something else that looks similar, so do not trust it.
            if (hypot(h.cx - tx, h.cy - ty) > 0.05f * frame.w) return null
            // A big learned cut-out can match on its background alone (for example the dark
            // top bar of an ad end card). Check the small part around the taught point.
            if (!coreMatches(frame, tpl, h, tx, ty, threshold)) return null
            return Hit(tx, ty, h.score, h.label, tiny = min(tpl.w, tpl.h) < 16)
        }
        return h.copy(tiny = min(tpl.w, tpl.h) < 16)
    }

    /**
     * Scores only the template area close to the taught point (plus/minus 12 px) against
     * the same spot on screen. The icon must be there; background far from the point is ignored.
     */
    private fun coreMatches(
        frame: GrayFrame,
        tpl: Template,
        h: Hit,
        tx: Float,
        ty: Float,
        threshold: Float
    ): Boolean {
        val ox = h.cx - tpl.w * 0.5f
        val oy = h.cy - tpl.h * 0.5f
        val lx = tx - ox
        val ly = ty - oy
        val r = 12f
        val x0 = max(0, kotlin.math.floor((lx - r).toDouble()).toInt())
        val x1 = min(tpl.w - 1, kotlin.math.ceil((lx + r).toDouble()).toInt())
        val y0 = max(0, kotlin.math.floor((ly - r).toDouble()).toInt())
        val y1 = min(tpl.h - 1, kotlin.math.ceil((ly + r).toDouble()).toInt())
        val cw = x1 - x0 + 1
        val ch = y1 - y0 + 1
        // Small templates are already tight: the normal match is enough.
        if (cw < 16 || ch < 16) return true
        val fx = Math.round(ox + x0)
        val fy = Math.round(oy + y0)
        if (fx < 0 || fy < 0 || fx + cw > frame.w || fy + ch > frame.h) return false
        var sumF = 0f; var sumF2 = 0f; var sumT = 0f; var sumT2 = 0f; var dot = 0f
        var n = 0
        val g = frame.gray
        val t = tpl.values
        val mask = tpl.mask
        for (y in 0 until ch) {
            val fb = (fy + y) * frame.w + fx
            val tb = (y0 + y) * tpl.w + x0
            for (x in 0 until cw) {
                if (!mask[tb + x]) continue
                val f = g[fb + x]
                val v = t[tb + x]
                sumF += f; sumF2 += f * f
                sumT += v; sumT2 += v * v
                dot += f * v
                n++
            }
        }
        // Too few icon pixels in this area to judge: the normal match is enough.
        if (n < 12) return true
        val varF = sumF2 - sumF * sumF / n
        val varT = sumT2 - sumT * sumT / n
        if (varF < 0.0006f * n || varT < 0.0006f * n) return false
        val cov = dot - sumF * sumT / n
        val score = abs(cov) / sqrt(varF * varT)
        return score >= threshold
    }

    /** Coarse search with a step, then a fine search around the two best coarse spots. */
    private fun search(
        frame: GrayFrame,
        tpl: Template,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        exclude: Exclude?,
        label: String
    ): Hit? {
        if (x1 < x0 || y1 < y0) return null
        val stride = max(2, min(tpl.w, tpl.h) / 5)

        var b1 = -1f; var b1x = 0; var b1y = 0
        var b2 = -1f; var b2x = 0; var b2y = 0

        var y = y0
        while (y <= y1) {
            var x = x0
            val cy = y + tpl.h * 0.5f
            while (x <= x1) {
                val cx = x + tpl.w * 0.5f
                if (exclude == null || hypot(cx - exclude.cx, cy - exclude.cy) > exclude.radius) {
                    val s = score(frame, tpl, x, y)
                    if (s > b1) {
                        if (abs(x - b1x) > stride || abs(y - b1y) > stride) {
                            b2 = b1; b2x = b1x; b2y = b1y
                        }
                        b1 = s; b1x = x; b1y = y
                    } else if (s > b2 && (abs(x - b1x) > stride || abs(y - b1y) > stride)) {
                        b2 = s; b2x = x; b2y = y
                    }
                }
                x += stride
            }
            y += stride
        }
        if (b1 < 0f) return null

        var bestScore = -1f
        var bestX = b1x
        var bestY = b1y
        for (c in 0 until 2) {
            val cs = if (c == 0) b1 else b2
            if (cs < 0f) continue
            val px = if (c == 0) b1x else b2x
            val py = if (c == 0) b1y else b2y
            val ry0 = max(y0, py - stride)
            val ry1 = min(y1, py + stride)
            val rx0 = max(x0, px - stride)
            val rx1 = min(x1, px + stride)
            for (yy in ry0..ry1) {
                for (xx in rx0..rx1) {
                    val cx = xx + tpl.w * 0.5f
                    val cy = yy + tpl.h * 0.5f
                    if (exclude != null && hypot(cx - exclude.cx, cy - exclude.cy) <= exclude.radius) continue
                    val s = score(frame, tpl, xx, yy)
                    if (s > bestScore) {
                        bestScore = s
                        bestX = xx
                        bestY = yy
                    }
                }
            }
        }
        if (bestScore < 0f) return null
        return Hit(bestX + tpl.w * 0.5f, bestY + tpl.h * 0.5f, bestScore.coerceAtMost(1f), label)
    }

    /**
     * Absolute normalized cross-correlation of template and window at (x, y), using only
     * the icon pixels of the template. Background pixels are skipped on both sides.
     */
    private fun score(frame: GrayFrame, tpl: Template, x: Int, y: Int): Float {
        val w = tpl.w
        val h = tpl.h
        val g = frame.gray
        val fw = frame.w
        val t = tpl.values
        val mask = tpl.mask
        var sum = 0f
        var sumSq = 0f
        var dot = 0f
        var n = 0
        var ti = 0
        for (r in 0 until h) {
            val base = (y + r) * fw + x
            for (c in 0 until w) {
                if (mask[ti]) {
                    val v = g[base + c]
                    sum += v
                    sumSq += v * v
                    dot += v * t[ti]
                    n++
                }
                ti++
            }
        }
        if (n < 4) return 0f
        val varW = sumSq - sum * sum / n
        if (varW < 0.0006f * n) return 0f
        return abs(dot) / (sqrt(varW) * tpl.norm)
    }
}
