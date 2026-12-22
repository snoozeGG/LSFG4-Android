package com.lsfg.android.session

import java.util.Locale

/** Puts the engine's on-screen measurements into words. See getScreenTiming in lsfg_render_loop.hpp. */
object ScreenTimingText {
    private const val ENOUGH_FRAMES = 1200

    /** Whether the switch does anything right now. */
    fun status(t: DoubleArray?, switchedOn: Boolean): String = when {
        !switchedOn -> "Off"
        t == null || t.size < 12 || t[0] == 0.0 -> "Not working yet. Close the menu and move in the game for a few seconds."
        t[1] == 1.0 -> "Working (${t[10].toInt()} Hz screen)"
        t[11] == 1.0 -> "Not needed here. Frames already fill every refresh of the screen."
        else -> "Not working right now. It needs a moving game, and is not used with the Smooth preset or an output fps limit."
    }

    fun numbers(t: DoubleArray?): String {
        if (t == null || t.size < 12 || t[0] == 0.0) return "Nothing measured yet."
        val note = if (t[0] == 2.0) "\nEstimated: this phone doesn't report when frames appear." else ""
        return line("Off", t, 2) + "\n" + line("On", t, 6) + note
    }

    private fun line(name: String, t: DoubleArray, at: Int): String {
        val frames = t[at].toInt()
        if (frames < ENOUGH_FRAMES) return "$name: keep playing to measure (${frames * 100 / ENOUGH_FRAMES}%)"
        return String.format(
            Locale.US, "%s: waits up to %.1f ms, %.1f%% uneven frames, %.0f ms to screen",
            name, t[at + 1], t[at + 2], t[at + 3],
        )
    }
}
