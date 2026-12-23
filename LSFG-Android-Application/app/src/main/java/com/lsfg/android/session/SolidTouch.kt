package com.lsfg.android.session

import android.content.Context
import android.os.Binder
import android.os.Build
import com.lsfg.android.prefs.LsfgPreferences
import com.lsfg.android.shizuku.IShizukuCaptureService
import java.util.concurrent.Executors

/**
 * Touch mode without ghosting: with Shizuku or root, the overlay can be fully solid and still let
 * taps through. Only used when the user turned it on, and only while touch mode is on in a session.
 */
object SolidTouch {
    private const val TAG = "SolidTouch"
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "lsfg-solid-touch").apply { isDaemon = true } }
    private val token = Binder()

    @Volatile private var service: IShizukuCaptureService? = null
    /** Connects to Shizuku for a session that doesn't use it for capture. */
    @Volatile var connector: (() -> Unit)? = null
    @Volatile var active = false
        private set
    @Volatile private var failed = false
    /** Shizuku or root is connected to this session. */
    val connected get() = service != null

    fun attach(ctx: Context, s: IShizukuCaptureService?) {
        service = s
        failed = false
        update(ctx)
    }

    /** Lifts or restores the limit to match the settings. Cheap when nothing changed. */
    fun update(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val app = ctx.applicationContext
        worker.execute { runCatching { apply(app) }.onFailure { LsfgLog.w(TAG, "touch limit", it) } }
    }

    private fun apply(ctx: Context) {
        val prefs = LsfgPreferences(ctx)
        val wanted = prefs.solidTouch() && prefs.touchModeOn() && LsfgForegroundService.isRunning
        val s = service
        if (s == null) {
            active = false
            if (wanted) connector?.invoke()
            return
        }
        if (wanted && !active && !failed) {
            val before = s.liftTouchLimit(token, prefs.touchLimitToRestore())
            if (before == null) {
                failed = true
                LsfgLog.w(TAG, "this phone didn't accept the change")
            } else {
                prefs.setTouchLimitToRestore(before)
                active = true
                LsfgLog.i(TAG, "solid overlay with touch: on")
            }
        } else if (!wanted) {
            restore(prefs, s)
        }
    }

    private fun restore(prefs: LsfgPreferences, s: IShizukuCaptureService) {
        val before = prefs.touchLimitToRestore() ?: return
        if (s.restoreTouchLimit(before)) {
            prefs.setTouchLimitToRestore(null)
            LsfgLog.i(TAG, "touch limit restored")
        } else {
            LsfgLog.w(TAG, "touch limit could not be restored; will try again next session")
        }
        active = false
    }

    /** Before the service goes away: put the system setting back. */
    fun detach(ctx: Context) {
        val s = service ?: return
        val done = worker.submit {
            runCatching { restore(LsfgPreferences(ctx.applicationContext), s) }
                .onFailure { LsfgLog.w(TAG, "restore failed", it) }
            service = null
            active = false
        }
        runCatching { done.get(3, java.util.concurrent.TimeUnit.SECONDS) }
    }

    enum class Shizuku { NOT_RUNNING, NOT_ALLOWED, READY }

    fun shizuku(): Shizuku = runCatching {
        when {
            !rikka.shizuku.Shizuku.pingBinder() -> Shizuku.NOT_RUNNING
            rikka.shizuku.Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED -> Shizuku.NOT_ALLOWED
            else -> Shizuku.READY
        }
    }.getOrDefault(Shizuku.NOT_RUNNING)

    /** Tries again while something is missing, such as Shizuku started during the session. */
    fun retry(ctx: Context) {
        if (service == null && LsfgPreferences(ctx).solidTouch()) update(ctx)
    }

    /** One line for the in-game menu. */
    fun status(ctx: Context): String = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> "Not needed on this Android version."
        !LsfgPreferences(ctx).solidTouch() -> "Removes the ghosting."
        !LsfgPreferences(ctx).touchModeOn() -> "Starts when Touch mode is on."
        active -> "On. The overlay is solid and taps reach the game."
        failed -> "This phone didn't allow it, so the ghosting stays."
        service != null -> "Turning on…"
        else -> when (shizuku()) {
            Shizuku.NOT_RUNNING -> "Shizuku isn't running. Open the Shizuku app and start it; this then turns on by itself."
            Shizuku.NOT_ALLOWED -> "Shizuku is running but doesn't allow this app yet. End the session, then turn this switch off and on in Settings > Overlay and touch."
            Shizuku.READY -> "Connecting to Shizuku…"
        }
    }
}
