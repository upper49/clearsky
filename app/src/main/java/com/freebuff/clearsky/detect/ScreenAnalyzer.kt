package com.freebuff.clearsky.detect

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns captured screen pixels into a small gray frame.
 *
 * Each analysis pixel is the average of the full-resolution block under it
 * (area averaging). This keeps small icons sharp; a bilinear shrink would skip
 * pixels and blur thin strokes such as the bars of a skip icon.
 *
 * The light blue tint from our own overlay is removed mathematically, so the
 * detector sees the ad as it is under the tint.
 */
class ScreenAnalyzer(
    private val analysisWidth: Int = 360,
    private val tintR: Int = 0x8A,
    private val tintG: Int = 0xD4,
    private val tintB: Int = 0xFF
) {
    private var prev: GrayFrame? = null

    /**
     * @param pixels full-resolution ARGB pixels of the captured image
     * @param stride row stride of [pixels] in pixels (may be larger than [srcW])
     * @param srcW visible width of the captured image
     * @param srcH visible height of the captured image
     */
    fun buildFrame(pixels: IntArray, stride: Int, srcW: Int, srcH: Int, tintAlpha: Float): GrayFrame {
        val w = analysisWidth
        val h = max(1, (srcH.toFloat() * w / srcW).roundToInt())

        // observed = (1 - a) * real + a * tint   ->   real = (observed - a * tint) / (1 - a)
        // The tint removal is linear, so it is done once on each block average.
        val a = tintAlpha.coerceIn(0f, 0.7f)
        val inv = 1f / (1f - a)
        val ar = a * tintR
        val ag = a * tintG
        val ab = a * tintB

        val gray = FloatArray(w * h)
        for (ay in 0 until h) {
            val sy0 = (ay.toLong() * srcH / h).toInt()
            val sy1 = max(sy0 + 1, ((ay + 1).toLong() * srcH / h).toInt()).coerceAtMost(srcH)
            for (ax in 0 until w) {
                val sx0 = (ax.toLong() * srcW / w).toInt()
                val sx1 = max(sx0 + 1, ((ax + 1).toLong() * srcW / w).toInt()).coerceAtMost(srcW)
                var sr = 0
                var sg = 0
                var sb = 0
                var n = 0
                for (sy in sy0 until sy1) {
                    var idx = sy * stride + sx0
                    for (sx in sx0 until sx1) {
                        val p = pixels[idx++]
                        sr += (p shr 16) and 0xFF
                        sg += (p shr 8) and 0xFF
                        sb += p and 0xFF
                        n++
                    }
                }
                val invN = 1f / n
                val r = (sr * invN - ar) * inv
                val g = (sg * invN - ag) * inv
                val b = (sb * invN - ab) * inv
                val luma = (0.299f * r + 0.587f * g + 0.114f * b) * (1f / 255f)
                gray[ay * w + ax] = luma.coerceIn(0f, 1f)
            }
        }

        val frame = GrayFrame(w, h, gray, w.toFloat() / srcW)
        val p = prev
        if (p != null && p.w == w && p.h == h) {
            var d = 0f
            var n = 0
            var i = 0
            while (i < gray.size) {
                d += abs(gray[i] - p.gray[i])
                n++
                i += 5
            }
            frame.motion = (d / n).coerceIn(0f, 1f)
        }
        prev = frame
        return frame
    }
}
