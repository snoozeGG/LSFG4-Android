package com.lsfg.android.session

import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.lsfg.android.shizuku.IControllerCallback
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs in the Shizuku or root process, which may read /dev/input. Reports when L3 and R3 are
 * pressed; every other event is skipped. It only listens, so the game gets all input as usual.
 */
class StickWatcher(private val callback: IControllerCallback) : Thread("lsfg-sticks") {

    @Volatile private var stopped = false
    private val open = LinkedHashMap<String, FileDescriptor>()
    private val state = StickState()

    init { isDaemon = true }

    fun finish() { stopped = true }

    override fun run() {
        var lastStatus: Pair<Int, String>? = null
        var nextScan = 0L
        val buf = ByteArray(EVENT_SIZE * 128)
        try {
            while (!stopped) {
                val now = System.nanoTime() / 1_000_000
                if (now >= nextScan) {
                    nextScan = now + SCAN_MS
                    val error = scan()
                    val status = open.size to error
                    if (status != lastStatus) {
                        lastStatus = status
                        callback.onStatus(status.first, status.second)
                    }
                }
                if (open.isEmpty()) {
                    sleep(500)
                    continue
                }
                val fds = open.entries.map { (_, d) ->
                    StructPollfd().apply { fd = d; events = OsConstants.POLLIN.toShort() }
                }.toTypedArray()
                if (Os.poll(fds, 500) <= 0) continue
                for ((path, fd) in open.entries.toList()) {
                    val n = try {
                        Os.read(fd, buf, 0, buf.size)
                    } catch (e: ErrnoException) {
                        if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) continue
                        close(path) // unplugged
                        nextScan = 0
                        if (state.reset()) callback.onSticks(false, false)
                        continue
                    }
                    if (state.feed(buf, n, EVENT_SIZE)) callback.onSticks(state.l3, state.r3)
                }
                // Sticks send up to a thousand events a second; take them in batches.
                sleep(10)
            }
        } catch (e: android.os.RemoteException) {
            // The app is gone.
        } catch (e: Throwable) {
            runCatching { callback.onStatus(0, e.message ?: e.javaClass.simpleName) }
        } finally {
            open.keys.toList().forEach { close(it) }
        }
    }

    private fun close(path: String) {
        open.remove(path)?.let { runCatching { Os.close(it) } }
    }

    /** Opens controllers that appeared since the last scan. Returns an error text, or "". */
    private fun scan(): String {
        // Without the list, watch every input device: these two codes only come from controllers.
        val paths = runCatching { controllersIn(File("/proc/bus/input/devices").readText()) }.getOrNull()
            ?: File("/dev/input").list()?.filter { it.startsWith("event") }?.map { "/dev/input/$it" }
            ?: return "input devices can't be listed"
        var error = ""
        for (p in paths) {
            if (p in open) continue
            try {
                open[p] = Os.open(p, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0)
            } catch (e: ErrnoException) {
                error = e.message ?: "can't open $p"
            }
        }
        return if (open.isEmpty()) error else ""
    }

    companion object {
        private const val SCAN_MS = 3000L
        /** struct input_event: a timeval, then type, code and value. */
        private val EVENT_SIZE = if (Process.is64Bit()) 24 else 16

        /** Event nodes in /proc/bus/input/devices whose key bitmap has both stick buttons. */
        fun controllersIn(devices: String, wordBits: Int = if (Process.is64Bit()) 64 else 32): List<String> =
            devices.split("\n\n").mapNotNull { block ->
                val lines = block.lines()
                val event = lines.firstOrNull { it.startsWith("H: Handlers=") }
                    ?.substringAfter("=")?.split(" ")?.firstOrNull { it.startsWith("event") } ?: return@mapNotNull null
                val words = lines.firstOrNull { it.startsWith("B: KEY=") }
                    ?.substringAfter("=")?.trim()?.split(" ")?.reversed() ?: return@mapNotNull null
                fun has(code: Int): Boolean {
                    val w = words.getOrNull(code / wordBits)?.toULongOrNull(16) ?: return false
                    return (w shr (code % wordBits)) and 1uL == 1uL
                }
                if (has(StickState.BTN_THUMBL) && has(StickState.BTN_THUMBR)) "/dev/input/$event" else null
            }
    }
}

/** Follows the two stick buttons through raw input events. */
class StickState {
    var l3 = false
        private set
    var r3 = false
        private set

    /** Reads [n] bytes of events. True when either button changed. */
    fun feed(buf: ByteArray, n: Int, eventSize: Int): Boolean {
        val before = l3 to r3
        val b = ByteBuffer.wrap(buf, 0, n.coerceAtLeast(0)).order(ByteOrder.nativeOrder())
        var at = 0
        while (at + eventSize <= n) {
            val o = at + eventSize - 8
            val type = b.getShort(o).toInt()
            val code = b.getShort(o + 2).toInt() and 0xffff
            val value = b.getInt(o + 4)
            if (type == EV_KEY && code == BTN_THUMBL) l3 = value != 0
            else if (type == EV_KEY && code == BTN_THUMBR) r3 = value != 0
            else if (type == EV_SYN && code == SYN_DROPPED) reset() // events were lost
            at += eventSize
        }
        return before != (l3 to r3)
    }

    /** True when a button was pressed until now. */
    fun reset(): Boolean = (l3 || r3).also { l3 = false; r3 = false }

    companion object {
        const val BTN_THUMBL = 0x13d
        const val BTN_THUMBR = 0x13e
        private const val EV_SYN = 0
        private const val EV_KEY = 1
        private const val SYN_DROPPED = 3
    }
}
