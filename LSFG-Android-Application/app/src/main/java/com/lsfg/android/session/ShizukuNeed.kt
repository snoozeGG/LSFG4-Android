package com.lsfg.android.session

import android.content.Context
import android.os.Build
import com.lsfg.android.prefs.CaptureSource
import com.lsfg.android.prefs.LsfgPreferences

/**
 * Some options only work through Shizuku, or through root with Root capture. While neither can be
 * used, menus show [TAG] in place of the switch, so that nobody turns on what can't work.
 */
object ShizukuNeed {
    const val TAG = "Needs Shizuku"

    private fun ready(ctx: Context) = SolidTouch.connected || LsfgPreferences(ctx).load().captureSource == CaptureSource.ROOT ||
        SolidTouch.shizuku() == SolidTouch.Shizuku.READY

    /** Older Android versions have no ghosting in touch mode to begin with. */
    fun solidTouch(ctx: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !ready(ctx)

    fun screenRate(ctx: Context) = !ready(ctx)

    /** L3 + R3 is read through Shizuku or root, or by the accessibility service in builds that have one. */
    fun controllerShortcut(ctx: Context) = !ControllerShortcut.watching && LsfgAccessibilityService.instance == null && !ready(ctx)

    /** What to do about it. */
    fun todo(): String = when (SolidTouch.shizuku()) {
        SolidTouch.Shizuku.NOT_ALLOWED -> "Shizuku is running. Open the Shizuku app and allow LSFG 4 Android."
        else -> "Install or open the Shizuku app and start it. The switch then appears here."
    }
}
