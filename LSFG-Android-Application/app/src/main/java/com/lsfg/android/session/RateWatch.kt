package com.lsfg.android.session

/** Decides from the measured refresh rate whether the current step works, or the next one is due. */
class RateWatch(private val wantedHz: Float, private val steps: Int) {
    enum class Verdict { WAIT, WORKS, NEXT_STEP, GIVE_UP }

    var step = 1
        private set
    private var slow = 0
    private var fast = 0

    /**
     * Called every two seconds. The phone needs a few seconds to follow, and a touch speeds the
     * screen up for a while anyway, so neither is believed at once.
     */
    fun onRate(hz: Float): Verdict {
        if (hz <= 0f) return Verdict.WAIT
        if (hz >= wantedHz * 0.9f) {
            slow = 0
            fast++
            return if (fast >= SURE) Verdict.WORKS else Verdict.WAIT
        }
        fast = 0
        if (++slow < SURE) return Verdict.WAIT
        slow = 0
        if (step >= steps) return Verdict.GIVE_UP
        step++
        return Verdict.NEXT_STEP
    }

    companion object { const val SURE = 5 }
}
