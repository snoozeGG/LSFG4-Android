package com.lsfg.android.session

import android.content.Context
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Choreographer
import android.view.WindowManager
import com.lsfg.android.prefs.LsfgPreferences
import com.lsfg.android.shizuku.IShizukuCaptureService
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Keeps the screen at its highest refresh rate during a session, with Shizuku or root, so that
 * playing with a controller gets the same rate as playing with touch. Only when the user turned it
 * on. It watches the real rate, and stops and undoes everything when the phone doesn't follow.
 */
object KeepScreenRate {
    private const val TAG = "KeepScreenRate"
    private const val CHECK_MS = 2000L
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "lsfg-screen-rate").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val token = Binder()

    @Volatile private var service: IShizukuCaptureService? = null
    @Volatile private var watch: RateWatch? = null
    @Volatile private var failed = false
    @Volatile private var works = false
    @Volatile private var measuredHz = 0f

    /** The highest rate this screen has at its current resolution. */
    @Suppress("DEPRECATION")
    fun highestHz(ctx: Context): Int = runCatching {
        val d = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
        val now = d.mode
        d.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .maxOf { it.refreshRate }.roundToInt()
    }.getOrDefault(60)

    fun available(ctx: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && highestHz(ctx) > 60

    fun attach(ctx: Context, s: IShizukuCaptureService?) {
        service = s
        failed = false
        if (s == null) stopWatching()
        update(ctx)
    }

    /** The user moved the switch: a new try. */
    fun onSwitched(ctx: Context) {
        failed = false
        update(ctx)
    }

    /** Raises or restores the rate to match the settings. Cheap when nothing changed. */
    fun update(ctx: Context) {
        val app = ctx.applicationContext
        worker.execute { runCatching { apply(app) }.onFailure { LsfgLog.w(TAG, "screen rate", it) } }
    }

    private fun apply(ctx: Context) {
        val prefs = LsfgPreferences(ctx)
        val wanted = prefs.keepScreenRate() && LsfgForegroundService.isRunning && !failed
        val s = service
        if (s == null) {
            if (wanted || prefs.screenRateToRestore() != null) SolidTouch.connector?.invoke()
            return
        }
        if (wanted && watch == null) {
            val hz = highestHz(ctx).toFloat()
            if (hz <= 60f) return
            // Stored first, so that the phone's own values are never lost.
            val before = prefs.screenRateToRestore() ?: s.readScreenRate(hz)
            prefs.setScreenRateToRestore(before)
            val kept = s.raiseScreenRate(token, 1, before)
            LsfgLog.i(TAG, "asked for $hz Hz, before: $before, kept=$kept")
            works = false
            watch = RateWatch(hz, 3)
            main.removeCallbacksAndMessages(null)
            main.postDelayed({ check(ctx) }, CHECK_MS)
        } else if (!wanted) {
            stopWatching()
            restore(prefs, s)
        }
    }

    private fun check(ctx: Context) {
        val w = watch ?: return
        measure { hz ->
            if (watch !== w) return@measure
            measuredHz = hz
            when (w.onRate(hz)) {
                // After it worked, this only comes back when the screen has slowed down again.
                RateWatch.Verdict.WAIT -> if (hz > 0f) works = false
                RateWatch.Verdict.WORKS -> {
                    if (!works) LsfgLog.i(TAG, "works at step ${w.step}: ${hz.roundToInt()} Hz")
                    works = true
                }
                RateWatch.Verdict.NEXT_STEP -> {
                    works = false
                    LsfgLog.i(TAG, "still ${hz.roundToInt()} Hz, trying step ${w.step}")
                    worker.execute {
                        runCatching {
                            val before = LsfgPreferences(ctx).screenRateToRestore()
                            if (before != null && watch === w) service?.raiseScreenRate(token, w.step, before)
                        }.onFailure { LsfgLog.w(TAG, "step ${w.step}", it) }
                    }
                }
                RateWatch.Verdict.GIVE_UP -> {
                    LsfgLog.w(TAG, "the phone stays at ${hz.roundToInt()} Hz")
                    failed = true
                    update(ctx)
                }
            }
            main.postDelayed({ check(ctx) }, CHECK_MS)
        }
    }

    /** The screen's refresh rate right now, from the time between a few of its refreshes. */
    private fun measure(done: (Float) -> Unit) {
        val times = ArrayList<Long>()
        val c = Choreographer.getInstance()
        c.postFrameCallback(object : Choreographer.FrameCallback {
            override fun doFrame(t: Long) {
                times += t
                if (times.size < 13) { c.postFrameCallback(this); return }
                val gap = times.zipWithNext { a, b -> b - a }.sorted()[6]
                done(if (gap > 0) 1e9f / gap else 0f)
            }
        })
    }

    private fun stopWatching() {
        watch = null
        works = false
        measuredHz = 0f
    }

    private fun restore(prefs: LsfgPreferences, s: IShizukuCaptureService) {
        val before = prefs.screenRateToRestore() ?: return
        if (s.restoreScreenRate(before)) {
            prefs.setScreenRateToRestore(null)
            LsfgLog.i(TAG, "screen rate restored")
        } else {
            LsfgLog.w(TAG, "screen rate could not be restored; will try again next session")
        }
    }

    /** Before the service goes away: put the system settings back. */
    fun detach(ctx: Context) {
        val s = service ?: return
        val done = worker.submit {
            stopWatching()
            runCatching { restore(LsfgPreferences(ctx.applicationContext), s) }
                .onFailure { LsfgLog.w(TAG, "restore failed", it) }
            service = null
        }
        runCatching { done.get(3, java.util.concurrent.TimeUnit.SECONDS) }
    }

    /** Tries again while something is missing, such as Shizuku started during the session. */
    fun retry(ctx: Context) {
        if (service == null && LsfgPreferences(ctx).keepScreenRate()) update(ctx)
    }

    /** One line for the in-game menu. */
    fun status(ctx: Context): String {
        val hz = measuredHz.roundToInt()
        val saver = runCatching { (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode }.getOrDefault(false)
        return when {
            !LsfgPreferences(ctx).keepScreenRate() ->
                "Needs Shizuku or root. For controller players: the phone slows the screen when you don't touch it. Uses more battery."
            failed -> "This phone didn't allow it. Its own settings are back." + if (saver) " Power saving is on; turn it off and try again." else ""
            watch != null && works -> "Working. The screen stays at $hz Hz."
            watch != null && hz > 0 -> "Checking. The screen is at $hz Hz now. Close the menu and don't touch the screen for half a minute."
            service != null -> "Turning on…"
            else -> when (SolidTouch.shizuku()) {
                SolidTouch.Shizuku.NOT_RUNNING -> "Shizuku isn't running. Open the Shizuku app and start it; this then turns on by itself."
                SolidTouch.Shizuku.NOT_ALLOWED -> "Shizuku is running but doesn't allow this app yet. Open the Shizuku app and allow LSFG 4 Android there."
                SolidTouch.Shizuku.READY -> "Connecting to Shizuku…"
            }
        }
    }
}
