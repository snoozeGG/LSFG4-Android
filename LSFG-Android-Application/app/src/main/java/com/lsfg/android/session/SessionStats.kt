package com.lsfg.android.session

import android.content.Context
import org.json.JSONObject
import kotlin.math.roundToInt

/** Averages over one session. Seconds in which the picture hardly changed are left out. */
class SessionStats {
    var activeSeconds = 0
        private set
    private var real = 0.0
    private var total = 0.0
    private var latency = 0.0
    private var slow = 0

    fun add(realFps: Double, totalFps: Double, latencyMs: Double, workMs: Double, sourceMs: Double) {
        if (realFps < MOVING_FPS) return
        activeSeconds++
        real += realFps
        total += totalFps
        latency += latencyMs
        if (sourceMs > 0 && workMs > sourceMs * 1.1) slow++
    }

    val realFps get() = average(real)
    val totalFps get() = average(total)
    val latencyMs get() = average(latency)
    val slowPercent get() = if (activeSeconds == 0) 0 else (100.0 * slow / activeSeconds).roundToInt()

    private fun average(sum: Double) = if (activeSeconds == 0) 0 else (sum / activeSeconds).roundToInt()

    companion object {
        /** Below this the picture is a menu or a pause, and says nothing about the game's speed. */
        const val MOVING_FPS = 8.0
    }
}

/**
 * Tells when a game itself runs slowly, which frame generation can't change. Fed once a second.
 * Still pictures are ignored, and so are short drops.
 */
class LowFpsDetector {
    private val recent = ArrayDeque<Double>()

    /** The game's average fps over the last seconds while it is low, or 0. */
    var lowFps = 0
        private set

    fun add(realFps: Double) {
        if (realFps < SessionStats.MOVING_FPS) return
        recent.addLast(realFps)
        if (recent.size > WINDOW) recent.removeFirst()
        lowFps = if (recent.count { it < LIMIT } >= NEEDED) recent.average().roundToInt() else 0
    }

    companion object {
        const val LIMIT = 25.0
        private const val WINDOW = 20
        private const val NEEDED = 15
    }
}

/** What the Play tab and the bug report show about the last session. Kept on the phone only. */
data class SessionSummary(
    val startedAt: Long,
    val game: String?,
    val seconds: Int,
    val realFps: Int,
    val totalFps: Int,
    val latencyMs: Int,
    val slowPercent: Int,
    val settings: String,
    val touchMode: Boolean,
    val model: String,
) {
    fun save(ctx: Context) {
        val o = JSONObject()
            .put("start", startedAt).put("game", game).put("seconds", seconds)
            .put("real", realFps).put("total", totalFps).put("latency", latencyMs).put("slow", slowPercent)
            .put("settings", settings).put("touch", touchMode).put("model", model)
        store(ctx).edit().putString(KEY, o.toString()).apply()
    }

    companion object {
        private const val KEY = "last_session"
        private const val KEY_HIDDEN = "last_session_hidden"

        private fun store(ctx: Context) = ctx.applicationContext.getSharedPreferences("lsfg_session", Context.MODE_PRIVATE)

        fun load(ctx: Context): SessionSummary? = runCatching {
            val o = JSONObject(store(ctx).getString(KEY, null) ?: return null)
            SessionSummary(
                startedAt = o.getLong("start"),
                game = o.optString("game").ifEmpty { null },
                seconds = o.getInt("seconds"),
                realFps = o.getInt("real"),
                totalFps = o.getInt("total"),
                latencyMs = o.getInt("latency"),
                slowPercent = o.getInt("slow"),
                settings = o.getString("settings"),
                touchMode = o.getBoolean("touch"),
                model = o.getString("model"),
            )
        }.getOrNull()

        fun isHidden(ctx: Context, s: SessionSummary) = store(ctx).getLong(KEY_HIDDEN, 0L) == s.startedAt
        fun hide(ctx: Context, s: SessionSummary) = store(ctx).edit().putLong(KEY_HIDDEN, s.startedAt).apply()
    }
}
