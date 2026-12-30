package com.freebuff.clearsky

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.freebuff.clearsky.detect.Builtins
import com.freebuff.clearsky.detect.Detector
import com.freebuff.clearsky.detect.Exclude
import com.freebuff.clearsky.detect.GrayFrame
import com.freebuff.clearsky.detect.Hit
import com.freebuff.clearsky.detect.LearnedStore
import com.freebuff.clearsky.detect.ScreenAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Does all of the watching work:
 *  - shows the light blue full-screen tint and the small floating train button
 *  - captures the screen with MediaProjection
 *  - runs the on-device detector several times per second
 *  - asks the accessibility service to tap a found exit icon
 *  - learns a new exit icon when the user taps one in training mode
 */
class OverlayService : Service() {

    companion object {
        private const val TAG = "ClearSky"
        const val ACTION_START = "com.freebuff.clearsky.action.START"
        const val ACTION_STOP = "com.freebuff.clearsky.action.STOP"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "clearsky_status"
        private const val NOTIF_ID = 7
        const val TINT_R = 0x8A
        const val TINT_G = 0xD4
        const val TINT_B = 0xFF
        private const val ANALYSIS_INTERVAL_MS = 380L
        private const val TRAIN_ALPHA = 0.10f
        private const val BUILTIN_MARGIN = 0.03f

        fun startIntent(ctx: Context, code: Int, data: Intent): Intent =
            Intent(ctx, OverlayService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_CODE, code)
                .putExtra(EXTRA_DATA, data)

        fun stopIntent(ctx: Context): Intent =
            Intent(ctx, OverlayService::class.java).setAction(ACTION_STOP)

        @Volatile
        var instance: OverlayService? = null
    }

    private lateinit var handlerThread: HandlerThread
    private lateinit var handler: Handler
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var wm: WindowManager? = null
    private var tintView: TintView? = null
    private var tintParams: WindowManager.LayoutParams? = null
    private var buttonView: View? = null
    private var buttonParams: WindowManager.LayoutParams? = null
    private var trainButtonSize = 0

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var readerW = 0
    private var readerH = 0
    private var fullBmp: Bitmap? = null
    private var srcPixels = IntArray(0)

    private lateinit var analyzer: ScreenAnalyzer
    private lateinit var detector: Detector
    private lateinit var store: LearnedStore

    @Volatile
    private var running = false

    @Volatile
    private var training = false

    @Volatile
    private var lastFrame: GrayFrame? = null
    private var pending: Hit? = null
    private var lastStrong: Hit? = null
    private var lastClickAt = 0L
    private var lastClickX = -10000f
    private var lastClickY = -10000f
    private var lastWarnAt = 0L
    private var frameCount = 0
    private var lastPkg = ""
    private var lastRedirectAt = 0L

    private val detectRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val start = SystemClock.uptimeMillis()
            try {
                analyzeOnce()
            } catch (t: Throwable) {
                Log.w(TAG, "analyze failed", t)
            }
            if (!running) return
            val elapsed = SystemClock.uptimeMillis() - start
            handler.postDelayed(this, max(80L, ANALYSIS_INTERVAL_MS - elapsed))
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        Log.i(TAG, "service created")
        handlerThread = HandlerThread("clearsky-detect").apply { start() }
        handler = Handler(handlerThread.looper)
        wm = getSystemService(WindowManager::class.java)
        analyzer = ScreenAnalyzer(360, TINT_R, TINT_G, TINT_B)
        detector = Detector(Builtins.build())
        store = LearnedStore(applicationContext)
        createChannel()
        scope.launch {
            AppState.overlayAlpha.collect { applyTintState() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopProtection()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (running) return START_NOT_STICKY
                val code = intent.getIntExtra(EXTRA_CODE, 0)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
                if (data == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                try {
                    Log.i(TAG, "starting foreground")
                    ServiceCompat.startForeground(
                        this, NOTIF_ID, buildNotification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    )
                    Log.i(TAG, "foreground started")
                    startProtection(code, data)
                } catch (t: Throwable) {
                    Log.e(TAG, "could not start protection", t)
                    AppState.log("Could not start: ${t.message ?: "unknown error"}")
                    stopProtection()
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onDestroy() {
        stopProtection()
        scope.cancel()
        handlerThread.quitSafely()
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Moves the floating train button back to its default place. */
    fun resetButtonPosition() {
        main.post {
            val p = buttonParams ?: return@post
            val v = buttonView ?: return@post
            val (sw, sh) = screenSize()
            val size = trainButtonSize
            p.x = sw - size - dp(8)
            p.y = (sh * 0.62f).toInt()
            try { wm?.updateViewLayout(v, p) } catch (_: Exception) { }
        }
    }

    // ---------------------------------------------------------------- startup

    private fun startProtection(code: Int, data: Intent) {
        running = true
        training = false
        AppState.training.value = false
        AppState.running.value = true
        AppState.status.value = "Starting screen capture…"

        addOverlays()

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("No screen capture permission")
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post {
                    if (running) {
                        AppState.log("Screen capture was stopped by the system.")
                        stopProtection()
                        stopSelf()
                    }
                }
            }
        }, handler)

        val (w, h) = screenSize()
        createReader(w, h)
        AppState.log("Protection started. The AI is watching the screen.")
        handler.post(detectRunnable)
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "Protection status", NotificationManager.IMPORTANCE_LOW)
        ch.description = "Shown while ClearSky watches the screen for ad exit buttons."
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val openPi = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 2, stopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("ClearSky is watching")
            .setContentText("Light blue overlay is on. Tap the floating button to train the AI.")
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(R.drawable.ic_stat, "Stop", stopPi)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    // ---------------------------------------------------------------- overlays

    private fun addOverlays() {
        val w = wm ?: return
        val (sw, sh) = screenSize()

        val tv = TintView(this).apply {
            tintAlpha = AppState.overlayAlpha.value
            training = false
            onTrainTap = { x, y -> onTrainTap(x, y) }
        }
        val tp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        tp.gravity = Gravity.TOP or Gravity.START
        tp.fitInsetsTypes = 0
        tp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        tv.tintAlpha = effectiveAlpha()
        w.addView(tv, tp)
        tintView = tv
        tintParams = tp

        trainButtonSize = dp(52)
        val btn = buildButtonView()
        val size = trainButtonSize
        val prefs = getSharedPreferences("clearsky", Context.MODE_PRIVATE)
        val defX = sw - size - dp(8)
        val defY = (sh * 0.62f).toInt()
        val bx = prefs.getInt("btn_x", defX).coerceIn(0, max(0, sw - size))
        val by = prefs.getInt("btn_y", defY).coerceIn(0, max(0, sh - size))
        val bp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        bp.gravity = Gravity.TOP or Gravity.START
        bp.x = bx
        bp.y = by
        bp.fitInsetsTypes = 0
        w.addView(btn, bp)
        buttonView = btn
        buttonParams = bp
    }

    private fun buildButtonView(): View {
        val container = FrameLayout(this)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF1B87C9.toInt())
            setStroke(dp(2), Color.WHITE)
        }
        container.background = bg
        container.elevation = dp(6).toFloat()
        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_target)
        icon.setColorFilter(Color.WHITE)
        val pad = dp(11)
        icon.setPadding(pad, pad, pad, pad)
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        container.addView(icon, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var downRawX = 0f
        var downRawY = 0f
        var moved = false

        container.setOnTouchListener { v, e ->
            val p = buttonParams
            if (p == null) return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = p.x
                    startY = p.y
                    downRawX = e.rawX
                    downRawY = e.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (!moved && hypot(dx, dy) > slop) moved = true
                    if (moved) {
                        val (sw, sh) = screenSize()
                        val size = trainButtonSize
                        p.x = (startX + dx.toInt()).coerceIn(0, max(0, sw - size))
                        p.y = (startY + dy.toInt()).coerceIn(0, max(0, sh - size))
                        try { wm?.updateViewLayout(v, p) } catch (_: Exception) { }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!moved && e.actionMasked == MotionEvent.ACTION_UP) {
                        toggleTraining()
                    } else if (moved) {
                        getSharedPreferences("clearsky", Context.MODE_PRIVATE).edit()
                            .putInt("btn_x", p.x).putInt("btn_y", p.y).apply()
                    }
                    true
                }
                else -> false
            }
        }
        return container
    }

    private fun effectiveAlpha(): Float {
        val base = AppState.overlayAlpha.value
        return if (training) min(base, TRAIN_ALPHA) else base
    }

    private fun applyTintState() {
        val v = tintView ?: return
        val p = tintParams ?: return
        v.tintAlpha = effectiveAlpha()
        v.training = training
        val touchable = training
        val isTouchable = (p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
        if (touchable != isTouchable) {
            p.flags = if (touchable) {
                p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            try { wm?.updateViewLayout(v, p) } catch (_: Exception) { }
        }
        v.invalidate()
    }

    // ---------------------------------------------------------------- training

    private fun toggleTraining() {
        if (!running) return
        training = !training
        AppState.training.value = training
        pending = null
        applyTintState()
        if (training) {
            AppState.log("Training mode: tap the exit icon on the ad.")
        } else {
            AppState.log("Training cancelled.")
        }
    }

    private fun onTrainTap(x: Float, y: Float) {
        if (!training) return
        val frame = lastFrame
        if (frame == null) {
            AppState.log("No screen frame yet. Wait a moment and try again.")
            exitTraining()
            return
        }
        val learned = store.learn(frame, x, y, "Exit icon")
        Log.i(TAG, "learn at (${x.toInt()}, ${y.toInt()}): ${if (learned != null) "ok ${learned.w}x${learned.h} loc=${learned.locX},${learned.locY}" else "nothing found"}")
        if (learned != null) {
            AppState.templates.value = store.loadAll()
            AppState.log("Learned the exit icon at (${x.toInt()}, ${y.toInt()}). The AI will watch that spot. All learned icons are kept.")
            Toast.makeText(this, "Learned! The AI will watch that spot. All learned icons are kept.", Toast.LENGTH_SHORT).show()
        } else {
            AppState.log("Could not learn there. Tap directly on the exit icon.")
            Toast.makeText(this, "No clear icon under your tap. Try again.", Toast.LENGTH_SHORT).show()
        }
        exitTraining()
    }

    private fun exitTraining() {
        training = false
        AppState.training.value = false
        pending = null
        applyTintState()
    }

    // ---------------------------------------------------------------- capture

    private fun screenSize(): Pair<Int, Int> {
        val bounds: Rect = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        return Pair(bounds.width(), bounds.height())
    }

    private fun createReader(w: Int, h: Int) {
        val mp = projection ?: return
        val dpi = resources.configuration.densityDpi
        val old = reader
        val nr = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        reader = nr
        fullBmp = null
        val existing = virtualDisplay
        if (existing == null) {
            virtualDisplay = mp.createVirtualDisplay(
                "ClearSky", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                nr.surface, null, handler
            )
        } else {
            existing.surface = nr.surface
            existing.resize(w, h, dpi)
        }
        readerW = w
        readerH = h
        try { old?.close() } catch (_: Exception) { }
    }

    private fun analyzeOnce() {
        val r = reader ?: return
        val (sw, sh) = screenSize()
        if (sw != readerW || sh != readerH) {
            createReader(sw, sh)
            return
        }
        val image = try { r.acquireLatestImage() } catch (_: Exception) { null }
        val frame: GrayFrame
        if (image == null) {
            // The virtual display sends no frames while the screen is still (for example a
            // static end card). Analyze the last frame again so a seen exit icon can be confirmed.
            frame = lastFrame ?: return
            AppState.motion.value = 0f
        } else {
            try {
                val plane = image.planes[0]
                val buf = plane.buffer
                val rowStride = plane.rowStride
                val pixelStride = plane.pixelStride
                val rowPad = rowStride - pixelStride * readerW
                val pw = readerW + rowPad / pixelStride
                var bmp = fullBmp
                if (bmp == null || bmp.width != pw || bmp.height != readerH) {
                    bmp = Bitmap.createBitmap(pw, readerH, Bitmap.Config.ARGB_8888)
                    fullBmp = bmp
                }
                buf.rewind()
                bmp.copyPixelsFromBuffer(buf)
                val need = pw * readerH
                if (srcPixels.size != need) srcPixels = IntArray(need)
                bmp.getPixels(srcPixels, 0, pw, 0, 0, pw, readerH)
                frame = analyzer.buildFrame(srcPixels, pw, readerW, readerH, effectiveAlpha())
            } finally {
                image.close()
            }
            lastFrame = frame
            frameCount++
            AppState.frames.value = frameCount
            AppState.motion.value = frame.motion
        }
        checkRedirect()
        val threshold = AppState.threshold.value

        if (training) {
            pending = null
            updateStatus(frame, null, threshold)
            return
        }

        val hit = detector.findBest(frame, AppState.templates.value, AppState.builtins.value, threshold, buildExclude(frame))
        // A learned icon needs the user's confidence level. Built-in shapes are guesses,
        // so they need a small extra margin to reduce wrong taps. The tight "Skip ▶|"
        // pill sits over bright moving video, so its score runs lower: no extra margin.
        val skipWord = hit != null && hit.label.startsWith("word:Skip tight")
        val needed = threshold + if (hit != null && hit.builtin && !skipWord) BUILTIN_MARGIN else 0f
        val ex = buildExclude(frame)
        val hb = if (AppState.builtins.value) detector.bestBuiltin(frame, ex) else null
        val ht = if (AppState.builtins.value) detector.bestBuiltin(frame, ex, "word:Skip tight") else null
        val hr = if (AppState.builtins.value) detector.bestBuiltin(frame, ex, "skip") else null
        Log.d(TAG, "frame=$frameCount motion=${"%.3f".format(frame.motion)} best=${hit?.label} score=${hit?.score?.let { "%.3f".format(it) }} at=${hit?.cx?.toInt()},${hit?.cy?.toInt()} pending=${pending != null} builtin=${hb?.label} score=${hb?.score?.let { "%.3f".format(it) }} at=${hb?.cx?.toInt()},${hb?.cy?.toInt()} tight=${ht?.label} score=${ht?.score?.let { "%.3f".format(it) }} at=${ht?.cx?.toInt()},${ht?.cy?.toInt()} round=${hr?.label} score=${hr?.score?.let { "%.3f".format(it) }} at=${hr?.cx?.toInt()},${hr?.cy?.toInt()}")
        updateStatus(frame, hit, needed)

        // Never tap on ClearSky's own screen (it shows learned icons and words like "Skip").
        if (AppState.ownUiVisible.value) {
            pending = null
            lastStrong = null
            return
        }

        if (hit != null && hit.score >= needed) {
            val p = pending
            if (p != null && sameTarget(p, hit, frame.w)) {
                // The icon appeared and was seen again at the same spot: tap it.
                tryClick(hit, frame)
            } else {
                // Wait for a new icon to appear. A spot that already matched on the last
                // frame is not new, so the AI does not tap it again and again.
                val alreadySeen = lastStrong != null && sameTarget(lastStrong!!, hit, frame.w)
                pending = if (alreadySeen) null else hit
            }
            lastStrong = hit
        } else {
            pending = null
            lastStrong = null
        }
    }

    /**
     * Watches the app on screen. When an ad sends the user to a store or a browser page,
     * press Back so the ad (or game) comes back to the front.
     */
    private fun checkRedirect() {
        if (!running || training) return
        if (AdAccessibilityService.instance == null) return
        val pkg = AdAccessibilityService.foregroundPackage
        if (pkg.isEmpty() || pkg == lastPkg) return
        lastPkg = pkg
        if (pkg == packageName) return
        if (!isRedirectPackage(pkg)) return
        val now = SystemClock.uptimeMillis()
        if (now - lastRedirectAt < 1500L) return
        if (AppState.ownUiVisible.value) return
        val svc = AdAccessibilityService.instance ?: return
        if (svc.goBack()) {
            lastRedirectAt = now
            val msg = "Redirect to $pkg. Bringing the ad back."
            AppState.log(msg)
            Log.i(TAG, msg)
        }
    }

    private fun isRedirectPackage(pkg: String): Boolean {
        if (pkg == "com.android.vending") return true
        val browsers = listOf(
            "com.android.chrome", "com.chrome", "chrome", "browser", "firefox",
            "opera", "brave", "edge", "duckduckgo", "sbrowser"
        )
        val lower = pkg.lowercase()
        return browsers.any { lower.contains(it) }
    }

    /** True when both hits point to the same exit icon at the same place. */
    private fun sameTarget(a: Hit, b: Hit, frameW: Int): Boolean {
        // Skip icons are semi-transparent over moving video, so two frames of the same icon
        // can match different skip templates. Accept any skip template at the same spot.
        val sameIcon = a.label == b.label || (isSkipLabel(a.label) && isSkipLabel(b.label))
        return sameIcon && hypot(a.cx - b.cx, a.cy - b.cy) <= 0.045f * frameW
    }

    private fun buildExclude(frame: GrayFrame): Exclude? {
        val p = buttonParams ?: return null
        val size = trainButtonSize
        if (size <= 0) return null
        val s = frame.scale
        return Exclude((p.x + size / 2f) * s, (p.y + size / 2f) * s, (size / 2f + 12f) * s)
    }

    private fun updateStatus(frame: GrayFrame, hit: Hit?, threshold: Float) {
        if (!running) return
        val pct = (frame.motion * 100f).roundToInt()
        val activity = if (frame.motion >= 0.012f) "video motion $pct%" else "screen mostly still"
        val s = when {
            training -> "Training: tap the exit icon on the ad"
            AppState.ownUiVisible.value -> "Watching ($activity). Paused on the ClearSky screen."
            AdAccessibilityService.instance == null -> "Watching ($activity). Auto-tap is off: turn on the accessibility service."
            hit != null && hit.score >= threshold -> "Exit icon seen (${(hit.score * 100f).roundToInt()}%). Confirming…"
            else -> "Watching ($activity)"
        }
        if (AppState.status.value != s) AppState.status.value = s
    }

    private fun tryClick(hit: Hit, frame: GrayFrame) {
        val now = SystemClock.uptimeMillis()
        val sx = hit.cx / frame.scale
        val sy = hit.cy / frame.scale
        val density = resources.displayMetrics.density
        if (now - lastClickAt < 1500L) return
        if (now - lastClickAt < 6000L && hypot(sx - lastClickX, sy - lastClickY) < 48f * density) return
        pending = null
        val svc = AdAccessibilityService.instance
        if (svc == null) {
            if (now - lastWarnAt > 8000L) {
                lastWarnAt = now
                val msg = "Auto-tap is off. Turn on the ClearSky accessibility service."
                AppState.log(msg)
                Log.i(TAG, msg)
            }
            return
        }
        if (svc.tap(sx, sy)) {
            lastClickAt = now
            lastClickX = sx
            lastClickY = sy
            val msg = "Tapped ${friendlyLabel(hit)} at (${sx.toInt()}, ${sy.toInt()}) · match ${(hit.score * 100f).roundToInt()}%"
            AppState.log(msg)
            Log.i(TAG, msg)
        } else if (now - lastWarnAt > 8000L) {
            lastWarnAt = now
            val msg = "The tap request was rejected by the system."
            AppState.log(msg)
            Log.i(TAG, msg)
        }
    }

    private fun isSkipLabel(label: String): Boolean =
        label.startsWith("skip") || label.startsWith("word:Skip")

    private fun friendlyLabel(hit: Hit): String {
        if (!hit.builtin) return hit.label
        val name = hit.label.substringAfter(':', hit.label)
        return if (hit.label.startsWith("x:")) "X button" else "\"${name.substringBefore('@')}\" button"
    }

    // ---------------------------------------------------------------- cleanup

    private fun stopProtection() {
        if (!running) return
        running = false
        training = false
        AppState.training.value = false
        handler.removeCallbacksAndMessages(null)

        tintView?.let { v -> try { wm?.removeView(v) } catch (_: Exception) { } }
        buttonView?.let { v -> try { wm?.removeView(v) } catch (_: Exception) { } }
        tintView = null
        buttonView = null
        tintParams = null
        buttonParams = null

        try { reader?.close() } catch (_: Exception) { }
        reader = null
        try { virtualDisplay?.release() } catch (_: Exception) { }
        virtualDisplay = null

        val mp = projection
        projection = null
        try { mp?.stop() } catch (_: Exception) { }

        fullBmp = null
        lastFrame = null
        pending = null
        lastStrong = null
        readerW = 0
        readerH = 0

        AppState.running.value = false
        AppState.status.value = "Idle"
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        AppState.log("Protection stopped.")
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
}
