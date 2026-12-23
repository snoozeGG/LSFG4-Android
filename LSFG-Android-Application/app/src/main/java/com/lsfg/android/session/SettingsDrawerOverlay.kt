package com.lsfg.android.session

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.os.Build
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import com.lsfg.android.prefs.DrawerEdge
import com.lsfg.android.prefs.LsfgPreferences
import com.lsfg.android.prefs.MenuStyle
import com.lsfg.android.prefs.OverlayMode
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * The window of the in-game menu: the floating icon or the edge handle that opens it, and the
 * slide in and out. What the menu shows is in an [InGameMenu]: [ControlBar] or [SideMenu].
 *
 * Collapsed: only the icon, or a thin edge strip with a handle, takes touches.
 * Expanded:  the window covers the screen. A tap next to the menu closes it. The game stays fully
 *            visible, so the effect of a setting can be seen at once.
 *
 * Always hosted as TYPE_APPLICATION_OVERLAY (or legacy TYPE_SYSTEM_ALERT), above the picture.
 */
class SettingsDrawerOverlay(
    private val ctx: Context,
    private val entryMode: OverlayMode = OverlayMode.ICON_BUTTON,
) {

    fun interface BypassToggleListener {
        fun onBypassChanged(bypass: Boolean)
    }

    fun interface StopOverlayListener {
        fun onStopOverlay()
    }

    fun interface FpsCounterListener {
        fun onFpsCounterChanged(enabled: Boolean)
    }

    fun interface FrameGraphListener {
        fun onFrameGraphChanged(enabled: Boolean)
    }

    fun interface LiveParamsListener {
        fun onParamsChanged()
    }

    private var hostWindowManager: WindowManager? = null
    private var root: FrameLayout? = null
    private var handleView: HandleView? = null
    private var scrim: View? = null
    private var panelContainer: View? = null
    private var params: WindowManager.LayoutParams? = null

    private var bypassListener: BypassToggleListener? = null
    private var stopListener: StopOverlayListener? = null
    private var fpsCounterListener: FpsCounterListener? = null
    private var frameGraphListener: FrameGraphListener? = null
    private var liveParamsListener: LiveParamsListener? = null
    private var fpsCounterOn = false
    private var iconImage: ImageView? = null
    /** Icon opacity while playing, and what it fades to when left alone. */
    private var iconRestAlpha = 1f
    private var iconAlpha = 1f
    private var iconFadeWhenIdle = true
    private var hideIconWithController = false
    private var iconHidden = false
    private var shortcutSeen = false
    private var lowFpsSource: () -> Int = { 0 }
    private var gameFpsSource: () -> Int = { 0 }
    private var findSettings: (() -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fadeIcon = Runnable { animateIconAlpha(iconRestAlpha * IDLE_ALPHA_FACTOR) }
    /** Follows Shizuku and controllers that come and go, whichever way the menu is opened. */
    private val statusCheck = object : Runnable {
        override fun run() {
            updateIconHidden()
            SolidTouch.retry(ctx)
            KeepScreenRate.retry(ctx)
            if (progress > 0f) menu.refresh()
            mainHandler.postDelayed(this, 2000)
        }
    }
    private var longPressDone = false
    private val longPress = Runnable {
        if (!iconDragMoved) {
            longPressDone = true
            togglePause()
        }
    }
    private var frameGraphOn = false

    /** 0 = collapsed, 1 = fully expanded. During drag this tracks the finger. */
    private var progress: Float = 0f
    private var expanded: Boolean = false
    private var dragActive: Boolean = false
    private var dragStartX: Float = 0f
    private var dragStartY: Float = 0f
    private var dragStartProgress: Float = 0f
    private var settleAnimator: ValueAnimator? = null
    private var handlePulseAnimator: ValueAnimator? = null

    private var edgeStripWidthPx = 0
    private var handleWidthPx = 0
    private var handleHeightPx = 0
    private var screenW = 0
    private var screenH = 0
    private var drawerEdge: DrawerEdge = DrawerEdge.RIGHT

    // ICON_BUTTON mode state.
    private var iconButton: View? = null
    private var iconSizePx: Int = 0
    /** Last position of the icon (TOP|START gravity). Persisted across open/close. */
    private var iconX: Int = 0
    private var iconY: Int = 0
    private var iconDragStartRawX: Float = 0f
    private var iconDragStartRawY: Float = 0f
    private var iconDragStartX: Int = 0
    private var iconDragStartY: Int = 0
    private var iconDragMoved: Boolean = false
    // Coalesce per-event updateViewLayout into one Binder RPC per vsync. Without
    // this, touch can fire 240+ Hz on flagships and each updateViewLayout is a
    // round-trip to WindowManagerService.
    private var iconDragFramePending: Boolean = false
    private val iconDragFrameCallback = Choreographer.FrameCallback {
        iconDragFramePending = false
        val lp = params
        val r = root
        val wm = hostWindowManager
        if (lp != null && r != null && wm != null && r.isAttachedToWindow &&
            lp.width != WindowManager.LayoutParams.MATCH_PARENT) {
            lp.x = iconX
            lp.y = iconY
            runCatching { wm.updateViewLayout(r, lp) }
                .onFailure { Log.w(TAG, "icon drag updateViewLayout failed", it) }
        }
    }

    fun setBypassListener(l: BypassToggleListener) { bypassListener = l }
    fun setStopOverlayListener(l: StopOverlayListener) { stopListener = l }
    fun setFpsCounterListener(l: FpsCounterListener) { fpsCounterListener = l }
    fun setFrameGraphListener(l: FrameGraphListener) { frameGraphListener = l }
    fun setLiveParamsListener(l: LiveParamsListener) { liveParamsListener = l }
    fun setFindSettingsListener(l: () -> Unit) { findSettings = l }
    /** The floating icon rests in the lower half of the screen. */
    fun iconInLowerHalf(): Boolean =
        entryMode == OverlayMode.ICON_BUTTON && root != null && iconY + iconSizePx / 2 > screenH / 2

    fun setLowFpsSource(source: () -> Int) { lowFpsSource = source }
    fun setGameFpsSource(source: () -> Int) { gameFpsSource = source }

    /** Puts the outcome of Find my settings in the menu. */
    fun showFoundSettings(r: SettingsFinder.Result) {
        menu.showFound(r)
        rebuildPanel()
        if (progress > 0.5f) menu.onOpened()
    }

    fun setInitialFpsCounterState(enabled: Boolean) { fpsCounterOn = enabled }
    fun setInitialFrameGraphState(enabled: Boolean) { frameGraphOn = enabled }

    /**
     * The whole display, in its current rotation. The app's own display metrics can leave out the
     * status and navigation bars, which put the bottom edge too high up in a fullscreen game.
     */
    private fun displaySize(): Pair<Int, Int> {
        val wm = hostWindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            runCatching { wm.maximumWindowMetrics.bounds }.getOrNull()
                ?.takeIf { it.width() > 0 && it.height() > 0 }
                ?.let { return it.width() to it.height() }
        }
        val dm = ctx.resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    fun show() {
        if (root != null) return

        // Match OverlayManager's host choice — they MUST live in the same
        // layer family or the drawer disappears behind the capture overlay.
        // See OverlayManager.show() for the trusted-overlay rationale.
        val prefs = LsfgPreferences(ctx).load()
        val a11y = LsfgAccessibilityService.instance
        val useTrusted = (prefs.trustedOverlay || prefs.touchMode) && a11y != null
        val hostCtx: Context = if (useTrusted) a11y!! else ctx
        val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        hostWindowManager = wm

        val (w, h) = displaySize()
        screenW = w
        screenH = h
        edgeStripWidthPx = dp(16)
        handleWidthPx = dp(5)
        handleHeightPx = dp(68)
        iconSizePx = dp(prefs.iconSizeDp)
        iconRestAlpha = prefs.iconOpacity
        iconAlpha = iconRestAlpha
        iconFadeWhenIdle = prefs.iconFadeWhenIdle
        hideIconWithController = prefs.hideIconWithController
        shortcutSeen = LsfgPreferences(ctx).shortcutSeen()
        // The drawer handle's edge is a setting; the icon starts on the right and can be dragged.
        drawerEdge = if (entryMode == OverlayMode.DRAWER) prefs.drawerEdge else DrawerEdge.RIGHT
        // Initial icon position: stick it to the right edge, vertically centred.
        iconX = screenW - iconSizePx - dp(8)
        iconY = (screenH - iconSizePx) / 2

        val layoutType = when {
            useTrusted -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else -> @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        }

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        // Start narrow so only the entry affordance captures touches. When the user opens
        // the panel we expand to MATCH_PARENT so scrim + panel can be laid out across the
        // whole screen.
        val lp = WindowManager.LayoutParams(
            collapsedWindowWidth(),
            collapsedWindowHeight(),
            layoutType,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = collapsedWindowGravity()
            x = if (entryMode == OverlayMode.ICON_BUTTON) iconX else 0
            y = if (entryMode == OverlayMode.ICON_BUTTON) iconY else 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        params = lp

        val rootLayout = FrameLayout(ctx)
        root = rootLayout

        // Catches a tap next to the menu, which closes it. With the bar it stays clear, so the
        // picture can be judged while its settings change; the original menu darkens the game.
        val scrimView = View(ctx).apply {
            if (classic) setBackgroundColor(0xFF000000.toInt())
            alpha = 0f
            visibility = View.GONE
            setOnClickListener { animateTo(0f) }
        }
        scrim = scrimView
        rootLayout.addView(
            scrimView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        val panelView = buildPanel()
        panelContainer = panelView
        panelView.visibility = View.GONE
        applyPanelProgress(panelView, 0f)
        rootLayout.addView(
            panelView,
            panelLayoutParams(),
        )

        if (entryMode == OverlayMode.DRAWER) {
            val handle = HandleView(ctx).apply {
                isClickable = false
                isFocusable = false
            }
            handleView = handle
            rootLayout.addView(
                handle,
                handleLayoutParams(),
            )
            attachEdgeSwipeBehavior(rootLayout)
            startHandlePulse()
        } else {
            val icon = buildIconButton()
            iconButton = icon
            rootLayout.addView(icon, iconButtonLayoutParams())
            attachIconButtonBehavior(icon)
            icon.alpha = iconAlpha
        }

        runCatching { wm.addView(rootLayout, lp) }
            .onFailure { Log.w(TAG, "addView failed", it) }
        active = this
        if (entryMode == OverlayMode.ICON_BUTTON) {
            showPausedLook(!prefs.lsfgEnabled)
            scheduleIconFade()
        }
        mainHandler.post(statusCheck)
    }

    fun hide() {
        val r = root ?: return
        if (active === this) active = null
        mainHandler.removeCallbacksAndMessages(null)
        val wm = hostWindowManager
        settleAnimator?.cancel()
        settleAnimator = null
        handlePulseAnimator?.cancel()
        handlePulseAnimator = null
        if (wm != null) {
            runCatching { wm.removeView(r) }
                .onFailure { Log.w(TAG, "removeView failed", it) }
        }
        root = null
        handleView = null
        iconButton = null
        scrim = null
        panelContainer = null
        params = null
        hostWindowManager = null
        expanded = false
        progress = 0f
    }

    // --- panel ---------------------------------------------------------------------------

    private val host = object : InGameMenu.Host {
        override fun paramsChanged() { liveParamsListener?.onParamsChanged() }
        override fun setPaused(paused: Boolean) {
            bypassListener?.onBypassChanged(paused)
            showPausedLook(paused)
        }
        override fun setFpsCounter(on: Boolean) {
            this@SettingsDrawerOverlay.fpsCounterOn = on
            fpsCounterListener?.onFpsCounterChanged(on)
        }
        override fun setFrameGraph(on: Boolean) {
            this@SettingsDrawerOverlay.frameGraphOn = on
            frameGraphListener?.onFrameGraphChanged(on)
        }
        override fun setIconOpacity(alpha: Float) {
            LsfgPreferences(ctx).setIconOpacity(alpha)
            iconRestAlpha = alpha
            iconAlpha = alpha
        }
        override fun setIconSize(dp: Int) {
            LsfgPreferences(ctx).setIconSizeDp(dp)
            iconSizePx = dp(dp)
            snapIconToEdge()
            iconButton?.layoutParams = iconButtonLayoutParams()
        }
        override fun setIconFade(on: Boolean) {
            LsfgPreferences(ctx).setIconFadeWhenIdle(on)
            iconFadeWhenIdle = on
        }
        override fun setIconHide(on: Boolean) {
            LsfgPreferences(ctx).setHideIconWithController(on)
            hideIconWithController = on
        }
        override fun setHandleEdge(edge: DrawerEdge) {
            LsfgPreferences(ctx).setDrawerEdge(edge)
            drawerEdge = edge
            relayoutForCurrentDisplay()
            rebuildPanel()
        }
        override fun startFinder() { findSettings?.invoke() }
        override fun endSession() { stopListener?.onStopOverlay() }
        override fun close() = animateTo(0f)
        override fun rebuild() = rebuildPanel()
        override fun shortcutText() = this@SettingsDrawerOverlay.shortcutText()
        override fun lowFps() = lowFpsSource()
        override fun gameFps() = gameFpsSource()
        override val fpsCounterOn get() = this@SettingsDrawerOverlay.fpsCounterOn
        override val frameGraphOn get() = this@SettingsDrawerOverlay.frameGraphOn
        override val iconMode get() = entryMode == OverlayMode.ICON_BUTTON
        @Suppress("DEPRECATION")
        override val refreshHz get() = (hostWindowManager?.defaultDisplay?.refreshRate ?: 60f).roundToInt()
    }

    /** The user's choice in Settings. It is read once, so it can't change under an open menu. */
    private val classic = LsfgPreferences(ctx).menuStyle() == MenuStyle.CLASSIC
    private val menu: InGameMenu = if (classic) SideMenu(ctx, host) else ControlBar(ctx, host)

    private fun buildPanel(): View = menu.build(space())

    /** At the bottom, or at the top when that is where the menu was opened from. */
    private fun space(): InGameMenu.Space {
        val atTop = drawerEdge == DrawerEdge.TOP
        val (w, h) = if (screenW > 0) screenW to screenH else displaySize()
        val wm = hostWindowManager
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || wm == null) return InGameMenu.Space(w, h, atTop = atTop)
        val i = runCatching {
            wm.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.statusBars())
        }.getOrNull() ?: return InGameMenu.Space(w, h, atTop = atTop)
        return InGameMenu.Space(w, h, i.left, i.right, if (atTop) i.top else 0, if (atTop) 0 else i.bottom, atTop)
    }

    // --- drawer state / animation -------------------------------------------------------

    private fun attachEdgeSwipeBehavior(strip: View) {
        val slop = dp(8)
        strip.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // A bare touch on the strip is not enough to expand the window — we wait
                    // until ACTION_MOVE crosses the slop threshold. Keeping the window at
                    // `edgeStripWidthPx` while only a tap is in flight avoids forcing the
                    // compositor to blend a full-screen overlay on top of the running game.
                    dragStartX = ev.rawX
                    dragStartY = ev.rawY
                    dragStartProgress = progress
                    dragActive = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaPx = dragDeltaTowardCenter(ev)
                    if (!dragActive && kotlin.math.abs(deltaPx) > slop) {
                        dragActive = true
                        settleAnimator?.cancel()
                        // Only now that the user is really dragging do we expand the window
                        // so the panel can be laid out across the screen.
                        if (!expanded) expandWindow()
                    }
                    if (dragActive) {
                        val delta = deltaPx / panelTravelPx().toFloat()
                        setProgress((dragStartProgress + delta).coerceIn(0f, 1f))
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragActive) {
                        val target = if (progress > 0.45f) 1f else 0f
                        animateTo(target)
                    } else if (!expanded && progress == 0f) {
                        // Touch without drag on the collapsed strip — keep window narrow,
                        // no state change.
                        collapseWindowIfNeeded()
                    }
                    dragActive = false
                    true
                }
                else -> false
            }
        }
    }

    private fun setProgress(p: Float) {
        val wasZero = progress == 0f
        progress = p
        val panelView = panelContainer ?: return
        panelView.visibility = View.VISIBLE
        applyPanelProgress(panelView, p)
        scrim?.apply {
            visibility = if (p > 0f) View.VISIBLE else View.GONE
            alpha = if (classic) (p * 0.45f).coerceIn(0f, 1f) else 0f
        }
        val entryAlpha = (1f - p).coerceIn(0f, 1f)
        handleView?.alpha = entryAlpha
        iconButton?.alpha = entryAlpha * iconAlpha
        expanded = p >= 0.99f
        // Stop the pulse as soon as the drawer starts opening — no point burning invalidate
        // cycles on a handle the user has already grabbed. Resume when fully collapsed.
        if (entryMode == OverlayMode.DRAWER) {
            if (p > 0f && wasZero) {
                stopHandlePulse()
            } else if (p == 0f && !wasZero) {
                startHandlePulse()
            }
        }
    }

    private fun animateTo(target: Float) {
        settleAnimator?.cancel()
        val from = progress
        val duration = if (target > from) 280L else 220L
        val interpolator = if (target > from) {
            DecelerateInterpolator(1.6f)
        } else {
            AccelerateInterpolator(1.1f)
        }
        val anim = ValueAnimator.ofFloat(from, target).apply {
            this.duration = duration
            this.interpolator = interpolator
            addUpdateListener { setProgress(it.animatedValue as Float) }
        }
        settleAnimator = anim
        anim.start()
        // Cleanup after close: shrink the window back to the edge strip so touches on the
        // game area pass through again.
        if (target > 0f) {
            menu.refresh()
            anim.doOnEnd { if (progress > 0.5f) menu.onOpened() }
        }
        if (target == 0f) {
            anim.doOnEnd {
                if (progress == 0f) {
                    menu.onClosed()
                    collapseWindowIfNeeded()
                }
            }
        }
    }

    private fun expandWindow() {
        val wm = hostWindowManager ?: return
        val r = root ?: return
        if (!r.isAttachedToWindow) return
        val lp = params ?: return
        if (lp.width == WindowManager.LayoutParams.MATCH_PARENT &&
            lp.height == WindowManager.LayoutParams.MATCH_PARENT) return
        lp.width = WindowManager.LayoutParams.MATCH_PARENT
        lp.height = WindowManager.LayoutParams.MATCH_PARENT
        // In ICON_BUTTON mode the collapsed window was offset to the icon's position;
        // when expanded to fullscreen we need to reset x/y so the scrim and panel
        // cover the entire display rather than starting at the icon.
        if (entryMode == OverlayMode.ICON_BUTTON) {
            lp.x = 0
            lp.y = 0
        }
        runCatching { wm.updateViewLayout(r, lp) }
            .onFailure { Log.w(TAG, "expandWindow failed", it) }
    }

    private fun collapseWindowIfNeeded() {
        val wm = hostWindowManager ?: return
        val r = root ?: return
        if (!r.isAttachedToWindow) return
        val lp = params ?: return
        val collapsedW = collapsedWindowWidth()
        val collapsedH = collapsedWindowHeight()
        val needsResize = lp.width != collapsedW || lp.height != collapsedH
        val needsReposition = entryMode == OverlayMode.ICON_BUTTON && (lp.x != iconX || lp.y != iconY)
        if (!needsResize && !needsReposition) return
        lp.width = collapsedW
        lp.height = collapsedH
        if (entryMode == OverlayMode.ICON_BUTTON) {
            lp.x = iconX
            lp.y = iconY
        }
        scrim?.visibility = View.GONE
        panelContainer?.visibility = View.GONE
        runCatching { wm.updateViewLayout(r, lp) }
            .onFailure { Log.w(TAG, "collapseWindowIfNeeded failed", it) }
        iconHidden = false
        updateIconHidden()
        scheduleIconFade()
    }

    // --- icon: fade, pause, hiding with a controller ---------------------------------------

    private fun animateIconAlpha(to: Float) {
        iconAlpha = to
        if (progress == 0f) iconButton?.animate()?.alpha(to)?.setDuration(400)?.start()
    }

    private fun wakeIcon() {
        mainHandler.removeCallbacks(fadeIcon)
        iconButton?.animate()?.cancel()
        iconAlpha = iconRestAlpha
        if (progress == 0f) iconButton?.alpha = iconRestAlpha
    }

    private fun scheduleIconFade() {
        mainHandler.removeCallbacks(fadeIcon)
        if (iconFadeWhenIdle && entryMode == OverlayMode.ICON_BUTTON) mainHandler.postDelayed(fadeIcon, IDLE_FADE_MS)
    }

    /** Pauses or resumes frame generation without opening the menu. */
    private fun togglePause() {
        val prefs = LsfgPreferences(ctx)
        val on = !prefs.load().lsfgEnabled
        prefs.setLsfgEnabled(on)
        bypassListener?.onBypassChanged(!on)
        menu.showPaused(!on)
        showPausedLook(!on)
        iconButton?.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        Toast.makeText(ctx, if (on) "Frame generation on" else "Frame generation paused. Hold the icon to resume.", Toast.LENGTH_SHORT).show()
    }

    /** A grey icon while frame generation is paused. */
    private fun showPausedLook(paused: Boolean) {
        iconImage?.colorFilter = if (paused) android.graphics.ColorMatrixColorFilter(
            android.graphics.ColorMatrix().apply { setSaturation(0f) },
        ) else null
    }

    /**
     * With "Hide with a controller" the icon goes away while a controller is connected, but only
     * once L3 + R3 has worked and its buttons can be read now, so the menu can always be opened.
     */
    private fun updateIconHidden() {
        val r = root ?: return
        if (entryMode != OverlayMode.ICON_BUTTON || progress > 0f) return
        val hide = hideIconWithController && shortcutSeen && shortcutReady() && Controllers.connected()
        if (hide == iconHidden) return
        iconHidden = hide
        r.visibility = if (hide) View.INVISIBLE else View.VISIBLE
        val lp = params ?: return
        lp.flags = if (hide) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        runCatching { hostWindowManager?.updateViewLayout(r, lp) }
    }

    private fun shortcutReady() = ControllerShortcut.controllers > 0 || LsfgAccessibilityService.instance != null

    /** What the shortcut needs next, or what it sees right now. */
    private fun shortcutText(): String {
        val c = ControllerShortcut
        return when {
            !c.watching && LsfgAccessibilityService.instance == null ->
                when {
                    ShizukuNeed.controllerShortcut(ctx) -> "Hides it while you play with a controller."
                    hideIconWithController -> "Connecting to Shizuku…"
                    else -> "Hides it while you play with a controller. L3 + R3 then opens this menu."
                }
            c.watching && c.controllers == 0 && c.error.isNotEmpty() -> "Can't read the controller: ${c.error}"
            !shortcutReady() -> "No controller found. Connect one to use the shortcut."
            c.l3 || c.r3 -> "Pressed: " + listOfNotNull("L3".takeIf { c.l3 }, "R3".takeIf { c.r3 }).joinToString(" + ")
            !shortcutSeen -> "Try it now: press both sticks in (L3 + R3) and hold. The icon can hide once that has worked."
            else -> "Hold L3 + R3 (press both sticks in) to open or close this menu."
        }
    }

    fun onShortcutChanged() {
        if (progress > 0f) menu.refresh()
        updateIconHidden()
    }

    /** L3 + R3 held on a controller: open the menu, or close it. */
    fun toggleFromController() {
        if (root == null) return
        if (!shortcutSeen) {
            shortcutSeen = true
            LsfgPreferences(ctx).setShortcutSeen()
        }
        if (progress > 0.5f) {
            animateTo(0f)
            return
        }
        val r = root ?: return
        if (iconHidden) {
            iconHidden = false
            r.visibility = View.VISIBLE
            params?.let { lp ->
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                runCatching { hostWindowManager?.updateViewLayout(r, lp) }
            }
        }
        expandWindow()
        animateTo(1f)
    }

    /** Rebuilds the menu so it shows settings changed all at once, as by a preset. */
    private fun rebuildPanel() {
        val r = root ?: return
        val old = panelContainer ?: return
        val index = r.indexOfChild(old)
        r.removeView(old)
        val fresh = buildPanel()
        panelContainer = fresh
        r.addView(fresh, index, panelLayoutParams())
        fresh.visibility = if (progress > 0f) View.VISIBLE else View.GONE
        applyPanelProgress(fresh, progress)
    }

    /**
     * Re-reads display metrics, recomputes panel/icon dimensions and re-applies
     * layout params after a screen rotation or display configuration change.
     *
     * Without this, after rotating the device:
     *   - in ICON_BUTTON mode the icon ends up off-screen (the cached
     *     `iconX/iconY` reference the pre-rotation extents);
     *   - in DRAWER mode the panel is sized to the wrong axis, so it appears
     *     empty / clipped — that is the "non si vede più il drawer" symptom.
     *
     * Posted to the view's main-thread looper because WindowManager rejects
     * updateViewLayout calls from a binder thread on some OEMs.
     */
    fun onDisplayConfigurationChanged() {
        val r = root ?: return
        r.post {
            relayoutForCurrentDisplay()
        }
    }

    private fun relayoutForCurrentDisplay() {
        val wm = hostWindowManager ?: return
        val r = root ?: return
        if (!r.isAttachedToWindow) return
        val lp = params ?: return

        // Stop any in-flight slide animation — the dimensions it was animating
        // toward are about to be invalidated.
        settleAnimator?.cancel()
        settleAnimator = null

        val (newW, newH) = displaySize()
        if (newW <= 0 || newH <= 0) return
        val sizeChanged = newW != screenW || newH != screenH
        screenW = newW
        screenH = newH

        // ICON_BUTTON: back against its edge, inside the new screen bounds.
        if (entryMode == OverlayMode.ICON_BUTTON && sizeChanged) {
            snapIconToEdge()
        }

        // The bar has another layout on a narrow screen than on a wide one.
        if (sizeChanged) rebuildPanel()
        // Same for the drawer handle pill — its preferred size depends on
        // whether the active edge is vertical or horizontal.
        handleView?.layoutParams = handleLayoutParams()
        handleView?.invalidate()

        // Reset the WindowManager params to match the current state (collapsed
        // vs expanded, icon vs drawer).
        if (lp.width == WindowManager.LayoutParams.MATCH_PARENT &&
            lp.height == WindowManager.LayoutParams.MATCH_PARENT) {
            // Expanded: nothing to resize, the panel itself was rebuilt above.
        } else {
            lp.width = collapsedWindowWidth()
            lp.height = collapsedWindowHeight()
            lp.gravity = collapsedWindowGravity()
            if (entryMode == OverlayMode.ICON_BUTTON) {
                lp.x = iconX
                lp.y = iconY
            } else {
                lp.x = 0
                lp.y = 0
            }
        }
        runCatching { wm.updateViewLayout(r, lp) }
            .onFailure { Log.w(TAG, "relayoutForCurrentDisplay updateViewLayout failed", it) }
        Log.i(TAG, "Drawer relayout for ${newW}x${newH}")
    }

    private fun startHandlePulse() {
        handlePulseAnimator?.cancel()
        // The pulse is decorative. It only exists to make the edge handle findable while
        // collapsed, so we keep it running with a slow duration and stop it entirely once
        // the user starts interacting with the drawer — during a session the compositor
        // would otherwise re-blend an overlay layer on every pulse frame even though
        // nothing else on screen has changed.
        val anim = ValueAnimator.ofFloat(0.72f, 1f).apply {
            duration = 3200
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val v = it.animatedValue as Float
                handleView?.setGlow(v)
            }
        }
        handlePulseAnimator = anim
        anim.start()
    }

    private fun stopHandlePulse() {
        handlePulseAnimator?.cancel()
        handlePulseAnimator = null
        handleView?.setGlow(1f)
    }

    // --- small helpers ------------------------------------------------------------------

    private fun dp(v: Int): Int {
        return (v * ctx.resources.displayMetrics.density).toInt()
    }

    private fun isVerticalEdge(): Boolean =
        drawerEdge == DrawerEdge.LEFT || drawerEdge == DrawerEdge.RIGHT

    private fun collapsedWindowWidth(): Int = when (entryMode) {
        OverlayMode.ICON_BUTTON -> iconSizePx
        OverlayMode.DRAWER ->
            if (isVerticalEdge()) edgeStripWidthPx else WindowManager.LayoutParams.MATCH_PARENT
    }

    private fun collapsedWindowHeight(): Int = when (entryMode) {
        OverlayMode.ICON_BUTTON -> iconSizePx
        OverlayMode.DRAWER ->
            if (isVerticalEdge()) WindowManager.LayoutParams.MATCH_PARENT else edgeStripWidthPx
    }

    private fun collapsedWindowGravity(): Int = when (entryMode) {
        OverlayMode.ICON_BUTTON -> Gravity.TOP or Gravity.START
        OverlayMode.DRAWER -> when (drawerEdge) {
            DrawerEdge.LEFT -> Gravity.TOP or Gravity.START
            DrawerEdge.RIGHT -> Gravity.TOP or Gravity.END
            DrawerEdge.TOP -> Gravity.TOP or Gravity.START
            DrawerEdge.BOTTOM -> Gravity.BOTTOM or Gravity.START
        }
    }

    /** The original menu's size along the direction it slides in. */
    private fun sidePx(): Int = minOf(dp(340), ((if (isVerticalEdge()) screenW else screenH) * 0.85f).toInt())

    /** How far a swipe from the edge has to go to open the menu. */
    private fun panelTravelPx(): Int = if (classic) sidePx().coerceAtLeast(1) else dp(180)

    private fun panelLayoutParams(): FrameLayout.LayoutParams {
        val match = FrameLayout.LayoutParams.MATCH_PARENT
        if (!classic) return FrameLayout.LayoutParams(match, FrameLayout.LayoutParams.WRAP_CONTENT, if (drawerEdge == DrawerEdge.TOP) Gravity.TOP else Gravity.BOTTOM)
        return when (drawerEdge) {
            DrawerEdge.LEFT -> FrameLayout.LayoutParams(sidePx(), match, Gravity.START)
            DrawerEdge.RIGHT -> FrameLayout.LayoutParams(sidePx(), match, Gravity.END)
            DrawerEdge.TOP -> FrameLayout.LayoutParams(match, sidePx(), Gravity.TOP)
            DrawerEdge.BOTTOM -> FrameLayout.LayoutParams(match, sidePx(), Gravity.BOTTOM)
        }
    }

    private fun handleLayoutParams(): FrameLayout.LayoutParams =
        if (isVerticalEdge()) {
            FrameLayout.LayoutParams(
                handleWidthPx + dp(8),
                handleHeightPx,
                Gravity.CENTER_VERTICAL or
                    (if (drawerEdge == DrawerEdge.LEFT) Gravity.START else Gravity.END),
            )
        } else {
            FrameLayout.LayoutParams(
                handleHeightPx,
                handleWidthPx + dp(8),
                Gravity.CENTER_HORIZONTAL or
                    (if (drawerEdge == DrawerEdge.TOP) Gravity.TOP else Gravity.BOTTOM),
            )
        }

    // --- Icon button entry mode --------------------------------------------------------

    /**
     * Floating circular icon (LSFG app icon on a translucent disc) used as the entry
     * affordance for the in-game settings panel when [entryMode] == ICON_BUTTON.
     */
    private fun buildIconButton(): View {
        val container = FrameLayout(ctx).apply {
            // The window is sized exactly to the icon, so the button just fills it.
            isClickable = true
            isFocusable = false
        }
        // Show the app launcher icon as-is (square with rounded corners),
        // matching the icon the user sees on the home screen. No disc /
        // background — the drawable already includes the rounded mask.
        val iconView = ImageView(ctx).apply {
            iconImage = this
            setImageResource(com.lsfg.android.R.drawable.lsfg_app_icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        container.addView(
            iconView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        return container
    }

    private fun iconButtonLayoutParams(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(iconSizePx, iconSizePx, Gravity.TOP or Gravity.START)

    /**
     * Puts the icon against [drawerEdge], keeping its place along that edge. Near a corner it goes
     * into the corner, so it sticks to both edges.
     */
    private fun snapIconToEdge() {
        val maxX = (screenW - iconSizePx).coerceAtLeast(0)
        val maxY = (screenH - iconSizePx).coerceAtLeast(0)
        val gap = dp(8)
        val corner = dp(56)
        iconX = when {
            drawerEdge == DrawerEdge.LEFT || (drawerEdge != DrawerEdge.RIGHT && iconX <= corner) -> gap
            drawerEdge == DrawerEdge.RIGHT || iconX >= maxX - corner -> maxX - gap
            else -> iconX
        }.coerceIn(0, maxX)
        iconY = when {
            drawerEdge == DrawerEdge.TOP || (drawerEdge != DrawerEdge.BOTTOM && iconY <= corner) -> gap
            drawerEdge == DrawerEdge.BOTTOM || iconY >= maxY - corner -> maxY - gap
            else -> iconY
        }.coerceIn(0, maxY)
        LsfgLog.i(TAG, "icon at $drawerEdge ($iconX, $iconY) on ${screenW}x$screenH")
    }

    /**
     * Touch-handling for the floating icon: drag to reposition (the WindowManager
     * lp.x/lp.y get updated live), tap (no significant movement) to open the panel.
     * After release we snap to whichever of the four screen edges the icon is closest
     * to so it doesn't end up floating mid-screen, and we update [drawerEdge] so the
     * panel slides in from that same side.
     */
    private fun attachIconButtonBehavior(icon: View) {
        val touchSlop = dp(8)
        icon.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    wakeIcon()
                    longPressDone = false
                    mainHandler.postDelayed(longPress, LONG_PRESS_MS)
                    iconDragStartRawX = ev.rawX
                    iconDragStartRawY = ev.rawY
                    iconDragStartX = iconX
                    iconDragStartY = iconY
                    iconDragMoved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - iconDragStartRawX
                    val dy = ev.rawY - iconDragStartRawY
                    if (!iconDragMoved && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        iconDragMoved = true
                    }
                    if (iconDragMoved) {
                        mainHandler.removeCallbacks(longPress)
                        iconX = (iconDragStartX + dx.toInt()).coerceIn(0, (screenW - iconSizePx).coerceAtLeast(0))
                        iconY = (iconDragStartY + dy.toInt()).coerceIn(0, (screenH - iconSizePx).coerceAtLeast(0))
                        if (!iconDragFramePending) {
                            iconDragFramePending = true
                            Choreographer.getInstance().postFrameCallback(iconDragFrameCallback)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPress)
                    scheduleIconFade()
                    if (longPressDone && !iconDragMoved) {
                        // Held to pause or resume; don't open the menu as well.
                        longPressDone = false
                    } else if (iconDragMoved) {
                        // Cancel any in-flight drag-frame callback so it doesn't
                        // race with the snap-to-edge updateViewLayout below.
                        if (iconDragFramePending) {
                            Choreographer.getInstance().removeFrameCallback(iconDragFrameCallback)
                            iconDragFramePending = false
                        }
                        // Snap to the nearest of the four edges; the panel slides in from there.
                        val centerX = iconX + iconSizePx / 2
                        val centerY = iconY + iconSizePx / 2
                        drawerEdge = listOf(
                            DrawerEdge.LEFT to centerX,
                            DrawerEdge.RIGHT to screenW - centerX,
                            DrawerEdge.TOP to centerY,
                            DrawerEdge.BOTTOM to screenH - centerY,
                        ).minByOrNull { it.second }?.first ?: DrawerEdge.RIGHT
                        snapIconToEdge()
                        // At the top edge the menu opens at the top.
                        rebuildPanel()
                        val lp = params
                        val r = root
                        val wm = hostWindowManager
                        if (lp != null && r != null && wm != null && r.isAttachedToWindow &&
                            lp.width != WindowManager.LayoutParams.MATCH_PARENT) {
                            lp.x = iconX
                            lp.y = iconY
                            runCatching { wm.updateViewLayout(r, lp) }
                                .onFailure { Log.w(TAG, "icon snap updateViewLayout failed", it) }
                        }
                    } else {
                        // Tap — open the panel.
                        if (!expanded) {
                            expandWindow()
                            animateTo(1f)
                        }
                    }
                    iconDragMoved = false
                    true
                }
                else -> false
            }
        }
    }

    private fun dragDeltaTowardCenter(ev: MotionEvent): Float = when (drawerEdge) {
        DrawerEdge.LEFT -> ev.rawX - dragStartX
        DrawerEdge.RIGHT -> dragStartX - ev.rawX
        DrawerEdge.TOP -> ev.rawY - dragStartY
        DrawerEdge.BOTTOM -> dragStartY - ev.rawY
    }

    /** The bar slides in from the bottom or the top, the original menu from the side of the icon. */
    private fun applyPanelProgress(panelView: View, p: Float) {
        panelView.translationX = 0f
        panelView.translationY = 0f
        if (classic) {
            val travel = (1f - p) * sidePx()
            when (drawerEdge) {
                DrawerEdge.LEFT -> panelView.translationX = -travel
                DrawerEdge.RIGHT -> panelView.translationX = travel
                DrawerEdge.TOP -> panelView.translationY = -travel
                DrawerEdge.BOTTOM -> panelView.translationY = travel
            }
            return
        }
        val travel = (if (panelView.height > 0) panelView.height else dp(120)) * (1f - p)
        panelView.translationY = if (drawerEdge == DrawerEdge.TOP) -travel else travel
        panelView.alpha = p.coerceIn(0f, 1f)
    }

    // --- handle view -------------------------------------------------------------------

    private inner class HandleView(ctx: Context) : View(ctx) {
        private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var glow: Float = 1f
        private var shader: LinearGradient? = null

        fun setGlow(v: Float) {
            if (glow == v) return
            glow = v
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            // Build the gradient shader once per size change instead of every draw.
            if (isVerticalEdge()) {
                val pillWidth = handleWidthPx.toFloat()
                val pillHeight = handleHeightPx.toFloat()
                val right = if (drawerEdge == DrawerEdge.LEFT) {
                    dp(4).toFloat() + pillWidth
                } else {
                    w.toFloat() - dp(4)
                }
                val left = right - pillWidth
                val top = (h.toFloat() - pillHeight) / 2f
                val bottom = top + pillHeight
                shader = LinearGradient(
                    left, top, left, bottom,
                    COLOR_PRIMARY, COLOR_ACCENT_DEEP,
                    Shader.TileMode.CLAMP,
                )
            } else {
                val pillWidth = handleHeightPx.toFloat()
                val pillHeight = handleWidthPx.toFloat()
                val left = (w.toFloat() - pillWidth) / 2f
                val right = left + pillWidth
                val top = if (drawerEdge == DrawerEdge.TOP) {
                    dp(4).toFloat()
                } else {
                    h.toFloat() - dp(4) - pillHeight
                }
                val bottom = top + pillHeight
                shader = LinearGradient(
                    left, top, right, top,
                    COLOR_PRIMARY, COLOR_ACCENT_DEEP,
                    Shader.TileMode.CLAMP,
                )
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            pillPaint.shader = shader
            pillPaint.alpha = (255 * glow).toInt().coerceIn(120, 255)
            val w = width.toFloat()
            val h = height.toFloat()
            val pillWidth = if (isVerticalEdge()) handleWidthPx.toFloat() else handleHeightPx.toFloat()
            val pillHeight = if (isVerticalEdge()) handleHeightPx.toFloat() else handleWidthPx.toFloat()
            val left = when {
                isVerticalEdge() && drawerEdge == DrawerEdge.LEFT -> dp(4).toFloat()
                isVerticalEdge() -> w - dp(4) - pillWidth
                else -> (w - pillWidth) / 2f
            }
            val top = when {
                !isVerticalEdge() && drawerEdge == DrawerEdge.TOP -> dp(4).toFloat()
                !isVerticalEdge() -> h - dp(4) - pillHeight
                else -> (h - pillHeight) / 2f
            }
            val right = left + pillWidth
            val bottom = top + pillHeight
            val radius = minOf(pillWidth, pillHeight) / 2f
            canvas.drawRoundRect(left, top, right, bottom, radius, radius, pillPaint)
        }
    }

    // Kotlin-idiomatic wrapper for Animator.addListener { onEnd }.
    private inline fun android.animation.Animator.doOnEnd(crossinline action: () -> Unit) {
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                action()
            }
        })
    }

    companion object {
        /** The menu of the running session, for the controller shortcut. */
        @Volatile
        var active: SettingsDrawerOverlay? = null
            private set
        private const val IDLE_FADE_MS = 4000L
        private const val IDLE_ALPHA_FACTOR = 0.35f
        private const val LONG_PRESS_MS = 600L
        private const val TAG = "SettingsDrawer"

        // Brand palette (matches ui/theme/Color.kt dark scheme)
        private const val COLOR_PRIMARY = 0xFF7FE3FF.toInt()
        private const val COLOR_ACCENT_DEEP = 0xFF4AA8CC.toInt()
    }
}
