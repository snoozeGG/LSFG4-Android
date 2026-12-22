package com.lsfg.android.session

import android.os.Handler
import android.os.Looper
import com.lsfg.android.shizuku.IControllerCallback

/**
 * Holding L3 + R3 (both sticks pressed in) opens or closes the in-game menu. The presses come from
 * the Shizuku or root process, or from the accessibility service in builds that have one.
 */
object ControllerShortcut {
    private const val HOLD_MS = 700L

    /** Someone is reading controller buttons. */
    @Volatile var watching = false
        private set
    /** Controllers being read. */
    @Volatile var controllers = 0
        private set
    @Volatile var error = ""
        private set
    @Volatile var l3 = false
        private set
    @Volatile var r3 = false
        private set

    private val handler = Handler(Looper.getMainLooper())
    private val held = Runnable { SettingsDrawerOverlay.active?.toggleFromController() }

    val callback = object : IControllerCallback.Stub() {
        override fun onSticks(l3: Boolean, r3: Boolean) {
            handler.post { sticks(l3, r3) }
        }

        override fun onStatus(controllers: Int, error: String?) {
            LsfgLog.i("ControllerShortcut", "watching $controllers controller(s) ${error.orEmpty()}")
            handler.post {
                watching = true
                this@ControllerShortcut.controllers = controllers
                this@ControllerShortcut.error = error.orEmpty()
                SettingsDrawerOverlay.active?.onShortcutChanged()
            }
        }
    }

    /** Main thread only. */
    fun sticks(l3: Boolean, r3: Boolean) {
        val was = this.l3 && this.r3
        this.l3 = l3
        this.r3 = r3
        if (l3 && r3) {
            if (!was) handler.postDelayed(held, HOLD_MS)
        } else {
            handler.removeCallbacks(held)
        }
        SettingsDrawerOverlay.active?.onShortcutChanged()
    }

    /** The process that read the buttons is gone. */
    fun lost() {
        handler.post {
            watching = false
            controllers = 0
            error = ""
            sticks(false, false)
        }
    }
}
