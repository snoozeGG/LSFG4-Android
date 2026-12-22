package com.lsfg.android.session

import android.os.IBinder

/**
 * Runs in the Shizuku or root process. Android blocks taps that pass through another app's overlay
 * when it is more than 80 % solid. [lift] raises that system limit for the session and [restore]
 * puts the earlier value back, also when the app dies.
 */
class TouchLimit(private val run: (List<String>) -> String = ::shell) {

    private var original: String? = null
    private var token: IBinder? = null
    private val death = IBinder.DeathRecipient { restore() }

    /**
     * [knownOriginal] is the value from an earlier session that couldn't restore it, or null.
     * Returns the value to restore later ("" when it wasn't set), or null when lifting failed.
     */
    @Synchronized
    fun lift(client: IBinder?, knownOriginal: String?): String? {
        original?.let { return it }
        val before = knownOriginal ?: get()
        run(listOf("/system/bin/settings", "put", "global", KEY, "1.0"))
        if (get().toFloatOrNull() != 1f) {
            put(before)
            return null
        }
        original = before
        token = client?.also { runCatching { it.linkToDeath(death, 0) } }
        return before
    }

    /** True when the earlier value is back in place, or was never changed. */
    @Synchronized
    fun restore(): Boolean {
        val before = original ?: return true
        put(before)
        if (get() != before) return false
        original = null
        token?.let { t -> runCatching { t.unlinkToDeath(death, 0) } }
        token = null
        return true
    }

    /** Puts [value] back after a session that couldn't. */
    @Synchronized
    fun restoreTo(value: String): Boolean {
        if (original == null) original = value
        return restore()
    }

    private fun put(value: String) {
        if (value.isEmpty()) run(listOf("/system/bin/settings", "delete", "global", KEY))
        else run(listOf("/system/bin/settings", "put", "global", KEY, value))
    }

    private fun get(): String = run(listOf("/system/bin/settings", "get", "global", KEY)).trim().let { if (it == "null") "" else it }

    companion object {
        const val KEY = "maximum_obscuring_opacity_for_touch"

        private fun shell(cmd: List<String>): String {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            return out
        }
    }
}
