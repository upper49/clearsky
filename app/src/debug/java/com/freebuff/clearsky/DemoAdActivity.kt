package com.freebuff.clearsky

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.random.Random

/**
 * Debug-only fake video ad used to test the detector on a real device.
 * mode=learn (default): the exit button is a red "LEAVE AD" badge (needs training).
 * mode=builtin: the exit button is a white X glyph (found without training).
 */
class DemoAdActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.rgb(20, 27, 48))

        val title = TextView(this).apply {
            text = "FAKE VIDEO AD\n(debug demo)"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        root.addView(title, FrameLayout.LayoutParams(-1, -1))

        val rnd = Random(System.currentTimeMillis())
        val blobs = ArrayList<TextView>()
        for (i in 0 until 6) {
            val v = TextView(this).apply {
                text = "\u25CF"
                textSize = rnd.nextInt(40, 110).toFloat()
                setTextColor(Color.rgb(rnd.nextInt(60, 255), rnd.nextInt(60, 255), rnd.nextInt(60, 255)))
            }
            root.addView(v)
            blobs.add(v)
        }

        val mode = intent.getStringExtra("mode") ?: "learn"
        val exit = if (mode == "builtin") {
            TextView(this).apply {
                text = "\u2715"
                textSize = 30f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.rgb(30, 30, 36))
                }
                setOnClickListener { onExit() }
            }
        } else {
            TextView(this).apply {
                text = "LEAVE AD"
                textSize = 18f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setBackgroundColor(Color.rgb(214, 48, 49))
                setPadding(30, 18, 30, 18)
                setOnClickListener { onExit() }
            }
        }
        val dm = resources.displayMetrics
        val size = (64 * dm.density).toInt()
        val lp = FrameLayout.LayoutParams(
            if (mode == "builtin") size else -2,
            if (mode == "builtin") size else -2,
            Gravity.TOP or Gravity.END
        ).apply {
            topMargin = (72 * dm.density).toInt()
            rightMargin = (16 * dm.density).toInt()
        }
        root.addView(exit, lp)
        setContentView(root)

        val h = Handler(Looper.getMainLooper())
        val w = dm.widthPixels
        val ht = dm.heightPixels
        val run = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                for (i in blobs.indices) {
                    val b = blobs[i]
                    b.x = ((now / (14 + i * 3) + i * 197) % w).toFloat()
                    b.y = ((now / (11 + i * 4) + i * 311) % (ht * 0.7f)).toFloat() + ht * 0.15f
                }
                h.postDelayed(this, 33)
            }
        }
        h.post(run)
        Log.i("ClearSkyDemo", "DEMO_AD_SHOWN mode=$mode")
    }

    private fun onExit() {
        Log.i("ClearSkyDemo", "DEMO_AD_CLOSED_BY_TAP")
        finish()
    }
}
