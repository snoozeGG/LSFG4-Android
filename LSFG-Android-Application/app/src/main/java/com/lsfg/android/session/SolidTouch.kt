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

    /** One line for the in-game menu. */
    fun status(ctx: Context): String = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> "Not needed on this Android version."
        !LsfgPreferences(ctx).solidTouch() -> "Needs Shizuku or root. Removes the ghosting."
        !LsfgPreferences(ctx).touchModeOn() -> "Starts when Touch mode is on."
        active -> "On. The overlay is solid and taps reach the game."
        failed -> "This phone didn't allow it, so the ghosting stays."
        service == null -> "Waiting for Shizuku. Check that it's running and allowed for this app."
        else -> "Turning on…"
    }
}
