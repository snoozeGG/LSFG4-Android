package com.lsfg.android.session

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.lsfg.android.prefs.DrawerEdge
import com.lsfg.android.prefs.LsfgPreferences
import com.lsfg.android.ui.components.Model
import com.lsfg.android.ui.components.model
import com.lsfg.android.ui.components.setModel
import com.lsfg.android.prefs.PacingDefaults
import com.lsfg.android.prefs.PacingPreset
import com.lsfg.android.prefs.VsyncRefreshOverride
import com.lsfg.android.prefs.FpsCounterStyle
import com.lsfg.android.prefs.QuickPreset
import com.lsfg.android.prefs.ScreenCorner
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * The original in-game menu: one scrolling panel that slides in from the side of the icon or the
 * edge handle. The other style is [ControlBar].
 */
class SideMenu(private val ctx: Context, private val host: InGameMenu.Host) : InGameMenu {

    private var frameGenSwitch: Switch? = null
    private var shortcutHint: TextView? = null
    private var solidTouchHint: TextView? = null
    private var keepRateHint: TextView? = null
    private var lowFpsHint: TextView? = null
    private var timingStatus: TextView? = null
    private var textFixStatus: TextView? = null
    private var gpuPriorityHint: TextView? = null
    private var foundSettings: SettingsFinder.Result? = null
    private var findSettingsBox: View? = null
    private var foundUnseen = false
    private val handler = Handler(Looper.getMainLooper())
    /** How to close the open section of each parent; only one is open at a time. */
    private val openSections = HashMap<LinearLayout, () -> Unit>()
    /** Swaps the switches that need Shizuku for a tag, and back. */
    private val locks = ArrayList<() -> Unit>()
    override fun refresh() {
        locks.forEach { it() }
        keepRateHint?.text = keepRateText()
        solidTouchHint?.text = solidTouchText()
        shortcutHint?.text = shortcutLine()
        refreshLowFpsHint()
        refreshTimingHint()
        refreshTextFixStatus()
        refreshGpuPriorityHint()
    }

    override fun showPaused(paused: Boolean) {
        frameGenSwitch?.let { if (it.isChecked == paused) it.isChecked = !paused }
    }

    override fun showFound(r: SettingsFinder.Result) {
        foundSettings = r
        foundUnseen = true
    }

    override fun onOpened() = bringFoundIntoView()

    override fun build(space: InGameMenu.Space): View {
        locks.clear()
        openSections.clear()
        val prefs = LsfgPreferences(ctx)
        val initial = prefs.load()

        // Outer container holds the rounded panel plus a small floating margin on the right
        // so the panel does not touch the screen edge (gives it a card/sheet feel).
        val container = FrameLayout(ctx).apply {
            setPadding(0, dp(12), dp(12), dp(12))
            isClickable = true // absorb taps so they don't bubble to scrim
        }

        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            background = buildPanelBackground()
        }

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }

        // Header
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(brandMark())
        header.addView(
            TextView(ctx).apply {
                text = ctx.getString(com.lsfg.android.R.string.app_name)
                setTextColor(COLOR_ON_SURFACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
                val lp = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { leftMargin = dp(10) }
                layoutParams = lp
            },
        )
        val closeBtn = ImageView(ctx).apply {
            setImageDrawable(crossDrawable())
            val sz = dp(36)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { host.close() }
        }
        header.addView(closeBtn)
        panel.addView(header)

        panel.addView(sectionSpacer(12))

        // ---- Frame Generation (expanded by default so drawer shows content on first open) ----
        val frameGenSection = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val fixedBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val adaptiveBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(frameGenSection)

        frameGenSection.addView(switchRow(
            label = "Frame generation",
            initial = initial.lsfgEnabled,
        ) {
            Log.i(TAG, "live: lsfgEnabled=$it")
            prefs.setLsfgEnabled(it)
            // Invert for the bypass plumbing: on = frame gen active, off = bypass raw capture.
            host.setPaused(!it)
        }.also { frameGenSwitch = (it as LinearLayout).getChildAt(1) as Switch })
        frameGenSection.addView(hint("Hold the floating icon to pause or resume."))

        frameGenSection.addView(hint("").also { lowFpsHint = it })
        refreshLowFpsHint()

        frameGenSection.addView(presetRow(prefs))

        val lsfg4Available = DllReport.load(File(ctx.filesDir, "spirv"))?.lsfg40Translated == true
        frameGenSection.addView(segmentedRow(
            initial = initial.model(lsfg4Available),
            options = listOfNotNull(
                (Model.Lsfg4 to "LSFG 4").takeIf { lsfg4Available },
                Model.Quality31 to "3.1",
                Model.Fast31 to "3.1 Fast",
            ),
        ) {
            Log.i(TAG, "live: model=$it")
            prefs.setModel(it)
            paramsChanged()
        })
        frameGenSection.addView(sectionSpacer(8))

        val multiplierValue = TextView(ctx).apply {
            setTextColor(COLOR_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
            text = "${initial.multiplier}×"
        }
        frameGenSection.addView(segmentedRow(
            initial = initial.adaptiveEnabled,
            options = listOf(false to "Fixed", true to "Adaptive"),
        ) {
            Log.i(TAG, "live: adaptive=$it")
            prefs.setAdaptiveEnabled(it)
            fixedBox.visibility = if (it) View.GONE else View.VISIBLE
            adaptiveBox.visibility = if (it) View.VISIBLE else View.GONE
            paramsChanged()
        })
        frameGenSection.addView(fixedBox)
        frameGenSection.addView(adaptiveBox)
        buildAdaptiveControls(adaptiveBox, prefs, initial)
        fixedBox.visibility = if (initial.adaptiveEnabled) View.GONE else View.VISIBLE
        adaptiveBox.visibility = if (initial.adaptiveEnabled) View.VISIBLE else View.GONE
        fixedBox.addView(
            sliderRow(
                labelText = "Frame multiplier",
                valueView = multiplierValue,
            ),
        )
        fixedBox.addView(SeekBar(ctx).apply {
            max = 6
            progress = (initial.multiplier - 2).coerceIn(0, 6)
            progressDrawable = buildSeekTrack()
            thumb = buildSeekThumb()
            splitTrack = false
            var dragging = false
            var pendingMultiplier = initial.multiplier
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    val m = (p + 2).coerceIn(2, 8)
                    multiplierValue.text = "${m}×"
                    if (fromUser) {
                        pendingMultiplier = m
                        // Tap (not drag) fires only onProgressChanged — write prefs +
                        // trigger reinit immediately. During drag we coalesce both the
                        // pref write and the reinit to onStopTrackingTouch to avoid
                        // 60×/sec SharedPreferences writes (lock + async fsync).
                        if (!dragging) {
                            prefs.setMultiplier(m)
                            Log.i(TAG, "live: multiplier tap → $m")
                            paramsChanged()
                        }
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { dragging = true }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    dragging = false
                    prefs.setMultiplier(pendingMultiplier)
                    Log.i(TAG, "live: multiplier release → $pendingMultiplier")
                    paramsChanged()
                }
            })
        })

        frameGenSection.addView(sectionSpacer(10))

        val flowValue = TextView(ctx).apply {
            setTextColor(COLOR_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
            text = "%.2f".format(initial.flowScale)
        }
        frameGenSection.addView(
            sliderRow(
                labelText = "Motion detail (flow scale)",
                valueView = flowValue,
            ),
        )
        frameGenSection.addView(SeekBar(ctx).apply {
            max = 15
            progress = ((initial.flowScale - 0.25f) / 0.05f).toInt().coerceIn(0, 15)
            progressDrawable = buildSeekTrack()
            thumb = buildSeekThumb()
            splitTrack = false
            var dragging = false
            var pendingFlowScale = initial.flowScale
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    val f = (0.25f + p * 0.05f).coerceIn(0.25f, 1.0f)
                    flowValue.text = "%.2f".format(f)
                    if (fromUser) {
                        pendingFlowScale = f
                        if (!dragging) {
                            prefs.setFlowScale(f)
                            Log.i(TAG, "live: flowScale tap → $f")
                            paramsChanged()
                        }
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { dragging = true }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    dragging = false
                    prefs.setFlowScale(pendingFlowScale)
                    Log.i(TAG, "live: flowScale release → $pendingFlowScale")
                    paramsChanged()
                }
            })
        })

        frameGenSection.addView(sectionSpacer(6))
        // Belongs to the model and Motion detail above.
        val findBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val found = foundSettings
        if (found is SettingsFinder.Result.Found) {
            findBox.addView(hint(SettingsFinder.text(found)))
            findBox.addView(actionChipRow(listOf("Use these", "Not now")) { i ->
                foundSettings = null
                if (i == 0) {
                    Log.i(TAG, "live: found settings=${found.setting}")
                    prefs.setModel(if (found.setting.lsfg4) Model.Lsfg4 else Model.Fast31)
                    prefs.setFlowScale(found.setting.flowScale)
                    paramsChanged()
                }
                host.rebuild()
            })
        } else {
            found?.let { findBox.addView(hint(SettingsFinder.text(it))) }
            // What the test does shows once asked for.
            val explain = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            val link = linkButton(if (found == null) "Find my settings" else "Try again") {
                it.visibility = View.GONE
                explain.visibility = View.VISIBLE
            }
            explain.addView(hint("Tries a few settings in this game for up to 30 seconds. Keep moving while it runs; the picture can stutter."))
            explain.addView(actionChipRow(listOf("Start test", "Cancel")) { i ->
                explain.visibility = View.GONE
                link.visibility = View.VISIBLE
                if (i == 0) {
                    foundSettings = null
                    host.close()
                    host.startFinder()
                }
            })
            findBox.addView(link)
            findBox.addView(explain)
        }
        frameGenSection.addView(findBox)
        findSettingsBox = findBox

        // Only matters with Touch mode on.
        val solidBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initial.touchMode) View.VISIBLE else View.GONE
        }
        frameGenSection.addView(switchRow(
            label = "Touch mode",
            initial = initial.touchMode,
        ) {
            prefs.setTouchMode(it)
            solidBox.visibility = if (it) View.VISIBLE else View.GONE
            refreshSolidTouchHint()
        })
        solidBox.addView(switchRow(
            label = "No ghosting in touch mode",
            initial = prefs.solidTouch(),
            locked = { ShizukuNeed.solidTouch(ctx) },
        ) {
            prefs.setSolidTouch(it)
            refreshSolidTouchHint()
        })
        solidBox.addView(hint(solidTouchText()).also { solidTouchHint = it })
        frameGenSection.addView(solidBox)

        panel.addView(divider())

        val moreSection = collapsibleSection(panel, "MORE OPTIONS")
        if (KeepScreenRate.available(ctx)) {
            moreSection.addView(switchRow(
                label = "Keep screen at ${KeepScreenRate.highestHz(ctx)} Hz",
                initial = prefs.keepScreenRate(),
                locked = { ShizukuNeed.screenRate(ctx) },
            ) {
                Log.i(TAG, "live: keepScreenRate=$it")
                prefs.setKeepScreenRate(it)
                KeepScreenRate.onSwitched(ctx)
                keepRateHint?.text = keepRateText()
            })
            moreSection.addView(hint(keepRateText()).also { keepRateHint = it })
        }
        if (lsfg4Available) {
            moreSection.addView(switchRow(
                label = "Cleaner motion (LSFG 4, Fixed)",
                initial = initial.cleanMotion,
            ) {
                prefs.setCleanMotion(it)
                NativeBridge.setCleanMotion(it)
                refreshPresetRow()
            })
            moreSection.addView(switchRow(
                label = "Fix doubled HUD text (test)",
                initial = prefs.textFix(),
            ) {
                Log.i(TAG, "live: textFix=$it")
                prefs.setTextFix(it)
                runCatching { NativeBridge.setTextFix(it) }
                refreshTextFixStatus()
            })
            moreSection.addView(hint("Keeps still text and lines from doubling while the camera moves. Uses a bit more power."))
            moreSection.addView(hint("").also { textFixStatus = it })
            refreshTextFixStatus()
        }
        moreSection.addView(switchRow(
            label = "Remember settings for this game",
            initial = initial.perGameSettings,
        ) {
            prefs.setPerGameSettings(it)
            // Start from what is set now; changes during play are saved when the session ends.
            if (it) initial.targetPackage?.let { pkg -> prefs.saveProfile(pkg) }
        })
        moreSection.addView(switchRow(
            label = "HDR mode",
            initial = initial.hdrMode,
        ) {
            Log.i(TAG, "live: hdr=$it")
            prefs.setHdr(it)
            paramsChanged()
        })
        moreSection.addView(switchRow(
            label = "GPU priority (lower delay)",
            initial = initial.gpuPriority,
        ) {
            Log.i(TAG, "live: gpuPriority=$it")
            prefs.setGpuPriority(it)
            paramsChanged()
        })
        // The driver decides, and many refuse. Then the switch does nothing, so say it.
        moreSection.addView(hint("This phone doesn't allow it, so it has no effect here.").also { gpuPriorityHint = it })
        refreshGpuPriorityHint()
        moreSection.addView(switchRow(
            label = "Anti-artifacts",
            initial = initial.antiArtifacts,
        ) {
            Log.i(TAG, "live: antiArtifacts=$it")
            prefs.setAntiArtifacts(it)
            NativeBridge.setAntiArtifacts(it)
        })

        // FP16 frame-gen shaders — only show when the GPU supports shaderFloat16
        // and the FP16 SPIR-V cache has been populated (same gate the in-app
        // Params screen uses). Toggling requires a context re-init because
        // shader modules are bound at LSFG_3_X::initialize time, hence the
        // liveParamsListener call.
        val fp16CacheDir = File(ctx.filesDir, "spirv").absolutePath
        val fp16Available = runCatching {
            NativeBridge.isFramegenFp16Supported(fp16CacheDir)
        }.getOrDefault(false)
        if (fp16Available) {
            moreSection.addView(switchRow(
                label = "FP16 frame-gen shaders",
                initial = initial.framegenFp16,
            ) {
                Log.i(TAG, "live: framegenFp16=$it")
                prefs.setFramegenFp16(it)
                paramsChanged()
            })
        }

        panel.addView(divider())

        // ---- Pacing (separate section — was previously nested inside frame gen) ---------
        val pacingSection = collapsibleSection(panel, "PACING")
        pacingSection.addView(switchRow(
            label = "Steadier frame timing",
            initial = prefs.steadyTiming(),
        ) {
            Log.i(TAG, "live: steadyTiming=$it")
            prefs.setSteadyTiming(it)
            runCatching { NativeBridge.setSteadyTiming(it) }
            refreshTimingHint()
        })
        pacingSection.addView(hint("Can reduce small stutters at 30 fps ×2."))
        pacingSection.addView(hint("").also { timingStatus = it })
        refreshTimingHint()
        buildPacingControls(pacingSection, prefs, initial)

        panel.addView(divider())

        // ---- HUD & Overlay (FPS, frame graph, drawer edge) -----------------------------
        val hudSection = collapsibleSection(panel, "HUD & ICON")
        hudSection.addView(miniHeader("FPS counter"))
        hudSection.addView(switchRow(
            label = "Show FPS counter",
            initial = host.fpsCounterOn,
        ) {
            prefs.setFpsCounterEnabled(it)
            host.setFpsCounter(it)
        })
        hudSection.addView(segmentedRow(
            initial = initial.fpsCounterStyle,
            options = listOf(FpsCounterStyle.SIMPLE to "Simple", FpsCounterStyle.DETAILED to "Detailed"),
        ) { prefs.setFpsCounterStyle(it) })
        hudSection.addView(segmentedRow(
            initial = initial.fpsCounterCorner,
            options = ScreenCorner.values().map { it to it.label.replace(" ", "\n") },
        ) { prefs.setFpsCounterCorner(it) })
        hudSection.addView(switchRow(
            label = "Low fps notice",
            initial = prefs.lowFpsNotice(),
        ) { prefs.setLowFpsNotice(it) })
        hudSection.addView(hint("One short line, once per session, when the game itself stays under 25 fps."))
        if (host.iconMode) buildIconControls(hudSection, prefs, initial)
        hudSection.addView(switchRow(
            label = "Frame pacing graph",
            initial = host.frameGraphOn,
        ) {
            prefs.setFrameGraphEnabled(it)
            host.setFrameGraph(it)
        })
        // Only the drawer style has a handle; the floating icon is moved by dragging it.
        if (!host.iconMode) {
            hudSection.addView(miniHeader("Drawer handle"))
            hudSection.addView(drawerEdgeChipRow(initial.drawerEdge) {
                host.setHandleEdge(it)
            })
        }

        panel.addView(sectionSpacer(20))

        val stopBtn = Button(ctx).apply {
            text = "End session"
            setTextColor(COLOR_STOP_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(COLOR_STOP_BG)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), COLOR_STOP_STROKE)
            }
            setPadding(0, dp(14), 0, dp(14))
            stateListAnimator = null
            setOnClickListener { host.endSession() }
        }
        val stopLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(4) }
        panel.addView(stopBtn, stopLp)

        scroll.addView(panel, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
        ))
        container.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        ))
        return container
    }

    /** The result is further down the menu, so go there the first time. */
    private fun bringFoundIntoView() {
        if (!foundUnseen) return
        foundUnseen = false
        findSettingsBox?.let { scrollToSection(it) }
    }

    private fun refreshTimingHint() {
        val t = runCatching { NativeBridge.getScreenTiming() }.getOrNull()
        val on = LsfgPreferences(ctx).steadyTiming()
        timingStatus?.apply {
            visibility = if (on) View.VISIBLE else View.GONE
            text = ScreenTimingText.status(t, on)
            setTextColor(if (on && text.startsWith("Working")) COLOR_PRIMARY else COLOR_ON_SURFACE_MUTED)
        }
    }

    private fun refreshGpuPriorityHint() {
        val engine = runCatching { NativeBridge.getEngineStatus() }.getOrDefault("")
        val refused = LsfgPreferences(ctx).load().gpuPriority && engine.startsWith("LSFG") && " · priority" !in engine
        gpuPriorityHint?.visibility = if (refused) View.VISIBLE else View.GONE
    }

    private fun refreshTextFixStatus() {
        val line = runCatching { NativeBridge.getTextFixStatus() }.getOrDefault("")
        textFixStatus?.apply {
            visibility = if (line.isEmpty()) View.GONE else View.VISIBLE
            text = line
            setTextColor(if (line.startsWith("Working")) COLOR_PRIMARY else COLOR_ON_SURFACE_MUTED)
        }
    }

    private fun refreshLowFpsHint() {
        val fps = host.lowFps()
        lowFpsHint?.apply {
            visibility = if (fps > 0) View.VISIBLE else View.GONE
            text = "The game is running at about $fps fps. Frame generation makes motion look smoother, but doesn't improve the game's own performance. Lowering the game's graphics or resolution may help."
        }
    }

    /** The change happens in another process; look again once it had time to. */
    private fun refreshSolidTouchHint() {
        solidTouchHint?.text = solidTouchText()
        handler.postDelayed({ solidTouchHint?.text = solidTouchText() }, 700)
    }

    private val stored by lazy { LsfgPreferences(ctx) }
    private fun solidTouchText() = if (!stored.solidTouch() && ShizukuNeed.solidTouch(ctx)) ShizukuNeed.todo() else SolidTouch.status(ctx)
    private fun keepRateText() = if (!stored.keepScreenRate() && ShizukuNeed.screenRate(ctx)) ShizukuNeed.todo() else KeepScreenRate.status(ctx)
    private fun shortcutLine() = if (!stored.load().hideIconWithController && ShizukuNeed.controllerShortcut(ctx)) ShizukuNeed.todo() else host.shortcutText()

    private fun brandMark(): View {
        val size = dp(26)
        val radius = dp(7).toFloat()
        // Wrap the bitmap icon in a RoundedBitmapDrawable-equivalent (manual clip via
        // ShapeAppearance) by drawing it into a GradientDrawable with a bitmap shader.
        val mark = ImageView(ctx).apply {
            setImageResource(com.lsfg.android.R.drawable.lsfg_app_icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
        return mark
    }

    private fun crossDrawable(): android.graphics.drawable.Drawable {
        // Simple X drawn via a custom drawable (no vector asset needed).
        return object : android.graphics.drawable.Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_ON_SURFACE
                strokeWidth = dp(2).toFloat()
                strokeCap = Paint.Cap.ROUND
                style = Paint.Style.STROKE
            }
            override fun draw(canvas: Canvas) {
                val b = bounds
                val inset = dp(5).toFloat()
                canvas.drawLine(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset, paint)
                canvas.drawLine(b.right - inset, b.top + inset, b.left + inset, b.bottom - inset, paint)
            }
            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
            @Suppress("DEPRECATION")
            override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
    }

    private fun buildPanelBackground(): android.graphics.drawable.Drawable {
        val shadow = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(0x66000000.toInt())
            cornerRadius = dp(24).toFloat()
        }
        val body = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(COLOR_PANEL_BG)
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), COLOR_PANEL_STROKE)
        }
        val layers = LayerDrawable(arrayOf(shadow, body))
        // Offset the body slightly upward so the shadow peeks at the bottom edge for a
        // floating/elevated look without any hardware shadow config.
        layers.setLayerInset(0, 0, 0, 0, 0)
        layers.setLayerInset(1, 0, 0, 0, dp(2))
        return layers
    }

    /**
     * A thin rounded bar with a fixed height, centred in the SeekBar. The old track used fixed
     * 10 dp insets, which left it no height on a short SeekBar, so only the thumb showed.
     */
    private fun buildSeekTrack(): android.graphics.drawable.Drawable {
        val h = dp(4)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(COLOR_SLIDER_TRACK)
            cornerRadius = h / 2f
        }
        val progress = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(COLOR_ACCENT_DEEP, COLOR_PRIMARY),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = h / 2f
        }
        val progressClip = android.graphics.drawable.ClipDrawable(progress, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
        val layers = LayerDrawable(arrayOf(bg, progressClip))
        layers.setId(0, android.R.id.background)
        layers.setId(1, android.R.id.progress)
        for (i in 0..1) {
            layers.setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
            layers.setLayerHeight(i, h)
        }
        return layers
    }

    private fun buildSeekThumb(): android.graphics.drawable.Drawable {
        val thumb = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(COLOR_PRIMARY)
            setStroke(dp(2), 0xFFFFFFFF.toInt())
            setSize(dp(20), dp(20))
        }
        return thumb
    }

    /**
     * Builds a collapsible section with a tappable header (brand-primary eyebrow label + chevron)
     * and a body [LinearLayout] that callers populate. Returns the body so the rest of the panel
     * construction can `body.addView(...)` the section's children.
     *
     * The whole wrapper (header + body) is the view that gets added to the scrolling panel, so the
     * section dividers/spacers between sections remain the caller's responsibility — same visual
     * language as before, just with toggle affordances.
     */
    private fun buildPacingControls(
        parent: LinearLayout,
        prefs: LsfgPreferences,
        initial: com.lsfg.android.prefs.LsfgConfig,
    ) {
        // Section title is provided by the parent collapsibleSection — don't emit one here.

        // Forward-declare widgets so the preset chip row can mutate them.
        val emaValue = TextView(ctx).apply {
            setTextColor(COLOR_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
        }
        val outlierValue = TextView(ctx).apply {
            setTextColor(COLOR_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
        }
        val slackValue = TextView(ctx).apply {
            setTextColor(COLOR_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
        }
        val queueValue = TextView(ctx).apply {
            setTextColor(COLOR_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
        }

        val emaBar = SeekBar(ctx)
        val outlierBar = SeekBar(ctx)
        val slackBar = SeekBar(ctx)
        val queueBar = SeekBar(ctx)

        // Guard flag: true while we programmatically update sliders via preset so
        // their onProgressChanged doesn't flip the preset back to CUSTOM.
        var applyingPreset = false

        var currentPreset = initial.pacingPreset

        // Pushes the current tunables + target fps cap + queue depth down to
        // the native render loop without re-creating the context.
        fun pushPacing() {
            val cfg = prefs.load()
            val p = PacingDefaults.forPreset(
                cfg.pacingPreset,
                PacingDefaults.Params(cfg.emaAlpha, cfg.outlierRatio, cfg.vsyncSlackMs, cfg.queueDepth),
            )
            runCatching {
                NativeBridge.setPacingParams(
                    cfg.targetFpsCap,
                    p.emaAlpha,
                    p.outlierRatio,
                    p.vsyncSlackMs,
                    p.queueDepth,
                )
            }
        }

        // Preset chip row with in-place visual updates (chips keep their views
        // and only toggle colors, so the click never fights a view re-parent).
        val presetItems = listOf(
            PacingPreset.SMOOTH to "Smooth",
            PacingPreset.BALANCED to "Balanced",
            PacingPreset.LOW_LATENCY to "Low-latency",
            PacingPreset.CUSTOM to "Custom",
        )
        val presetBtns = mutableListOf<Button>()
        fun paintPresetChips(selected: PacingPreset) {
            presetBtns.forEachIndexed { i, btn ->
                val isSel = presetItems[i].first == selected
                btn.setTextColor(if (isSel) COLOR_PANEL_BG else COLOR_ON_SURFACE)
                (btn.background as? GradientDrawable)?.setColor(
                    if (isSel) COLOR_PRIMARY else COLOR_CHIP_BG,
                )
            }
        }
        val presetRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        presetItems.forEach { (preset, label) ->
            val btn = Button(ctx).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                }
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            presetBtns.add(btn)
            presetRow.addView(
                btn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(2)
                    rightMargin = dp(2)
                },
            )
        }
        parent.addView(presetRow)

        fun applyPreset(preset: PacingPreset) {
            currentPreset = preset
            prefs.setPacingPreset(preset)
            paintPresetChips(preset)
            if (preset != PacingPreset.CUSTOM) {
                applyingPreset = true
                val p = PacingDefaults.forPreset(preset, PacingDefaults.Params(0f, 0f, 0f, 0))
                prefs.setEmaAlpha(p.emaAlpha)
                prefs.setOutlierRatio(p.outlierRatio)
                prefs.setVsyncSlackMs(p.vsyncSlackMs)
                prefs.setQueueDepth(p.queueDepth)
                emaBar.progress = (((p.emaAlpha - 0.05f) / 0.01f).toInt()).coerceIn(0, 45)
                outlierBar.progress = (((p.outlierRatio - 2.0f) / 0.5f).toInt()).coerceIn(0, 12)
                slackBar.progress = (((p.vsyncSlackMs - 1.0f) / 0.5f).toInt()).coerceIn(0, 8)
                queueBar.progress = (p.queueDepth - 2).coerceIn(0, 4)
                emaValue.text = "%.2f".format(p.emaAlpha)
                outlierValue.text = "%.1f×".format(p.outlierRatio)
                slackValue.text = "%.1f ms".format(p.vsyncSlackMs)
                queueValue.text = "${p.queueDepth}"
                applyingPreset = false
            }
            pushPacing()
        }
        presetBtns.forEachIndexed { i, btn ->
            btn.setOnClickListener { applyPreset(presetItems[i].first) }
        }
        paintPresetChips(currentPreset)

        // VSYNC alignment switch + refresh override chip row.
        parent.addView(switchRow(
            label = "VSYNC-aligned pacing",
            initial = initial.vsyncAlignmentEnabled,
        ) { on ->
            prefs.setVsyncAlignmentEnabled(on)
            // Hot-apply: 0 period disables alignment in the native pacer.
            if (!on) {
                runCatching { NativeBridge.setVsyncPeriodNs(0L) }
            } else {
                val override = prefs.load().vsyncRefreshOverride
                if (override != VsyncRefreshOverride.AUTO && override.hz > 0) {
                    val periodNs = (1_000_000_000.0 / override.hz).toLong()
                    runCatching { NativeBridge.setVsyncPeriodNs(periodNs) }
                }
                // For ON+AUTO we don't know the display rate from here; the next
                // overlay re-show will re-read prefs and set the correct period.
            }
        })

        val refreshItems = listOf(
            VsyncRefreshOverride.AUTO to "Auto",
            VsyncRefreshOverride.HZ_60 to "60",
            VsyncRefreshOverride.HZ_90 to "90",
            VsyncRefreshOverride.HZ_120 to "120",
            VsyncRefreshOverride.HZ_144 to "144",
        )
        val refreshBtns = mutableListOf<Button>()
        fun paintRefreshChips(selected: VsyncRefreshOverride) {
            refreshBtns.forEachIndexed { i, btn ->
                val isSel = refreshItems[i].first == selected
                btn.setTextColor(if (isSel) COLOR_PANEL_BG else COLOR_ON_SURFACE)
                (btn.background as? GradientDrawable)?.setColor(
                    if (isSel) COLOR_PRIMARY else COLOR_CHIP_BG,
                )
            }
        }
        val refreshRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        refreshItems.forEach { (option, label) ->
            val btn = Button(ctx).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                }
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setOnClickListener {
                    prefs.setVsyncRefreshOverride(option)
                    paintRefreshChips(option)
                    if (prefs.load().vsyncAlignmentEnabled && option.hz > 0) {
                        val periodNs = (1_000_000_000.0 / option.hz).toLong()
                        runCatching { NativeBridge.setVsyncPeriodNs(periodNs) }
                    }
                }
            }
            refreshBtns.add(btn)
            refreshRow.addView(
                btn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(2)
                    rightMargin = dp(2)
                },
            )
        }
        parent.addView(refreshRow)
        paintRefreshChips(initial.vsyncRefreshOverride)

        // Target FPS cap. Snap values: 0 = unlimited, then 30/45/60/90/120/144.
        val fpsCapSteps = listOf(0, 30, 45, 60, 90, 120, 144)
        val fpsCapValue = TextView(ctx).apply {
            setTextColor(COLOR_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
            text = if (initial.targetFpsCap <= 0) "Unlimited" else "${initial.targetFpsCap} fps"
        }
        parent.addView(sliderRow("Target FPS cap", fpsCapValue))
        parent.addView(SeekBar(ctx).apply {
            max = fpsCapSteps.size - 1
            progress = fpsCapSteps.indexOf(initial.targetFpsCap).coerceAtLeast(0)
            progressDrawable = buildSeekTrack()
            thumb = buildSeekThumb()
            splitTrack = false
            var dragging = false
            var pendingFpsCap = initial.targetFpsCap
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = fpsCapSteps[p.coerceIn(0, fpsCapSteps.size - 1)]
                    fpsCapValue.text = if (v <= 0) "Unlimited" else "${v} fps"
                    if (fromUser) {
                        pendingFpsCap = v
                        // pushPacing() is in-process and cheap — keep it live so the
                        // pacing loop reflects the slider during drag. Defer the
                        // SharedPreferences write to onStopTrackingTouch.
                        if (!dragging) {
                            prefs.setTargetFpsCap(v)
                        }
                        pushPacing()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { dragging = true }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    dragging = false
                    prefs.setTargetFpsCap(pendingFpsCap)
                }
            })
        })

        // ---- Advanced collapsible ----------------------------------------------------
        val advanced = collapsibleSection(parent, "ADVANCED", initiallyExpanded = false)
        advanced.addView(TextView(ctx).apply {
            text = "Manual changes switch preset to Custom. Misconfiguring these may reduce smoothness."
            setTextColor(COLOR_ON_SURFACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            alpha = 0.7f
            setPadding(0, dp(4), 0, dp(8))
        })

        // Slider helper local to this builder so each slider can force preset→CUSTOM.
        // onCommit writes a SharedPreferences entry; we coalesce it to the slider
        // release event during drag (avoids ~60 prefs writes/sec). The live native
        // push (pushPacing) stays per-tick — it is in-process and cheap.
        fun attachAdvancedSlider(
            bar: SeekBar,
            valueView: TextView,
            format: (Float) -> String,
            min: Float,
            step: Float,
            steps: Int,
            initialValue: Float,
            onCommit: (Float) -> Unit,
        ) {
            bar.max = steps
            bar.progress = (((initialValue - min) / step).toInt()).coerceIn(0, steps)
            bar.progressDrawable = buildSeekTrack()
            bar.thumb = buildSeekThumb()
            bar.splitTrack = false
            valueView.text = format(initialValue)
            var dragging = false
            var pendingValue = initialValue
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = min + p * step
                    valueView.text = format(v)
                    if (fromUser && !applyingPreset) {
                        pendingValue = v
                        if (!dragging) {
                            // Tap (not drag) — commit prefs immediately.
                            onCommit(v)
                        }
                        if (currentPreset != PacingPreset.CUSTOM) {
                            currentPreset = PacingPreset.CUSTOM
                            prefs.setPacingPreset(PacingPreset.CUSTOM)
                            paintPresetChips(PacingPreset.CUSTOM)
                        }
                        pushPacing()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { dragging = true }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    dragging = false
                    if (!applyingPreset) {
                        onCommit(pendingValue)
                    }
                }
            })
        }

        advanced.addView(sliderRow("EMA alpha", emaValue))
        attachAdvancedSlider(
            emaBar, emaValue, { "%.2f".format(it) },
            min = 0.05f, step = 0.01f, steps = 45,
            initialValue = initial.emaAlpha,
        ) { prefs.setEmaAlpha(it) }
        advanced.addView(emaBar)
        advanced.addView(sectionSpacer(8))

        advanced.addView(sliderRow("Outlier ratio", outlierValue))
        attachAdvancedSlider(
            outlierBar, outlierValue, { "%.1f×".format(it) },
            min = 2.0f, step = 0.5f, steps = 12,
            initialValue = initial.outlierRatio,
        ) { prefs.setOutlierRatio(it) }
        advanced.addView(outlierBar)
        advanced.addView(sectionSpacer(8))

        advanced.addView(sliderRow("VSYNC slack", slackValue))
        attachAdvancedSlider(
            slackBar, slackValue, { "%.1f ms".format(it) },
            min = 1.0f, step = 0.5f, steps = 8,
            initialValue = initial.vsyncSlackMs,
        ) { prefs.setVsyncSlackMs(it) }
        advanced.addView(slackBar)
        advanced.addView(sectionSpacer(8))

        advanced.addView(sliderRow("Queue depth", queueValue))
        attachAdvancedSlider(
            queueBar, queueValue, { "${it.toInt()}" },
            min = 2.0f, step = 1.0f, steps = 4,
            initialValue = initial.queueDepth.toFloat(),
        ) { prefs.setQueueDepth(it.toInt()) }
        advanced.addView(queueBar)
        advanced.addView(sectionSpacer(12))

        // Reset button.
        advanced.addView(Button(ctx).apply {
            text = "Reset to defaults"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(COLOR_PANEL_BG)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(COLOR_PRIMARY)
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener {
                prefs.setTargetFpsCap(PacingDefaults.TARGET_FPS_CAP)
                // applyPreset handles prefs + slider refresh + paint + pushPacing.
                applyPreset(PacingPreset.BALANCED)
            }
        })
    }

    /** Closing a section above moves the new one up, so bring it back into view if needed. */
    private fun scrollToSection(section: View) {
        section.post {
            var y = 0
            var v: View = section
            while (true) {
                y += v.top
                v = v.parent as? View ?: return@post
                if (v is ScrollView) break
            }
            val scroll = v as ScrollView
            if (y < scroll.scrollY || y + section.height > scroll.scrollY + scroll.height) scroll.smoothScrollTo(0, y)
        }
    }

    private fun collapsibleSection(
        parent: LinearLayout,
        title: String,
        initiallyExpanded: Boolean = false,
    ): LinearLayout {
        val wrapper = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val chevron = ImageView(ctx).apply {
            setImageDrawable(chevronDrawable())
            val sz = dp(14)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            rotation = if (initiallyExpanded) 180f else 0f
        }

        val label = TextView(ctx).apply {
            text = title
            setTextColor(COLOR_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            letterSpacing = 0.15f
            typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            )
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            isFocusable = true
            // Subtle ripple on tap to hint at interactivity; stays on-brand because the body will
            // just fade-slide via visibility toggle.
            val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            background = ta.getDrawable(0)
            ta.recycle()
            addView(label)
            addView(chevron)
        }

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initiallyExpanded) View.VISIBLE else View.GONE
        }

        fun setOpen(open: Boolean) {
            body.visibility = if (open) View.VISIBLE else View.GONE
            chevron.animate().rotation(if (open) 180f else 0f).setDuration(180).start()
        }
        val close = { setOpen(false) }
        if (initiallyExpanded) openSections[parent] = close
        header.setOnClickListener {
            if (body.visibility == View.VISIBLE) {
                close()
                openSections.remove(parent)
            } else {
                openSections.put(parent, close)?.invoke()
                setOpen(true)
                scrollToSection(wrapper)
            }
        }

        wrapper.addView(header)
        wrapper.addView(body)
        parent.addView(wrapper)
        return body
    }

    private fun chevronDrawable(): android.graphics.drawable.Drawable {
        return object : android.graphics.drawable.Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_PRIMARY
                strokeWidth = dp(2).toFloat()
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                style = Paint.Style.STROKE
            }
            override fun draw(canvas: Canvas) {
                val b = bounds
                val inset = dp(3).toFloat()
                val midX = (b.left + b.right) / 2f
                canvas.drawLine(b.left + inset, b.top + inset + dp(1), midX, b.bottom - inset - dp(1), paint)
                canvas.drawLine(b.right - inset, b.top + inset + dp(1), midX, b.bottom - inset - dp(1), paint)
            }
            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
            @Suppress("DEPRECATION")
            override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
    }

    private fun divider() = View(ctx).apply {
        setBackgroundColor(COLOR_DIVIDER)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1),
        )
    }

    private fun sectionSpacer(height: Int) = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(height),
        )
    }

    /**
     * Small uppercase caption used inside a section to group related chip rows
     * (e.g. "Scaling", "Enhancement", "Sharpen & color" inside the GPU section).
     */
    private fun miniHeader(text: String) = TextView(ctx).apply {
        this.text = text.uppercase()
        setTextColor(COLOR_ON_SURFACE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        alpha = 0.7f
        letterSpacing = 0.12f
        typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(4))
    }

    private fun drawerEdgeChipRow(
        initial: DrawerEdge,
        onSelected: (DrawerEdge) -> Unit,
    ): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val items = listOf(
            DrawerEdge.LEFT to "Left",
            DrawerEdge.RIGHT to "Right",
            DrawerEdge.TOP to "Top",
            DrawerEdge.BOTTOM to "Bottom",
        )
        val buttons = mutableListOf<Button>()
        fun paint(selected: DrawerEdge) {
            buttons.forEachIndexed { i, btn ->
                val isSel = items[i].first == selected
                btn.setTextColor(if (isSel) COLOR_PANEL_BG else COLOR_ON_SURFACE)
                (btn.background as? GradientDrawable)?.setColor(
                    if (isSel) COLOR_PRIMARY else COLOR_CHIP_BG,
                )
            }
        }
        items.forEach { (edge, label) ->
            val btn = Button(ctx).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                }
                setPadding(dp(4), dp(4), dp(4), dp(4))
                stateListAnimator = null
                setOnClickListener {
                    onSelected(edge)
                    paint(edge)
                }
            }
            val lp = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            ).apply {
                leftMargin = if (buttons.isEmpty()) 0 else dp(6)
            }
            row.addView(btn, lp)
            buttons += btn
        }
        paint(initial)
        return row
    }

    private fun hint(text: String) = TextView(ctx).apply {
        this.text = text
        setTextColor(COLOR_ON_SURFACE_MUTED)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding(0, 0, 0, dp(8))
    }

    private fun paramsChanged() {
        host.paramsChanged()
        refreshPresetRow()
    }

    private var presetItems: List<Pair<QuickPreset, TextView>> = emptyList()
    private var presetCustom: View? = null

    /** One line: the name, then the presets, with the one in use underlined. */
    private fun presetRow(prefs: LsfgPreferences): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val name = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        name.addView(TextView(ctx).apply {
            text = "Preset"
            setTextColor(COLOR_ON_SURFACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        })
        name.addView(TextView(ctx).apply {
            text = "Custom"
            setTextColor(COLOR_ON_SURFACE_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }.also { presetCustom = it })
        row.addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        presetItems = QuickPreset.values().map { preset ->
            val label = TextView(ctx).apply {
                text = preset.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                setPadding(0, dp(5), 0, dp(5))
            }
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                setPadding(dp(8), 0, dp(8), 0)
                isClickable = true
                isFocusable = true
                addView(label)
                setOnClickListener {
                    Log.i(TAG, "live: preset=$preset")
                    prefs.applyPreset(preset)
                    host.setPaused(false)
                    paramsChanged()
                    host.rebuild()
                }
            }
            row.addView(item, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            preset to label
        }
        refreshPresetRow()
        return row
    }

    private fun refreshPresetRow() {
        val active = LsfgPreferences(ctx).load().activePreset()
        presetCustom?.visibility = if (active == null) View.VISIBLE else View.GONE
        for ((preset, label) in presetItems) {
            val on = preset == active
            label.setTextColor(if (on) COLOR_PRIMARY else COLOR_ON_SURFACE_MUTED)
            label.typeface = if (on) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            label.background = if (on) android.graphics.drawable.LayerDrawable(
                arrayOf(android.graphics.drawable.ColorDrawable(COLOR_PRIMARY)),
            ).apply {
                setLayerGravity(0, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
                setLayerHeight(0, dp(2))
            } else null
            label.setPadding(0, dp(5), 0, dp(5))
            (label.parent as? View)?.apply {
                isSelected = on
                contentDescription = "${preset.label} preset" + if (on) ", in use" else ""
            }
        }
    }

    /** A quiet action: just colored text, with room to tap. */
    private fun linkButton(label: String, onClick: (View) -> Unit) = TextView(ctx).apply {
        text = label
        setTextColor(COLOR_PRIMARY)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(44)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick(it) }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun valueChip(text: String) = TextView(ctx).apply {
        setTextColor(COLOR_PRIMARY)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
        this.text = text
    }

    /** A slider over [steps] values. [onMove] runs while dragging, [onDone] when released. */
    private fun steppedSlider(steps: Int, initial: Int, onMove: (Int) -> Unit, onDone: (Int) -> Unit) = SeekBar(ctx).apply {
        max = steps - 1
        progress = initial.coerceIn(0, steps - 1)
        progressDrawable = buildSeekTrack()
        thumb = buildSeekThumb()
        splitTrack = false
        var dragging = false
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                onMove(p)
                if (!dragging) onDone(p)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { dragging = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                dragging = false
                onDone(progress)
            }
        })
    }

    /** Buttons that each do something once, with no lasting selection. */
    private fun actionChipRow(labels: List<String>, onClick: (Int) -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(10))
        }
        labels.forEachIndexed { i, label ->
            val btn = Button(ctx).apply {
                text = label
                isAllCaps = false
                setTextColor(COLOR_ON_SURFACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(COLOR_CHIP_BG)
                }
                minHeight = dp(40)
                stateListAnimator = null
                setOnClickListener { onClick(i) }
            }
            row.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = if (i == 0) 0 else dp(6)
            })
        }
        return row
    }

    /** Adaptive mode: the output rate to aim for, from 30 fps to the display's refresh rate. */
    private fun buildAdaptiveControls(parent: LinearLayout, prefs: LsfgPreferences, initial: com.lsfg.android.prefs.LsfgConfig) {
        val refresh = host.refreshHz.coerceIn(60, 240)
        val targets = (30..refresh step 5).toList()
        val value = valueChip("${initial.adaptiveTargetFps.coerceAtMost(refresh)} fps")
        parent.addView(sliderRow("Target fps", value))
        var applied = initial.adaptiveTargetFps
        parent.addView(steppedSlider(
            targets.size,
            targets.indexOfFirst { it >= initial.adaptiveTargetFps }.let { if (it < 0) targets.size - 1 else it },
            onMove = { value.text = "${targets[it]} fps" },
            onDone = {
                val fps = targets[it]
                if (fps == applied) return@steppedSlider
                val before = prefs.load().engineMultiplier()
                prefs.setAdaptiveTargetFps(fps)
                applied = fps
                Log.i(TAG, "live: adaptive target=$fps")
                NativeBridge.setAdaptiveTarget(fps)
                // More frames per real one than there is room for: restart with more.
                if (prefs.load().engineMultiplier() != before) paramsChanged()
            },
        ))
        parent.addView(hint("Makes as many frames as it takes to reach the target. Needs LSFG 4; with 3.1 the Fixed multiplier is used."))
    }

    private fun buildIconControls(parent: LinearLayout, prefs: LsfgPreferences, initial: com.lsfg.android.prefs.LsfgConfig) {
        parent.addView(miniHeader("Floating icon"))
        parent.addView(hint("Drag it to any edge of the screen. The menu opens from that side."))
        val opacity = valueChip("${(initial.iconOpacity * 100).toInt()}%")
        parent.addView(sliderRow("Opacity", opacity))
        val opacitySteps = (15..100 step 5).toList()
        parent.addView(steppedSlider(
            opacitySteps.size,
            opacitySteps.indexOfFirst { it >= (initial.iconOpacity * 100).toInt() }.coerceAtLeast(0),
            onMove = { opacity.text = "${opacitySteps[it]}%" },
            onDone = {
                host.setIconOpacity(opacitySteps[it] / 100f)
            },
        ))
        val size = valueChip("${initial.iconSizeDp} dp")
        parent.addView(sliderRow("Size", size))
        val sizes = (32..72 step 4).toList()
        parent.addView(steppedSlider(
            sizes.size,
            sizes.indexOfFirst { it >= initial.iconSizeDp }.coerceAtLeast(0),
            onMove = { size.text = "${sizes[it]} dp" },
            onDone = {
                host.setIconSize(sizes[it])
            },
        ))
        parent.addView(switchRow("Fade when not touched", initial.iconFadeWhenIdle) {
            host.setIconFade(it)
        })
        parent.addView(switchRow("Hide while a controller is connected", initial.hideIconWithController, { ShizukuNeed.controllerShortcut(ctx) }) {
            host.setIconHide(it)
            if (it && !ControllerShortcut.watching) SolidTouch.connector?.invoke()
        })
        parent.addView(hint(shortcutLine()).also { shortcutHint = it })
    }

    private fun sliderRow(labelText: String, valueView: TextView): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }
        row.addView(
            TextView(ctx).apply {
                text = labelText
                setTextColor(COLOR_ON_SURFACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        val chip = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(COLOR_CHIP_BG)
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(10), dp(3), dp(10), dp(3))
            addView(valueView)
        }
        row.addView(chip)
        return row
    }

    /** Equal-width segments; the highlight moves when one is tapped. */
    private fun <T> segmentedRow(initial: T, options: List<Pair<T, String>>, onChange: (T) -> Unit): View {
        var selected = initial
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                setColor(COLOR_CHIP_BG)
                cornerRadius = dp(12).toFloat()
            }
        }
        val cells = options.map { (_, label) ->
            TextView(ctx).apply {
                text = label
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isClickable = true
            }
        }
        fun paint() = cells.forEachIndexed { i, c ->
            val on = options[i].first == selected
            c.isSelected = on
            c.setTextColor(if (on) COLOR_PANEL_BG else COLOR_ON_SURFACE)
            c.background = GradientDrawable().apply {
                setColor(if (on) COLOR_PRIMARY else Color.TRANSPARENT)
                cornerRadius = dp(9).toFloat()
            }
        }
        cells.forEachIndexed { i, c ->
            c.setOnClickListener {
                if (selected != options[i].first) {
                    selected = options[i].first
                    paint()
                    onChange(selected)
                }
            }
            row.addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        paint()
        return row.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6); bottomMargin = dp(10) }
        }
    }

    private fun switchRow(label: String, initial: Boolean, locked: (() -> Boolean)? = null, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val lbl = TextView(ctx).apply {
            setTextColor(COLOR_ON_SURFACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            text = label
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sw = Switch(ctx).apply {
            isChecked = initial
            setOnCheckedChangeListener { _: CompoundButton, checked: Boolean -> onChange(checked) }
            // Tint switch to match brand primary when checked.
            thumbTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
            val trackColors = android.content.res.ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf(),
                ),
                intArrayOf(
                    COLOR_PRIMARY,
                    COLOR_TRACK_BG,
                ),
            )
            trackTintList = trackColors
        }
        row.addView(lbl)
        row.addView(sw)
        if (locked != null) {
            val tag = TextView(ctx).apply {
                text = ShizukuNeed.TAG
                setTextColor(COLOR_ON_SURFACE_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = android.graphics.drawable.GradientDrawable().apply { setColor(COLOR_TRACK_BG); cornerRadius = dp(12).toFloat() }
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            row.addView(tag)
            val update = {
                val l = !sw.isChecked && locked()
                sw.visibility = if (l) View.GONE else View.VISIBLE
                tag.visibility = if (l) View.VISIBLE else View.GONE
            }
            update()
            locks += update
        }
        return row
    }

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private companion object {
        const val TAG = "SideMenu"

        // Brand palette (matches ui/theme/Color.kt dark scheme)
        const val COLOR_PRIMARY = 0xFF7FE3FF.toInt()
        const val COLOR_ACCENT_DEEP = 0xFF4AA8CC.toInt()
        const val COLOR_ON_SURFACE = 0xFFE2E8EC.toInt()
        const val COLOR_ON_SURFACE_MUTED = 0xFF9FB0BA.toInt()
        const val COLOR_PANEL_BG = 0xF0141B20.toInt()
        const val COLOR_PANEL_STROKE = 0x33FFFFFF.toInt()
        const val COLOR_DIVIDER = 0x1AFFFFFF
        const val COLOR_TRACK_BG = 0xFF232D34.toInt()
        const val COLOR_SLIDER_TRACK = 0xFF3A4852.toInt()
        const val COLOR_CHIP_BG = 0x337FE3FF
        const val COLOR_STOP_BG = 0xFF2A1519.toInt()
        const val COLOR_STOP_STROKE = 0x66FF8FA3.toInt()
        const val COLOR_STOP_TEXT = 0xFFFF8FA3.toInt()
    }
}
