package com.freebuff.clearsky

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Full-screen light blue tint. When training is on, it accepts one tap and
 * reports the point that the user picked.
 */
class TintView(context: Context) : View(context) {
    var tintAlpha = 0.22f
    var training = false
    var onTrainTap: ((Float, Float) -> Unit)? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onDraw(canvas: Canvas) {
        fill.color = Color.argb(
            (tintAlpha * 255f).roundToInt().coerceIn(0, 255),
            OverlayService.TINT_R, OverlayService.TINT_G, OverlayService.TINT_B
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        if (!training) return

        val dm = resources.displayMetrics
        val w = width.toFloat()
        val h = height.toFloat()
        border.strokeWidth = 5f * dm.density
        border.color = 0xFF1B87C9.toInt()
        canvas.drawRect(border.strokeWidth / 2f, border.strokeWidth / 2f, w - border.strokeWidth / 2f, h - border.strokeWidth / 2f, border)

        val boxW = w * 0.92f
        val boxH = 86f * dm.density
        val cx = w / 2f
        val cy = h - 84f * dm.density
        panel.color = 0xE6155E8C.toInt()
        val box = RectF(cx - boxW / 2f, cy - boxH / 2f, cx + boxW / 2f, cy + boxH / 2f)
        canvas.drawRoundRect(box, 22f * dm.density, 22f * dm.density, panel)

        text.textSize = 17f * dm.scaledDensity
        canvas.drawText(context.getString(R.string.train_hint_1), cx, cy - 6f * dm.density, text)
        text.textSize = 13f * dm.scaledDensity
        canvas.drawText(context.getString(R.string.train_hint_2), cx, cy + 22f * dm.density, text)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!training) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (hypot(event.x - downX, event.y - downY) <= slop * 2) {
                    onTrainTap?.invoke(event.x, event.y)
                }
                return true
            }
        }
        return true
    }
}
