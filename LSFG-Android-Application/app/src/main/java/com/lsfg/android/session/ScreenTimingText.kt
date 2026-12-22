package com.lsfg.android.session

/** Puts the engine's on-screen measurements into words. See getScreenTiming in lsfg_render_loop.hpp. */
object ScreenTimingText {
    /** Whether the switch does anything right now. */
    fun status(t: DoubleArray?, switchedOn: Boolean): String = when {
        !switchedOn -> ""
        t == null || t.size < 12 || t[0] == 0.0 -> "Not working yet. Close the menu and move in the game for a few seconds."
        t[1] == 1.0 -> "Working (${t[10].toInt()} Hz screen)"
        t[11] == 1.0 -> "Not needed here. Frames already fill every refresh of the screen."
        else -> "Not working right now. It needs a moving game, and is not used with the Smooth preset or an output fps limit."
    }
}
