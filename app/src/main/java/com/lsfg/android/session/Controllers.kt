package com.lsfg.android.session

import android.view.InputDevice

/** Detects physical game controllers. */
object Controllers {
    fun connected(): Boolean = InputDevice.getDeviceIds().any { id ->
        val d = InputDevice.getDevice(id) ?: return@any false
        !d.isVirtual && d.isExternal &&
            d.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD
    }
}
