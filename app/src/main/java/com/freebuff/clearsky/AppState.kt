package com.freebuff.clearsky

import android.content.Context
import com.freebuff.clearsky.detect.LearnedStore
import com.freebuff.clearsky.detect.LearnedTemplate
import kotlinx.coroutines.flow.MutableStateFlow

data class LogEntry(val time: Long, val text: String)

/** Shared state between the UI, the overlay service and the accessibility service. */
object AppState {
    private const val PREFS = "clearsky"

    val running = MutableStateFlow(false)
    val ownUiVisible = MutableStateFlow(false)
    val training = MutableStateFlow(false)
    val status = MutableStateFlow("Idle")
    val motion = MutableStateFlow(0f)
    val frames = MutableStateFlow(0)
    val threshold = MutableStateFlow(0.78f)
    val overlayAlpha = MutableStateFlow(0.22f)
    val builtins = MutableStateFlow(true)
    val templates = MutableStateFlow<List<LearnedTemplate>>(emptyList())
    val logs = MutableStateFlow<List<LogEntry>>(emptyList())

    private var initialized = false
    private var store: LearnedStore? = null

    fun init(ctx: Context) {
        if (initialized) return
        initialized = true
        val app = ctx.applicationContext
        store = LearnedStore(app)
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        overlayAlpha.value = p.getFloat("alpha", 0.22f).coerceIn(0.05f, 0.5f)
        threshold.value = p.getFloat("threshold", 0.78f).coerceIn(0.6f, 0.92f)
        builtins.value = p.getBoolean("builtins", true)
        templates.value = store?.loadAll() ?: emptyList()
    }

    fun log(text: String) {
        logs.value = (listOf(LogEntry(System.currentTimeMillis(), text)) + logs.value).take(40)
    }

    fun setAlpha(ctx: Context, v: Float) {
        overlayAlpha.value = v
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat("alpha", v).apply()
    }

    fun setThreshold(ctx: Context, v: Float) {
        threshold.value = v
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat("threshold", v).apply()
    }

    fun setBuiltins(ctx: Context, v: Boolean) {
        builtins.value = v
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("builtins", v).apply()
    }

    fun removeTemplate(id: Long) {
        store?.delete(id)
        templates.value = store?.loadAll() ?: emptyList()
    }

    fun clearTemplates() {
        store?.clear()
        templates.value = emptyList()
    }

    /** Puts every setting back to its default. Learned templates are kept. */
    fun resetToDefault(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("alpha")
            .remove("threshold")
            .remove("builtins")
            .remove("btn_x")
            .remove("btn_y")
            .apply()
        overlayAlpha.value = 0.22f
        threshold.value = 0.78f
        builtins.value = true
        OverlayService.instance?.resetButtonPosition()
    }
}
