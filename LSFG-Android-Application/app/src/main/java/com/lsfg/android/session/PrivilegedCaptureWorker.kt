package com.lsfg.android.session

import android.os.SystemClock
import android.util.Log
import com.lsfg.android.shizuku.IShizukuFrameCallback

/**
 * One capture run at one size, on its own thread. Used by both the Shizuku and the root service.
 *
 * Each run owns its stop flag. A restart, for instance when the screen turns, makes a new worker, so
 * it can never bring a stopped one back to life and leave two of them feeding the renderer.
 */
internal class PrivilegedCaptureWorker(
    private val label: String,
    private val targetUid: Int,
    private val width: Int,
    private val height: Int,
    maxFps: Int,
    private val callback: IShizukuFrameCallback,
) : Thread("lsfg-$label-capture") {

    @Volatile private var stopped = false
    private val periodMs = (1000L / maxFps.coerceIn(15, 120)).coerceAtLeast(8L)

    /** Stops for good and waits briefly for the frame in progress. */
    fun finish() {
        stopped = true
        interrupt()
        if (currentThread() !== this) runCatching { join(300L) }
    }

    override fun run() {
        val capture = runCatching { PrivilegedScreenCapture(width, height, targetUid) }.getOrElse { e ->
            Log.w(TAG, "Unable to initialize privileged capture", e)
            report("$label capture unavailable. ${e.message ?: e.javaClass.simpleName}")
            return
        }
        val periodNs = periodMs * 1_000_000L
        val startedAt = SystemClock.uptimeMillis()
        var lastFrameNs = 0L
        var reported = false
        while (!stopped) {
            val began = SystemClock.uptimeMillis()
            val hb = capture.captureHardwareBuffer()
            if (hb != null) {
                try {
                    if (stopped) return
                    val now = System.nanoTime()
                    val frameNs = if (lastFrameNs > 0L) now - lastFrameNs else 0L
                    if (lastFrameNs == 0L) Log.i(TAG, "$label first frame ${hb.width}x${hb.height} via ${capture.routeName}")
                    lastFrameNs = now
                    if (reported) {
                        reported = false
                        report("")
                    }
                    callback.onFrameMetrics(now, frameNs, if (frameNs > 0L) kotlin.math.abs(frameNs - periodNs) else 0L)
                    callback.onFrame(hb, now)
                } catch (t: Throwable) {
                    Log.w(TAG, "frame callback failed", t)
                    return
                } finally {
                    runCatching { hb.close() }
                }
            } else if (lastFrameNs == 0L && !reported && !stopped && began - startedAt > NO_FRAMES_MS) {
                reported = true
                report("$label capture gets no frames. ${capture.describeProblems()}")
            }
            val rest = periodMs - (SystemClock.uptimeMillis() - began)
            if (rest > 0) {
                try {
                    sleep(rest)
                } catch (_: InterruptedException) {
                    // finish() sets the flag first, so the loop ends.
                }
            }
        }
    }

    private fun report(message: String) {
        runCatching { callback.onError(message) }
    }

    private companion object {
        const val TAG = "PrivilegedCapture"
        const val NO_FRAMES_MS = 6_000L
    }
}
