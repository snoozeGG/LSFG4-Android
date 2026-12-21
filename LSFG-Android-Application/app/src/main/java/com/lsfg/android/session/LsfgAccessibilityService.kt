package com.lsfg.android.session

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Required declaration so the user can enable the "LSFG Touch Passthrough" service
 * from Settings → Accessibility. The gesture-forwarding implementation is still
 * stubbed; the service additionally drives the Automatic Overlay feature by
 * forwarding TYPE_WINDOW_STATE_CHANGED events to [AutoOverlayController], and watches
 * controller buttons for the L3 + R3 menu shortcut.
 */
class LsfgAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // Filter out system UI / IMEs that would otherwise flap the controller.
        if (pkg.startsWith("com.android.systemui")) return
        if (pkg == packageName) return
        AutoOverlayController.onForegroundPackage(this, pkg)
    }

    override fun onInterrupt() = Unit

    // Controller shortcut: holding L3 and R3 (both sticks pressed) opens or closes the in-game
    // menu. The buttons still reach the game; this only watches them.
    private val handler = Handler(Looper.getMainLooper())
    private var l3 = false
    private var r3 = false
    private val comboHeld = Runnable { SettingsDrawerOverlay.active?.toggleFromController() }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_THUMBL -> l3 = down
            KeyEvent.KEYCODE_BUTTON_THUMBR -> r3 = down
            else -> return false
        }
        if (l3 && r3) {
            if (event.repeatCount == 0) {
                handler.removeCallbacks(comboHeld)
                handler.postDelayed(comboHeld, COMBO_HOLD_MS)
            }
        } else {
            handler.removeCallbacks(comboHeld)
        }
        return false
    }

    companion object {
        private const val COMBO_HOLD_MS = 700L

        @Volatile
        var instance: LsfgAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AutoOverlayController.init(applicationContext)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }
}
