package com.lsfg.android.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.lsfg.android.prefs.CaptureSource
import com.lsfg.android.prefs.LsfgPreferences

/**
 * Reads the engine's counters once a second during a session, for the summary afterwards and the
 * low fps notice. Works with the FPS counter off. Main thread only.
 */
class SessionMonitor(
    private val ctx: Context,
    private val targetPackage: String?,
    /** False while the numbers mean something else, such as during a settings search. */
    private val counts: () -> Boolean,
    private val onLowFps: (Int) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val stats = SessionStats()
    private val low = LowFpsDetector()
    private val startedAt = System.currentTimeMillis()
    private val startedMs = SystemClock.elapsedRealtime()
    private var lastMs = 0L
    private var lastUnique = 0L
    private var lastPosted = 0L
    private var noticeShown = false
    private var ticks = 0

    val lowFps: Int get() = low.lowFps

    private val tick = object : Runnable {
        override fun run() {
            runCatching { sample() }.onFailure { LsfgLog.w("SessionMonitor", "sample failed", it) }
            handler.postDelayed(this, 1000)
        }
    }

    fun start() {
        handler.postDelayed(tick, 1000)
    }

    fun stop() {
        handler.removeCallbacks(tick)
        save()
    }

    private fun sample() {
        val now = SystemClock.elapsedRealtime()
        val unique = NativeBridge.getUniqueCaptureCount()
        val posted = NativeBridge.getPostedFrameCount()
        val seconds = (now - lastMs) / 1000.0
        // The counters start over when the engine restarts.
        val usable = lastMs > 0 && unique >= lastUnique && posted >= lastPosted && seconds > 0
        val real = (unique - lastUnique) / seconds
        val total = (posted - lastPosted) / seconds
        lastMs = now
        lastUnique = unique
        lastPosted = posted
        if (!usable || !counts()) return
        stats.add(real, total, NativeBridge.getAverageLatencyMs(), NativeBridge.getWorkMs(), NativeBridge.getSourceMs())
        if (now - startedMs > SETTLE_MS) low.add(real)
        if (low.lowFps > 0 && !noticeShown) {
            noticeShown = true
            if (LsfgPreferences(ctx).lowFpsNotice()) onLowFps(low.lowFps)
        }
        // Saved along the way, so a crash doesn't lose it.
        if (++ticks % 30 == 0) save()
    }

    private fun save() {
        if (stats.activeSeconds < MIN_SECONDS) return
        val cfg = LsfgPreferences(ctx).load()
        val model = when (runCatching { NativeBridge.getActiveModel() }.getOrDefault(0)) {
            40 -> "LSFG 4"
            31 -> "3.1"
            32 -> "3.1 Fast"
            else -> if (cfg.lsfg4Enabled) "LSFG 4" else if (cfg.performanceMode) "3.1 Fast" else "3.1"
        }
        val rate = if (cfg.adaptiveEnabled && model == "LSFG 4") "Adaptive ${cfg.adaptiveTargetFps} fps" else "${cfg.multiplier}×"
        val capture = when (cfg.captureSource) {
            CaptureSource.SHIZUKU -> "Shizuku"
            CaptureSource.ROOT -> "Root"
            else -> "Standard"
        }
        SessionSummary(
            startedAt = startedAt,
            game = targetPackage?.let { appName(ctx, it) },
            seconds = ((SystemClock.elapsedRealtime() - startedMs) / 1000).toInt(),
            realFps = stats.realFps,
            totalFps = stats.totalFps,
            latencyMs = stats.latencyMs,
            slowPercent = stats.slowPercent,
            settings = "$model, $rate, Motion detail ${"%.2f".format(java.util.Locale.US, cfg.flowScale)}, $capture capture",
            touchMode = cfg.touchMode,
            model = model,
        ).save(ctx)
    }

    companion object {
        private const val SETTLE_MS = 20_000L
        private const val MIN_SECONDS = 30

        fun appName(ctx: Context, pkg: String): String = runCatching {
            ctx.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
        }.getOrDefault(pkg)
    }
}
