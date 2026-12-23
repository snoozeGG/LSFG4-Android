package com.lsfg.android.session

import android.view.View
import com.lsfg.android.prefs.DrawerEdge

/**
 * A look for the in-game menu. It only builds views and applies settings; [SettingsDrawerOverlay]
 * owns the window, the floating icon and the slide in and out.
 */
interface InGameMenu {
    fun build(space: Space): View
    /** Updates the status lines, about every two seconds while the menu is open. */
    fun refresh()
    /** The icon was held, or something else paused or resumed frame generation. */
    fun showPaused(paused: Boolean)
    /** Offers the outcome of Find my settings; the menu is built again right after. */
    fun showFound(r: SettingsFinder.Result)
    fun onOpened() {}
    fun onClosed() {}

    /** Where the menu goes. Sizes in px; the insets keep it off the navigation bar. */
    data class Space(val width: Int, val height: Int, val left: Int = 0, val right: Int = 0, val top: Int = 0, val bottom: Int = 0, val atTop: Boolean = false)

    interface Host {
        /** Restarts or updates the engine with the stored settings. */
        fun paramsChanged()
        fun setPaused(paused: Boolean)
        fun setFpsCounter(on: Boolean)
        fun setFrameGraph(on: Boolean)
        fun setIconOpacity(alpha: Float)
        fun setIconSize(dp: Int)
        fun setIconFade(on: Boolean)
        fun setIconHide(on: Boolean)
        fun setHandleEdge(edge: DrawerEdge)
        fun startFinder()
        fun endSession()
        fun close()
        /** Puts a freshly built view in place of the old one. */
        fun rebuild()
        fun shortcutText(): String
        /** The game's own fps while it is low, else 0. */
        fun lowFps(): Int
        /** The game's own fps, 0 while unknown. */
        fun gameFps(): Int
        val fpsCounterOn: Boolean
        val frameGraphOn: Boolean
        val iconMode: Boolean
        val refreshHz: Int
    }
}
