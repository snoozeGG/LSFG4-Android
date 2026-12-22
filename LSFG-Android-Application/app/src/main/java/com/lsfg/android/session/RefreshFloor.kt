package com.lsfg.android.session

import android.os.IBinder
import java.util.Locale

/**
 * Runs in the Shizuku or root process. Phones slow the screen down when nobody touches it, and
 * playing with a controller doesn't count as touching. [raise] sets the system's lowest refresh
 * rate for the session and [restore] puts the earlier values back, also when the app dies.
 *
 * Phones differ in what they listen to, so there are three steps, each on top of the one before:
 * the lowest rate, the highest rate, and Samsung's own "always high" mode.
 */
class RefreshFloor(private val run: (List<String>) -> String = ::shell, private val pause: (Long) -> Unit = Thread::sleep) {

    private data class Key(val table: String, val name: String)

    private var saved: String? = null
    private var token: IBinder? = null
    private val death = IBinder.DeathRecipient { saved?.let { restore(it) } }

    /** The current values, to be stored by the caller before anything changes. */
    @Synchronized
    fun read(hz: Float): String =
        (listOf("hz=${text(hz)}") + KEYS.map { "${it.name}=${get(it)}" }).joinToString(";")

    /** [before] comes from [read]. True when the phone kept the new values. */
    @Synchronized
    fun raise(client: IBinder?, step: Int, before: String): Boolean {
        val values = parse(before)
        val hz = values["hz"] ?: return false
        if (saved == null) token = client?.also { runCatching { it.linkToDeath(death, 0) } }
        saved = before
        var kept = true
        for (key in KEYS.take(step.coerceIn(1, KEYS.size))) {
            // A mode that isn't there belongs to another maker's phone.
            if (key == MODE && values[key.name].isNullOrEmpty()) continue
            put(key, if (key == MODE) MODE_HIGH else hz)
        }
        if (get(MIN).toFloatOrNull() != hz.toFloatOrNull()) kept = false
        return kept
    }

    /** True when nothing of [raise] is left. Values that changed since then are left alone. */
    @Synchronized
    fun restore(before: String): Boolean {
        val values = parse(before)
        val hz = values["hz"]?.toFloatOrNull() ?: return true
        fun ours(key: Key): Boolean {
            val now = get(key)
            if (now == values[key.name].orEmpty()) return false
            return if (key == MODE) now == MODE_HIGH else now.toFloatOrNull() == hz
        }
        // The phone may write its own rates when the mode changes, so that one goes first.
        if (ours(MODE)) {
            put(MODE, values[MODE.name].orEmpty())
            pause(300)
        }
        for (key in listOf(MIN, PEAK)) if (ours(key)) put(key, values[key.name].orEmpty())
        if (KEYS.any { ours(it) }) return false
        saved = null
        token?.let { t -> runCatching { t.unlinkToDeath(death, 0) } }
        token = null
        return true
    }

    /** Before the process ends. */
    @Synchronized
    fun close() {
        saved?.let { restore(it) }
    }

    private fun put(key: Key, value: String) {
        if (value.isEmpty()) run(listOf(SETTINGS, "delete", key.table, key.name))
        else run(listOf(SETTINGS, "put", key.table, key.name, value))
    }

    private fun get(key: Key): String =
        run(listOf(SETTINGS, "get", key.table, key.name)).trim().let { if (it == "null") "" else it }

    companion object {
        const val STEPS = 3
        private const val SETTINGS = "/system/bin/settings"
        private val MIN = Key("system", "min_refresh_rate")
        private val PEAK = Key("system", "peak_refresh_rate")
        private val MODE = Key("secure", "refresh_rate_mode")
        private const val MODE_HIGH = "2"
        private val KEYS = listOf(MIN, PEAK, MODE)

        private fun text(hz: Float) = String.format(Locale.US, "%.1f", hz)

        private fun parse(s: String): Map<String, String> =
            s.split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it) to p.substring(it + 1) } }.toMap()

        private fun shell(cmd: List<String>): String {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            return out
        }
    }
}
