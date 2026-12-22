package com.lsfg.android.session

import java.util.Locale

/** Puts the engine's on-screen measurements into words. See getScreenTiming in lsfg_render_loop.hpp. */
object ScreenTimingText {
    private const val ENOUGH_FRAMES = 1200

    fun describe(t: DoubleArray?, switchedOn: Boolean): String {
        if (t == null || t.size < 10 || t[0] == 0.0)
            return "Nothing measured yet. If this stays while a game is moving, this phone doesn't report when frames appear, and the switch has no effect."
        val lines = ArrayList<String>()
        if (switchedOn && t[1] == 0.0) lines += "On, but not in use right now. It needs a moving game, and doesn't work with the Smooth preset or an output fps limit."
        lines += line("Off", t, 2)
        lines += line("On", t, 6)
        return lines.joinToString("\n")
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
