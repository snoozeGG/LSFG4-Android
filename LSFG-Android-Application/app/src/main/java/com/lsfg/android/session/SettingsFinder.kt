package com.lsfg.android.session

import com.lsfg.android.prefs.LsfgConfig
import kotlin.math.roundToInt

/**
 * Finds the highest Motion detail this phone keeps up with in the game that is running. It first
 * measures the game without frame generation, then tries settings from light to heavy and stops at
 * the first that is too slow. The user's own settings stay stored and come back afterwards.
 */
class SettingsFinder(private val hooks: Hooks) {

    data class Setting(val lsfg4: Boolean, val flowScale: Float) {
        val model get() = if (lsfg4) "LSFG 4" else "3.1 Fast"
        val detail get() = when (flowScale) { 0.35f -> "Low"; 0.5f -> "Medium"; 0.75f -> "High"; else -> "%.2f".format(flowScale) }
        fun applyTo(c: LsfgConfig) = c.copy(lsfg4Enabled = lsfg4, performanceMode = if (lsfg4) c.performanceMode else true, flowScale = flowScale)
    }

    data class Measured(val realFps: Double, val workMs: Double)

    sealed class Result {
        data class Found(val setting: Setting, val workMs: Int, val hasMs: Int, val gameFps: Int) : Result()
        data class TooHeavy(val gameFps: Int) : Result()
        data object NotMoving : Result()
        data object Cancelled : Result()
    }

    interface Hooks {
        val lsfg4Available: Boolean
        /** Measures the game with frame generation paused. Null when stopped. */
        fun baseline(progress: Int): Measured?
        /** Restarts the engine with [s] and measures it. Null when stopped or [s] didn't start. */
        fun measure(s: Setting, progress: Int): Measured?
        fun cancelled(): Boolean
    }

    fun run(): Result {
        val base = hooks.baseline(0) ?: return Result.Cancelled
        if (base.realFps < SessionStats.MOVING_FPS) return Result.NotMoving
        val has = 1000.0 / base.realFps
        var best: Pair<Setting, Measured>? = null
        var n = 0
        for (lsfg4 in listOf(true, false)) {
            if (lsfg4 && !hooks.lsfg4Available) continue
            for (flow in STEPS) {
                val s = Setting(lsfg4, flow)
                val m = hooks.measure(s, ++n)
                if (hooks.cancelled()) return Result.Cancelled
                if (m == null) break
                if (m.realFps < SessionStats.MOVING_FPS) return Result.NotMoving
                if (!keepsUp(m, base)) break
                best = s to m
            }
            if (best != null) break
        }
        val (s, m) = best ?: return Result.TooHeavy(base.realFps.roundToInt())
        return Result.Found(s, m.workMs.roundToInt(), has.roundToInt(), base.realFps.roundToInt())
    }

    companion object {
        val STEPS = listOf(0.35f, 0.5f, 0.75f)
        /** Leaves room for heavier scenes than the one measured. */
        private const val ROOM = 0.8
        /** How much of its speed the game must keep. */
        private const val KEEPS_FPS = 0.92

        fun keepsUp(m: Measured, base: Measured): Boolean =
            m.workMs > 0 && m.workMs <= 1000.0 / base.realFps * ROOM && m.realFps >= base.realFps * KEEPS_FPS

        fun text(r: Result): String = when (r) {
            is Result.Found -> "Best here: ${r.setting.model}, Motion detail ${r.setting.detail}. It needs ${r.workMs} of the ${r.hasMs} ms this game leaves at ${r.gameFps} fps."
            is Result.TooHeavy -> "Nothing kept up with this game at ${r.gameFps} fps. Use 2×, cap the game's fps, or lower its graphics."
            Result.NotMoving -> "The picture hardly moved. Try again while you're moving in the game."
            Result.Cancelled -> "Stopped. Your settings are unchanged."
        }
    }
}
