package com.freebuff.clearsky.detect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Teaches the detector from one human tap. The screen area around the tap is
 * cut out, trimmed to the icon that stands out from its background, and saved
 * as a template. The detector later looks for that pattern again.
 */
class LearnedStore(context: Context) {

    private val dir = File(context.filesDir, "templates").apply { mkdirs() }

    fun loadAll(): List<LearnedTemplate> {
        val files = dir.listFiles()?.filter { it.name.endsWith(".gray") } ?: return emptyList()
        val out = ArrayList<LearnedTemplate>()
        for (f in files) {
            val parts = f.nameWithoutExtension.split("_")
            if (parts.size != 3) continue
            val id = parts[0].toLongOrNull() ?: continue
            val w = parts[1].toIntOrNull() ?: continue
            val h = parts[2].toIntOrNull() ?: continue
            val bytes = try { f.readBytes() } catch (_: Exception) { continue }
            if (bytes.size != w * h || w < 4 || h < 4) continue
            val raw = FloatArray(w * h) { (bytes[it].toInt() and 0xFF) / 255f }
            val preview = try { android.graphics.BitmapFactory.decodeFile(File(dir, "$id.png").absolutePath) } catch (_: Exception) { null }
            val loc = try { File(dir, "$id.loc").readText().trim().split(" ").map { it.toFloat() } } catch (_: Exception) { null }
            val locX = if (loc != null && loc.size == 2) loc[0] else -1f
            val locY = if (loc != null && loc.size == 2) loc[1] else -1f
            out += LearnedTemplate(id, "Exit icon", id, w, h, makeTemplate("learned:$id", w, h, raw, true), preview, locX, locY)
        }
        out.sortBy { it.id }
        return out
    }

    /**
     * Cuts a template around a screen tap. Returns null when the tap is not on a clear icon.
     * All old learned templates are kept. The new one is added with its own tap point.
     */
    fun learn(frame: GrayFrame, tapScreenX: Float, tapScreenY: Float, label: String): LearnedTemplate? {
        val fw = frame.w
        val fh = frame.h
        val g = frame.gray
        val cx = (tapScreenX * frame.scale).roundToInt()
        val cy = (tapScreenY * frame.scale).roundToInt()

        // Look in a small window around the tap only, so the cut holds the icon and almost
        // no background (big crops match on other screens and cause wrong taps).
        val box = trim(g, fw, fh, cx, cy, 20) ?: return null

        val w = box.ax1 - box.ax0 + 1
        val h = box.ay1 - box.ay0 + 1
        val raw = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                raw[y * w + x] = g[(box.ay0 + y) * fw + (box.ax0 + x)]
            }
        }

        val id = System.currentTimeMillis()
        val locX = cx.toFloat() / fw
        val locY = cy.toFloat() / fh
        try {
            File(dir, "${id}_${w}_${h}.gray").writeBytes(ByteArray(w * h) { (raw[it].coerceIn(0f, 1f) * 255f).roundToInt().toByte() })
            val prev = previewBitmap(raw, w, h)
            File(dir, "$id.png").outputStream().use { prev.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(dir, "$id.loc").writeText("$locX $locY")
            return LearnedTemplate(id, label, id, w, h, makeTemplate("learned:$id", w, h, raw, true), prev, locX, locY)
        } catch (_: Exception) {
            return null
        }
    }

    private class Box(val ax0: Int, val ax1: Int, val ay0: Int, val ay1: Int)

    /** Finds the icon inside a window of half-size [half] around (cx, cy) and returns its padded box. */
    private fun trim(g: FloatArray, fw: Int, fh: Int, cx: Int, cy: Int, half: Int): Box? {
        val x0 = (cx - half).coerceAtLeast(0)
        val x1 = (cx + half).coerceAtMost(fw - 1)
        val y0 = (cy - half).coerceAtLeast(0)
        val y1 = (cy + half).coerceAtMost(fh - 1)
        if (x1 - x0 < 10 || y1 - y0 < 10) return null

        // Background color = median of a ring 10..14 px around the tap. The ring is close
        // to the icon, so far-away bright or dark scene parts do not skew it.
        val r0 = half / 2
        val r1 = r0 + 4
        val ring = ArrayList<Float>()
        for (dy in -r1..r1) {
            for (dx in -r1..r1) {
                val d2 = dx * dx + dy * dy
                if (d2 < r0 * r0 || d2 > r1 * r1) continue
                val x = cx + dx
                val y = cy + dy
                if (x in 0 until fw && y in 0 until fh) ring.add(g[y * fw + x])
            }
        }
        if (ring.size < 12) return null
        ring.sort()
        val bg = ring[ring.size / 2]

        // Bounding box of everything close to the tap that clearly differs from that background.
        var bx0 = Int.MAX_VALUE
        var bx1 = -1
        var by0 = Int.MAX_VALUE
        var by1 = -1
        for (y in y0..y1) {
            for (x in x0..x1) {
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy > half * half) continue
                if (abs(g[y * fw + x] - bg) > 0.16f) {
                    if (x < bx0) bx0 = x
                    if (x > bx1) bx1 = x
                    if (y < by0) by0 = y
                    if (y > by1) by1 = y
                }
            }
        }
        if (bx1 < 0) return null
        if (bx1 - bx0 + 1 < 5 || by1 - by0 + 1 < 5) return null

        val ax0 = (bx0 - 2).coerceAtLeast(0)
        val ax1 = (bx1 + 2).coerceAtMost(fw - 1)
        val ay0 = (by0 - 2).coerceAtLeast(0)
        val ay1 = (by1 + 2).coerceAtMost(fh - 1)
        if (ax1 - ax0 + 1 < 6 || ay1 - ay0 + 1 < 6) return null
        return Box(ax0, ax1, ay0, ay1)
    }

    fun delete(id: Long) {
        dir.listFiles()?.filter {
            it.name.startsWith("${id}_") || it.name == "$id.png" || it.name == "$id.loc"
        }?.forEach { it.delete() }
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun previewBitmap(raw: FloatArray, w: Int, h: Int): Bitmap {
        val s = max(1, 96 / max(w, h))
        val pw = w * s
        val ph = h * s
        val px = IntArray(pw * ph)
        for (y in 0 until ph) {
            for (x in 0 until pw) {
                val v = (raw[(y / s) * w + (x / s)].coerceIn(0f, 1f) * 255f).roundToInt()
                px[y * pw + x] = Color.rgb(v, v, v)
            }
        }
        return Bitmap.createBitmap(px, pw, ph, Bitmap.Config.ARGB_8888)
    }
}
