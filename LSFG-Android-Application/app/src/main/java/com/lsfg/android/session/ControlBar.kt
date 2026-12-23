package com.lsfg.android.session

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.lsfg.android.prefs.DrawerEdge
import com.lsfg.android.prefs.FpsCounterStyle
import com.lsfg.android.prefs.LsfgConfig
import com.lsfg.android.prefs.LsfgPreferences
import com.lsfg.android.prefs.PacingDefaults
import com.lsfg.android.prefs.PacingPreset
import com.lsfg.android.prefs.QuickPreset
import com.lsfg.android.prefs.ScreenCorner
import com.lsfg.android.prefs.VsyncRefreshOverride
import com.lsfg.android.ui.components.Model
import com.lsfg.android.ui.components.model
import com.lsfg.android.ui.components.setModel
import java.io.File

/**
 * The in-game menu: a short bar with the values people change while watching the picture. A tap on
 * one opens just its slider or choices above the bar, and the last button opens everything else.
 * On a narrow screen the bar becomes a small card.
 *
 * The modern of the two styles; the original one is [SideMenu].
 */
class ControlBar(private val ctx: Context, private val host: InGameMenu.Host) : InGameMenu {

    enum class Tab(val label: String) { GENERAL("General"), PICTURE("Picture"), TIMING("Timing"), DISPLAY("Display") }

    private val prefs = LsfgPreferences(ctx)
    private val handler = Handler(Looper.getMainLooper())
    private var optionsOpen = false
    /** What is open above the bar, one at a time and never together with all options. */
    private enum class Tool { RATE, DETAIL, MODEL }
    private var tool: Tool? = null
    private val toolCards = HashMap<Tool, View>()
    private val toolItems = HashMap<Tool, Item>()
    private var tab = Tab.GENERAL
    private var askingFinder = false
    private var found: SettingsFinder.Result? = null

    private var space = InGameMenu.Space(0, 0)
    private var wide = true
    private var optionsCard: View? = null
    private var optionsButton: ImageView? = null
    private var tabStrip: LinearLayout? = null
    private var body: LinearLayout? = null
    private var bodyScroll: ScrollView? = null
    private var genPill: Pill? = null
    private var note: TextView? = null
    /** As the slider shows it, also while it is being dragged. */
    private var multiplier = 2
    /** Status lines that follow what is really happening. */
    private val live = mutableListOf<() -> Unit>()

    /** Whether the user's DLL has a working LSFG 4. */
    private val lsfg4 get() = DllReport.load(File(ctx.filesDir, "spirv"))?.lsfg40Translated == true

    // --- called by the host -----------------------------------------------------------------

    override fun build(space: InGameMenu.Space): View {
        this.space = space
        wide = space.width / density() >= WIDE_DP
        live.clear()
        val cfg = prefs.load()
        val usable = usable()
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipToPadding = false
            clipChildren = false
        }
        val options = optionsCard()
        options.visibility = if (optionsOpen) View.VISIBLE else View.GONE
        optionsCard = options
        if (wide) {
            toolCards.clear()
            toolItems.clear()
            val bar = wideBar(cfg)
            val cards = Tool.values().map { t -> toolCards.getValue(t).apply { visibility = if (tool == t) View.VISIBLE else View.GONE } }
            val gap = View(ctx).apply { visibility = if (optionsOpen || tool != null) View.VISIBLE else View.GONE }
            gapView = gap
            val parts = (listOf(options) + cards + listOf(gap, bar)).let { if (space.atTop) it.reversed() else it }
            for (p in parts) column.addView(p, when (p) {
                gap -> LinearLayout.LayoutParams(MATCH, dp(6))
                options -> LinearLayout.LayoutParams(MATCH, WRAP)
                toolCards[Tool.RATE], toolCards[Tool.DETAIL] -> LinearLayout.LayoutParams(minOf(usable, dp(520)), dp(56)).apply { gravity = Gravity.CENTER_HORIZONTAL }
                else -> LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL }
            })
            for (t in Tool.values()) toolItems[t]?.light(t == tool)
        } else {
            gapView = null
            column.background = card(28)
            column.isClickable = true
            column.setPadding(dp(18), dp(8), dp(18), dp(14))
            val bar = narrowBar(cfg)
            for (p in if (space.atTop) listOf(bar, options) else listOf(options, bar)) column.addView(p, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        showTab()
        updateNote()
        return FrameLayout(ctx).apply {
            setPadding(space.left + dp(MARGIN), space.top + dp(MARGIN), space.right + dp(MARGIN), space.bottom + dp(MARGIN))
            addView(column, FrameLayout.LayoutParams(minOf(usable, dp(if (wide) 840 else 480)), WRAP, Gravity.CENTER_HORIZONTAL))
        }
    }

    private var gapView: View? = null

    private fun usable() = space.width - space.left - space.right - 2 * dp(MARGIN)

    /** Updates the status lines, about every two seconds. */
    override fun refresh() {
        live.toList().forEach { it() }
        updateNote() // the screen may have changed its rate
    }

    /** The icon was held, or something else paused frame generation. */
    override fun showPaused(paused: Boolean) {
        genPill?.set(!paused)
        updateNote()
    }

    /** Offers the outcome of Find my settings where the settings are. */
    override fun showFound(r: SettingsFinder.Result) {
        found = r
        tool = null
        optionsOpen = true
        askingFinder = false
        tab = Tab.GENERAL
    }

    /** The menu closed: next time it opens as just the bar. */
    override fun onClosed() = setTool(null)

    // --- the bar ------------------------------------------------------------------------------

    private fun wideBar(cfg: LsfgConfig): View = row().apply {
        background = card(26)
        minimumHeight = dp(BAR)
        setPadding(dp(18), 0, dp(12), 0)
        isClickable = true // a tap between two values doesn't close the menu
        addView(genSwitch(cfg), LinearLayout.LayoutParams(WRAP, dp(56)).apply { rightMargin = dp(10) })
        // As wide as in the design where there is room, a little less on a small phone.
        val width = minOf(dp(104), (usable() - dp(18 + 46 + 10 + 16 + 10 + 48 + 12)) / 4)
        fun add(item: Item) = addView(item.view, LinearLayout.LayoutParams(width, dp(56)).apply { rightMargin = dp(4) })

        // Two choices, so a tap goes straight to the other one. Without LSFG 4 only Fixed exists.
        if (lsfg4) add(Item("Mode") { setAdaptive(!targetsFps(prefs.load())) }.apply { value(if (targetsFps(cfg)) "Adaptive" else "Fixed") })

        val rate = Item("Frame rate") { toggle(Tool.RATE) }
        note = rate.label
        add(rate)
        toolItems[Tool.RATE] = rate
        toolCards[Tool.RATE] = sliderCard(if (targetsFps(cfg)) "120" else "8×") { show -> heroSlider(cfg) { show(it); rate.value(it) } }

        val detail = Item("Detail") { toggle(Tool.DETAIL) }
        add(detail)
        toolItems[Tool.DETAIL] = detail
        toolCards[Tool.DETAIL] = sliderCard("0.00") { show -> detailSlider(cfg) { show(it); detail.value(it) } }

        val model = Item("Model") { toggle(Tool.MODEL) }
        model.value(name(cfg.model(lsfg4)))
        add(model)
        toolItems[Tool.MODEL] = model
        toolCards[Tool.MODEL] = modelChoices(cfg, withNotes = true).apply { isClickable = true }

        addView(optionsButton(), LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(6) })
    }

    /** A value on the bar with its name above it. */
    private inner class Item(name: String, onTap: () -> Unit) {
        val label = text(name, 13f, MUTED).apply { maxLines = 1; gravity = Gravity.CENTER }
        private val number = text("", 17f, TEXT, bold = true).apply { maxLines = 1; gravity = Gravity.CENTER }
        val view = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(label, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(number, LinearLayout.LayoutParams(MATCH, WRAP))
            asButton(this)
            setOnClickListener { onTap() }
        }
        private val name = name

        fun value(s: String) {
            number.text = s
            view.contentDescription = "$name, $s"
        }

        fun light(on: Boolean) {
            view.background = shape(if (on) BUTTON_ON else Color.TRANSPARENT, 16)
            view.isSelected = on
        }
    }

    /** One slider with its value right beside it, for the item that is lit up on the bar. */
    private fun sliderCard(widest: String, slider: (show: (String) -> Unit) -> View): View = row().apply {
        background = card(28)
        isClickable = true
        setPadding(dp(12), 0, dp(24), 0)
        val value = text("", 18f, TEXT, bold = true).apply { maxLines = 1 }
        addView(slider { value.text = it }, LinearLayout.LayoutParams(0, dp(56), 1f))
        // Just wide enough for the longest value, so that the slider keeps its length.
        addView(value, LinearLayout.LayoutParams(Math.ceil(value.paint.measureText(widest).toDouble()).toInt() + dp(1), WRAP).apply { leftMargin = dp(2) })
    }

    private fun toggle(t: Tool) = setTool(if (tool == t) null else t)

    private fun setTool(t: Tool?) {
        if (t != null && optionsOpen) setOptions(false)
        tool = t
        for ((k, item) in toolItems) item.light(k == t)
        gapView?.visibility = if (optionsOpen || t != null) View.VISIBLE else View.GONE
        for ((k, card) in toolCards) if (k == t || card.visibility == View.VISIBLE) appear(card, k == t)
    }

    private fun narrowBar(cfg: LsfgConfig): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val value = heroText(34f)
        addView(row().apply {
            addView(value)
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(if (targetsFps(cfg)) "Target fps" else "Frame rate", 15f, TEXT).apply { maxLines = 1 })
                addView(text("", 13f, MUTED).apply { maxLines = 1 }.also { note = it })
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(12) })
            addView(genSwitch(cfg), LinearLayout.LayoutParams(WRAP, dp(48)))
            addView(closeButton(), LinearLayout.LayoutParams(dp(44), dp(48)).apply { rightMargin = -dp(12) })
        }, LinearLayout.LayoutParams(MATCH, dp(52)))
        if (lsfg4) addView(modeChoice(cfg), LinearLayout.LayoutParams(MATCH, dp(44)).apply { topMargin = dp(4) })
        // The slider pads itself by half its handle, so pull it out to line up with the text.
        addView(heroSlider(cfg) { value.text = it }, LinearLayout.LayoutParams(MATCH, dp(44)).apply { leftMargin = -dp(4); rightMargin = -dp(4) })
        val detail = text("", 15f, MUTED).apply { gravity = Gravity.END; minWidth = dp(34) }
        addView(row().apply {
            addView(text("Motion detail", 15f, TEXT))
            addView(detailSlider(cfg) { detail.text = it }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(6); rightMargin = dp(6) })
            addView(detail)
        })
        addView(row().apply {
            addView(modelChoices(cfg, withNotes = false), LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(optionsButton(), LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8) })
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
    }

    private fun genSwitch(cfg: LsfgConfig): View {
        val pill = Pill(ctx, cfg.lsfgEnabled)
        genPill = pill
        return FrameLayout(ctx).apply {
            addView(pill, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
            asSwitch(this, "Frame generation") { pill.on }
            setOnClickListener {
                val on = !pill.on
                Log.i(TAG, "live: lsfgEnabled=$on")
                prefs.setLsfgEnabled(on)
                pill.set(on)
                host.setPaused(!on)
                updateNote()
            }
        }
    }

    /** Adaptive sets a target fps; it needs LSFG 4, so with 3.1 the multiplier still counts. */
    private fun targetsFps(cfg: LsfgConfig) = cfg.adaptiveEnabled && cfg.model(lsfg4) == Model.Lsfg4

    private fun heroSlider(cfg: LsfgConfig, show: (String) -> Unit): View {
        if (targetsFps(cfg)) {
            val refresh = host.refreshHz.coerceIn(60, 240)
            val steps = (30..refresh step 5).toList()
            var applied = cfg.adaptiveTargetFps
            show("${applied.coerceAtMost(refresh)}")
            return slider("Target fps", steps.size, steps.indexOfFirst { it >= applied }.let { if (it < 0) steps.size - 1 else it },
                { show("${steps[it]}") }) {
                val fps = steps[it]
                if (fps == applied) return@slider
                val before = prefs.load().engineMultiplier()
                prefs.setAdaptiveTargetFps(fps)
                applied = fps
                Log.i(TAG, "live: adaptive target=$fps")
                runCatching { NativeBridge.setAdaptiveTarget(fps) }
                // More frames per real one than there is room for: restart with more.
                if (prefs.load().engineMultiplier() != before) host.paramsChanged()
            }
        }
        var applied = cfg.multiplier
        show("$applied×")
        multiplier = applied
        return slider("Multiplier", 7, applied - 2, { show("${it + 2}×"); updateNote(it + 2) }) {
            val m = it + 2
            if (m == applied) return@slider
            applied = m
            Log.i(TAG, "live: multiplier=$m")
            prefs.setMultiplier(m)
            changed()
        }
    }

    /** On the card there is room for both names. */
    private fun modeChoice(cfg: LsfgConfig): View = LinearLayout(ctx).apply {
        background = shape(BUTTON, 16)
        dp(3).let { setPadding(it, it, it, it) }
        for ((adaptive, name) in listOf(false to "Fixed", true to "Adaptive")) {
            // 3.1 can't be adaptive: there Fixed is what really runs.
            val on = targetsFps(cfg) == adaptive
            addView(text(name, 14f, if (on) WHITE else MUTED, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                background = shape(if (on) CHOSEN else Color.TRANSPARENT, 13)
                isSelected = on
                asButton(this)
                setOnClickListener { if (!on) setAdaptive(adaptive) }
            }, LinearLayout.LayoutParams(0, MATCH, 1f))
        }
    }

    private fun setAdaptive(on: Boolean) {
        Log.i(TAG, "live: adaptive=$on")
        if (on && prefs.load().model(lsfg4) != Model.Lsfg4) {
            prefs.setModel(Model.Lsfg4)
            runCatching { android.widget.Toast.makeText(ctx, "Switched to LSFG 4. Adaptive needs it.", android.widget.Toast.LENGTH_SHORT).show() }
        }
        prefs.setAdaptiveEnabled(on)
        host.paramsChanged()
        host.rebuild()
    }

    private fun detailSlider(cfg: LsfgConfig, show: (String) -> Unit): View {
        fun flow(i: Int) = 0.25f + i * 0.05f
        var applied = Math.round((cfg.flowScale - 0.25f) / 0.05f).coerceIn(0, 15)
        show("%.2f".format(cfg.flowScale))
        return slider("Motion detail", 16, applied, { show("%.2f".format(flow(it))) }) {
            if (it == applied) return@slider
            applied = it
            Log.i(TAG, "live: flowScale=${flow(it)}")
            prefs.setFlowScale(flow(it))
            changed()
        }
    }

    private fun name(m: Model) = when (m) { Model.Lsfg4 -> "LSFG 4"; Model.Quality31 -> "LSFG 3.1"; else -> "3.1 Fast" }

    private fun pickModel(m: Model) {
        if (m != prefs.load().model(lsfg4)) {
            Log.i(TAG, "live: model=$m")
            prefs.setModel(m)
            host.paramsChanged()
        }
        tool = null
        host.rebuild()
    }

    /** All models side by side, the one in use lit up. A tap picks that one. */
    private fun modelChoices(cfg: LsfgConfig, withNotes: Boolean): View = LinearLayout(ctx).apply {
        val now = cfg.model(lsfg4)
        background = shape(if (withNotes) CARD else BUTTON, if (withNotes) 20 else 16)
        dp(if (withNotes) 6 else 3).let { setPadding(it, it, it, it) }
        for (m in listOfNotNull(Model.Lsfg4.takeIf { lsfg4 }, Model.Quality31, Model.Fast31)) {
            val on = m == now
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = shape(if (on) if (withNotes) BUTTON_ON else CHOSEN else Color.TRANSPARENT, if (withNotes) 15 else 13)
                addView(text(name(m), if (withNotes) 15f else 14f, if (on) WHITE else MUTED, bold = true).apply { maxLines = 1; gravity = Gravity.CENTER })
                if (withNotes) addView(text(when (m) { Model.Lsfg4 -> "Newest"; Model.Quality31 -> "Lighter"; else -> "Lightest" }, 12f, MUTED).apply { maxLines = 1; gravity = Gravity.CENTER })
                isSelected = on
                contentDescription = "Use ${name(m)}"
                asButton(this)
                setOnClickListener { pickModel(m) }
            }, if (withNotes) LinearLayout.LayoutParams(dp(104), dp(56)) else LinearLayout.LayoutParams(0, MATCH, 1f))
        }
    }

    private fun appear(v: View, open: Boolean) {
        v.animate().cancel()
        v.visibility = if (open) View.VISIBLE else View.GONE
        if (!open) return
        v.alpha = 0f
        v.translationY = dp(if (space.atTop) -10 else 10).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(160).start()
    }

    private fun optionsButton(): View = ImageView(ctx).apply {
        optionsButton = this
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = "All options"
        asButton(this)
        setOnClickListener { setOptions(!optionsOpen) }
        paintOptionsButton()
    }

    private fun paintOptionsButton() {
        optionsButton?.apply {
            background = shape(if (optionsOpen) WHITE else BUTTON, 16)
            setImageDrawable(Icon(dp(22), if (optionsOpen) INK else TEXT, Icon.SLIDERS))
            isSelected = optionsOpen
        }
    }

    private fun closeButton(): View = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(Icon(dp(16), MUTED, Icon.CROSS))
        contentDescription = "Close"
        asButton(this)
        setOnClickListener { host.close() }
    }

    private fun setOptions(open: Boolean) {
        if (open && tool != null) setTool(null)
        optionsOpen = open
        askingFinder = false
        if (open) showTab()
        paintOptionsButton()
        gapView?.visibility = if (optionsOpen || tool != null) View.VISIBLE else View.GONE
        optionsCard?.let { appear(it, open) }
    }

    /** On a bar: what the number is. On the card there is also room for what it does to the running game, as far as the screen can show it. */
    private fun updateNote(dragged: Int? = null) {
        val cfg = prefs.load()
        if (dragged != null) multiplier = dragged
        note?.text = when {
            !cfg.lsfgEnabled -> "Paused"
            targetsFps(cfg) -> if (wide) "Target fps" else "Adds what is missing"
            cfg.adaptiveEnabled -> "Frame rate"
            wide -> "Frame rate"
            else -> {
                // Until the game has been measured, the usual 30 fps stands in for it.
                val game = host.gameFps().takeIf { it > 0 } ?: 30
                "$game → ${(game * multiplier).coerceAtMost(host.refreshHz.coerceAtLeast(60)).coerceAtLeast(game)} fps"
            }
        }
    }

    // --- all options --------------------------------------------------------------------------

    private fun optionsCard(): View = LinearLayout(ctx).apply {
        // The tabs reach into the padding, so that their names line up with the rows below.
        clipToPadding = false
        clipChildren = false
        isClickable = true
        orientation = LinearLayout.VERTICAL
        val tabs = row().also { tabStrip = it }
        val strip = clipped(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(tabs) })
        val finder = link("Find my settings", SOFT) { askingFinder = true; showTab() }
        val end = link("End session", RED) { host.endSession() }
        val list = CappedScroll(ctx).apply {
            isVerticalScrollBarEnabled = false // it would cover the values
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(20))
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }.also { body = it })
        }
        bodyScroll = list
        val scroll = clipped(list)
        val free = space.height - space.top - space.bottom - 2 * dp(MARGIN)
        if (wide) {
            background = card(24)
            setPadding(dp(20), dp(6), dp(20), dp(8))
            addView(row().apply {
                addView(strip, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = -dp(12) })
                addView(finder)
                addView(end, LinearLayout.LayoutParams(WRAP, dp(44)).apply { leftMargin = dp(20) })
            })
            list.cap = minOf(dp(3 * ROW + 18), free - dp(BAR + 6 + 44 + 14)).coerceAtLeast(dp(ROW))
            addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP))
        } else {
            addView(strip, LinearLayout.LayoutParams(MATCH, dp(48)).apply { leftMargin = -dp(8); rightMargin = -dp(8) })
            list.cap = minOf(dp(8 * ROW), free - dp(270 + 48 + 52)).coerceAtLeast(dp(2 * ROW))
            addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(row().apply {
                addView(finder)
                addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                addView(end)
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
    }

    /** Keeps what scrolls inside its own space; the views around it let their children stick out. */
    private fun clipped(v: View) = FrameLayout(ctx).apply { addView(v, FrameLayout.LayoutParams(MATCH, if (v is CappedScroll) WRAP else MATCH)) }

    private fun showTab() {
        val b = body ?: return
        val strip = tabStrip ?: return
        live.clear()
        strip.removeAllViews()
        for (t in Tab.values()) {
            val on = t == tab && !askingFinder
            strip.addView(text(t.label, if (wide) 15f else 14f, if (on) WHITE else MUTED, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                background = shape(if (on) BUTTON_ON else Color.TRANSPARENT, 20)
                setPadding(dp(if (wide) 14 else 9), 0, dp(if (wide) 14 else 9), 0)
                isSelected = on
                asButton(this)
                setOnClickListener {
                    tab = t
                    askingFinder = false
                    showTab()
                }
            }, LinearLayout.LayoutParams(WRAP, dp(40)))
        }
        b.removeAllViews()
        bodyScroll?.scrollTo(0, 0)
        val cfg = prefs.load()
        if (askingFinder) askFinder(b)
        else when (tab) {
            Tab.GENERAL -> general(b, cfg)
            Tab.PICTURE -> picture(b, cfg)
            Tab.TIMING -> timing(b, cfg)
            Tab.DISPLAY -> display(b, cfg)
        }
    }

    private fun askFinder(b: LinearLayout) {
        b.addView(paragraph("Tries a few settings in this game for up to 30 seconds. Keep moving while it runs; the picture can stutter."))
        b.addView(buttons("Start test" to {
            askingFinder = false
            found = null
            optionsOpen = false
            host.rebuild()
            host.close()
            host.startFinder()
        }, "Cancel" to { askingFinder = false; showTab() }))
    }

    private fun general(b: LinearLayout, cfg: LsfgConfig) {
        found?.let { r ->
            b.addView(paragraph(SettingsFinder.text(r)))
            if (r is SettingsFinder.Result.Found) b.addView(buttons("Use these" to {
                found = null
                Log.i(TAG, "live: found settings=${r.setting}")
                prefs.setModel(if (r.setting.lsfg4) Model.Lsfg4 else Model.Fast31)
                prefs.setFlowScale(r.setting.flowScale)
                host.paramsChanged()
                host.rebuild()
            }, "Not now" to { found = null; showTab() }))
        }
        val preset = cfg.activePreset()
        // Only when the GPU can run them and they have been prepared.
        val fp16 = runCatching { NativeBridge.isFramegenFp16Supported(File(ctx.filesDir, "spirv").absolutePath) }.getOrDefault(false)
        columns(b, listOf(
            choice("Preset", QuickPreset.values().map { it to it.label }, preset, { if (prefs.load().activePreset() == null) "Custom" else "" }, { prefs.load().activePreset() }) {
                Log.i(TAG, "live: preset=$it")
                prefs.applyPreset(it)
                host.setPaused(false)
                host.paramsChanged()
                host.rebuild()
            },
            switch("Touch mode", cfg.touchMode, { "Turn off when you use a controller." }) {
                prefs.setTouchMode(it)
                soon()
            },
            // Only matters with Touch mode on, which its own line says.
            switch("No ghosting in touch mode", prefs.solidTouch(), { SolidTouch.status(ctx) }, { ShizukuNeed.solidTouch(ctx) }) {
                prefs.setSolidTouch(it)
                soon()
            },
        ), listOfNotNull(
            switch("Remember for this game", cfg.perGameSettings) {
                prefs.setPerGameSettings(it)
                // Start from what is set now; changes during play are saved when the session ends.
                if (it) cfg.targetPackage?.let { pkg -> prefs.saveProfile(pkg) }
            },
            switch("GPU priority", cfg.gpuPriority, {
                // The driver decides, and many refuse. Then the switch does nothing, so say it.
                val engine = runCatching { NativeBridge.getEngineStatus() }.getOrDefault("")
                if (prefs.load().gpuPriority && engine.startsWith("LSFG") && " · priority" !in engine) "This phone doesn't allow it, so it has no effect here." else "Can lower the delay."
            }) {
                Log.i(TAG, "live: gpuPriority=$it")
                prefs.setGpuPriority(it)
                changed()
            },
            switch("HDR mode", cfg.hdrMode) {
                Log.i(TAG, "live: hdr=$it")
                prefs.setHdr(it)
                changed()
            },
            if (fp16) switch("FP16 shaders", cfg.framegenFp16) {
                Log.i(TAG, "live: framegenFp16=$it")
                prefs.setFramegenFp16(it)
                changed()
            } else null,
        ))
        b.addView(paragraph("").also { tv ->
            live {
                val fps = host.lowFps()
                show(tv, if (fps > 0) "The game is running at about $fps fps. Frame generation makes motion look smoother, but doesn't improve the game's own performance. Lowering the game's graphics or resolution may help." else "")
            }
        })
    }

    private fun picture(b: LinearLayout, cfg: LsfgConfig) = columns(b, listOfNotNull(
        switch("Anti-artifacts", cfg.antiArtifacts) {
            Log.i(TAG, "live: antiArtifacts=$it")
            prefs.setAntiArtifacts(it)
            runCatching { NativeBridge.setAntiArtifacts(it) }
        },
        if (KeepScreenRate.available(ctx)) switch("Keep ${KeepScreenRate.highestHz(ctx)} Hz", prefs.keepScreenRate(), {
            if (prefs.keepScreenRate()) KeepScreenRate.status(ctx) else "For controllers. Uses more battery."
        }, { ShizukuNeed.screenRate(ctx) }) {
            Log.i(TAG, "live: keepScreenRate=$it")
            prefs.setKeepScreenRate(it)
            KeepScreenRate.onSwitched(ctx)
            refresh()
        } else null,
    ), listOfNotNull(
        if (lsfg4) switch("Cleaner motion", cfg.cleanMotion, { "For LSFG 4 without Adaptive." }) {
            prefs.setCleanMotion(it)
            runCatching { NativeBridge.setCleanMotion(it) }
        } else null,
        if (lsfg4) switch("Fix doubled HUD text (test)", prefs.textFix(), {
            runCatching { NativeBridge.getTextFixStatus() }.getOrDefault("").ifEmpty { "Uses a bit more power." }
        }) {
            Log.i(TAG, "live: textFix=$it")
            prefs.setTextFix(it)
            runCatching { NativeBridge.setTextFix(it) }
            refresh()
        } else null,
    ))

    private fun timing(b: LinearLayout, cfg: LsfgConfig) {
        val p = pacing(cfg)
        val caps = listOf(30, 45, 60, 90, 120, 144, 0)
        columns(b, listOf(
            choice("Style", listOf(PacingPreset.SMOOTH to "Smooth", PacingPreset.BALANCED to "Balanced", PacingPreset.LOW_LATENCY to "Low delay"),
                cfg.pacingPreset, { if (prefs.load().pacingPreset == PacingPreset.CUSTOM) "Custom" else "" }) {
                Log.i(TAG, "live: pacing=$it")
                store(PacingDefaults.forPreset(it, p))
                prefs.setPacingPreset(it)
                pushPacing()
                showTab()
            },
            choice("Screen Hz", VsyncRefreshOverride.values().map { it to if (it.hz == 0) "Auto" else "${it.hz}" }, cfg.vsyncRefreshOverride) {
                prefs.setVsyncRefreshOverride(it)
                if (prefs.load().vsyncAlignmentEnabled && it.hz > 0) setVsync(it.hz)
            },
            switch("Steadier frame timing", prefs.steadyTiming(), {
                ScreenTimingText.status(runCatching { NativeBridge.getScreenTiming() }.getOrNull(), prefs.steadyTiming())
                    .ifEmpty { "Can reduce small stutters at 30 fps ×2." }
            }) {
                Log.i(TAG, "live: steadyTiming=$it")
                prefs.setSteadyTiming(it)
                runCatching { NativeBridge.setSteadyTiming(it) }
                refresh()
            },
            switch("Match the screen (VSYNC)", cfg.vsyncAlignmentEnabled) {
                prefs.setVsyncAlignmentEnabled(it)
                // A period of 0 turns it off in the engine. With Auto the overlay sets the rate when it next opens.
                if (!it) runCatching { NativeBridge.setVsyncPeriodNs(0L) }
                else prefs.load().vsyncRefreshOverride.hz.let { hz -> if (hz > 0) setVsync(hz) }
            },
        ), listOf(
            bar("Fps limit", caps.size, caps.indexOf(cfg.targetFpsCap.coerceAtLeast(0)).let { if (it < 0) caps.size - 1 else it }, { if (caps[it] == 0) "None" else "${caps[it]}" }) {
                prefs.setTargetFpsCap(caps[it])
                pushPacing()
            },
            bar("Frames waiting", 5, p.queueDepth - 2, { "${it + 2}" }) { custom { q -> q.copy(queueDepth = it + 2) } },
            bar("Timing average", 46, Math.round((p.emaAlpha - 0.05f) / 0.01f), { "%.2f".format(0.05f + it * 0.01f) }) { custom { q -> q.copy(emaAlpha = 0.05f + it * 0.01f) } },
            bar("Outlier limit", 13, Math.round((p.outlierRatio - 2f) / 0.5f), { "%.1f×".format(2f + it * 0.5f) }) { custom { q -> q.copy(outlierRatio = 2f + it * 0.5f) } },
            bar("VSYNC slack", 9, Math.round((p.vsyncSlackMs - 1f) / 0.5f), { "%.1f ms".format(1f + it * 0.5f) }) { custom { q -> q.copy(vsyncSlackMs = 1f + it * 0.5f) } },
        ))
    }

    private fun display(b: LinearLayout, cfg: LsfgConfig) {
        val counter = listOf(
            choice("Fps counter", listOf(null to "Off", FpsCounterStyle.SIMPLE to "Simple", FpsCounterStyle.DETAILED to "Detailed"),
                cfg.fpsCounterStyle.takeIf { host.fpsCounterOn }) {
                if (it != null) prefs.setFpsCounterStyle(it)
                val on = it != null
                if (on != host.fpsCounterOn) {
                    prefs.setFpsCounterEnabled(on)
                    host.setFpsCounter(on)
                }
            },
            choice("Position", ScreenCorner.values().map { it to it.label.replace(" ", "\n") }, cfg.fpsCounterCorner) { prefs.setFpsCounterCorner(it) },
            switch("Low fps notice", prefs.lowFpsNotice(), { "Once per session, when the game stays under 25 fps." }) { prefs.setLowFpsNotice(it) },
            switch("Frame timing graph", host.frameGraphOn) {
                prefs.setFrameGraphEnabled(it)
                host.setFrameGraph(it)
            },
        )
        val sizes = (32..72 step 4).toList()
        val alphas = (15..100 step 5).toList()
        columns(b, counter, if (host.iconMode) listOf(
            bar("Icon size", sizes.size, sizes.indexOfFirst { it >= cfg.iconSizeDp }.coerceAtLeast(0), { "${sizes[it]}" }) { host.setIconSize(sizes[it]) },
            bar("Icon opacity", alphas.size, alphas.indexOfFirst { it >= (cfg.iconOpacity * 100).toInt() }.coerceAtLeast(0), { "${alphas[it]}%" }) { host.setIconOpacity(alphas[it] / 100f) },
            switch("Fade icon when not touched", cfg.iconFadeWhenIdle) { host.setIconFade(it) },
            switch("Hide icon with a controller", cfg.hideIconWithController, { host.shortcutText() }, { ShizukuNeed.controllerShortcut(ctx) }) {
                host.setIconHide(it)
                // Shizuku may have been started after the session.
                if (it && !ControllerShortcut.watching) SolidTouch.connector?.invoke()
            },
        ) else listOf(
            choice("Handle", listOf(DrawerEdge.LEFT to "Left", DrawerEdge.RIGHT to "Right", DrawerEdge.TOP to "Top", DrawerEdge.BOTTOM to "Bottom"), cfg.drawerEdge) { host.setHandleEdge(it) },
        ))
    }

    // --- timing values ------------------------------------------------------------------------

    /** What the engine uses now: the style's own values, or the user's with Custom. */
    private fun pacing(c: LsfgConfig) = PacingDefaults.forPreset(c.pacingPreset, PacingDefaults.Params(c.emaAlpha, c.outlierRatio, c.vsyncSlackMs, c.queueDepth))

    private fun store(p: PacingDefaults.Params) {
        prefs.setEmaAlpha(p.emaAlpha)
        prefs.setOutlierRatio(p.outlierRatio)
        prefs.setVsyncSlackMs(p.vsyncSlackMs)
        prefs.setQueueDepth(p.queueDepth)
    }

    /** Changing one value by hand turns the style into Custom, starting from the style's values. */
    private fun custom(change: (PacingDefaults.Params) -> PacingDefaults.Params) {
        val was = prefs.load()
        store(change(pacing(was)))
        prefs.setPacingPreset(PacingPreset.CUSTOM)
        pushPacing()
        if (was.pacingPreset != PacingPreset.CUSTOM && tab == Tab.TIMING) {
            val y = bodyScroll?.scrollY ?: 0
            showTab()
            bodyScroll?.let { it.post { it.scrollTo(0, y) } }
        }
    }

    private fun pushPacing() {
        val c = prefs.load()
        val p = pacing(c)
        runCatching { NativeBridge.setPacingParams(c.targetFpsCap, p.emaAlpha, p.outlierRatio, p.vsyncSlackMs, p.queueDepth) }
    }

    private fun setVsync(hz: Int) = runCatching { NativeBridge.setVsyncPeriodNs((1_000_000_000.0 / hz).toLong()) }

    private fun changed() {
        host.paramsChanged()
        refresh()
    }

    /** The change happens in another process; look again once it had time to. */
    private fun soon() {
        refresh()
        handler.postDelayed({ refresh() }, 700)
    }

    // --- rows ---------------------------------------------------------------------------------

    /** Two columns on a wide screen, one below the other on a narrow one. What belongs together shares a column. */
    private fun columns(parent: LinearLayout, left: List<View>, right: List<View>) {
        if (!wide) {
            for (r in left + right) parent.addView(r, LinearLayout.LayoutParams(MATCH, WRAP))
            return
        }
        for (i in 0 until maxOf(left.size, right.size)) parent.addView(LinearLayout(ctx).apply {
            addView(left.getOrNull(i) ?: View(ctx), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(right.getOrNull(i) ?: View(ctx), LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(40) })
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun label(name: String, sub: (() -> String)?): View {
        val title = text(name, 15f, TEXT)
        if (sub == null) return title
        val line = text("", 12f, MUTED)
        live { show(line, sub()) }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(3), 0, dp(3))
            addView(title)
            addView(line)
        }
    }

    /** While [locked], a tag stands where the switch would be, and a tap says what to do. What is on already can always be turned off. */
    private fun switch(name: String, initial: Boolean, sub: (() -> String)? = null, locked: (() -> Boolean)? = null, onChange: (Boolean) -> Unit): View {
        val pill = Pill(ctx, initial)
        var asked = false
        fun isLocked() = !pill.on && locked?.invoke() == true
        return row().apply {
            minimumHeight = dp(ROW)
            addView(label(name, if (locked == null) sub else ({ if (asked && isLocked()) ShizukuNeed.todo() else sub?.invoke().orEmpty() })), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(pill, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(12) })
            asSwitch(this, name) { pill.on }
            if (locked != null) {
                val tag = text(ShizukuNeed.TAG, 12f, MUTED).apply {
                    maxLines = 1
                    background = shape(BUTTON, 14)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                }
                addView(tag, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(12) })
                live {
                    val l = isLocked()
                    pill.visibility = if (l) View.GONE else View.VISIBLE
                    tag.visibility = if (l) View.VISIBLE else View.GONE
                    contentDescription = if (l) "$name, ${ShizukuNeed.TAG}" else name
                }
            }
            setOnClickListener {
                if (isLocked()) {
                    asked = !asked
                } else {
                    pill.set(!pill.on)
                    onChange(pill.on)
                }
                refresh()
            }
        }
    }

    private fun bar(name: String, steps: Int, initial: Int, format: (Int) -> String, onDone: (Int) -> Unit): View = row().apply {
        minimumHeight = dp(ROW)
        val value = text(format(initial.coerceIn(0, steps - 1)), 15f, MUTED).apply { gravity = Gravity.END; minWidth = dp(40); maxLines = 1 }
        addView(text(name, 15f, TEXT), LinearLayout.LayoutParams(dp(108), WRAP))
        addView(slider(name, steps, initial, { value.text = format(it) }, onDone), LinearLayout.LayoutParams(0, dp(ROW), 1f))
        addView(value, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(4) })
    }

    /** All choices in view, the one in use in white. [now] is for a choice that other settings can change. */
    private fun <T> choice(name: String, options: List<Pair<T, String>>, initial: T?, sub: (() -> String)? = null, now: (() -> T?)? = null, onPick: (T) -> Unit): View = row().apply {
        minimumHeight = dp(ROW)
        var selected = initial
        addView(label(name, sub), LinearLayout.LayoutParams(0, WRAP, 1f))
        val cells = options.map { (_, label) ->
            text(label, if ('\n' in label) 12f else 14f, MUTED).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(dp(if (wide) 9 else 7), 0, dp(if (wide) 9 else 7), 0)
                minWidth = dp(36)
                asButton(this)
            }
        }
        fun paint() = cells.forEachIndexed { i, c ->
            val on = options[i].first == selected
            c.setTextColor(if (on) WHITE else MUTED)
            c.background = if (on) LayerDrawable(arrayOf(shape(BUTTON_ON, 10))).apply { setLayerInset(0, 0, dp(4), 0, dp(4)) } else null
            c.setPadding(dp(if (wide) 9 else 7), 0, dp(if (wide) 9 else 7), 0)
            c.isSelected = on
        }
        cells.forEachIndexed { i, c ->
            c.setOnClickListener {
                if (options[i].first == selected) return@setOnClickListener
                selected = options[i].first
                paint()
                onPick(options[i].first)
            }
            addView(c, LinearLayout.LayoutParams(WRAP, dp(ROW)))
        }
        paint()
        if (now != null) live {
            val real = now()
            if (real != selected) {
                selected = real
                paint()
            }
        }
    }

    private fun paragraph(s: String) = text(s, 13f, SOFT).apply {
        setPadding(0, dp(6), 0, dp(6))
        visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun buttons(vararg items: Pair<String, () -> Unit>): View = row().apply {
        items.forEachIndexed { i, (label, action) ->
            addView(text(label, 14f, if (i == 0) INK else TEXT, bold = true).apply {
                gravity = Gravity.CENTER
                background = shape(if (i == 0) WHITE else BUTTON, 14)
                setPadding(dp(18), 0, dp(18), 0)
                asButton(this)
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(WRAP, dp(44)).apply { if (i > 0) leftMargin = dp(8); bottomMargin = dp(6) })
        }
    }

    private fun link(label: String, color: Int, onClick: () -> Unit) = text(label, 14f, color).apply {
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(44)
        maxLines = 1
        asButton(this)
        setOnClickListener { onClick() }
    }

    /** [onMove] runs while dragging, [onDone] once let go. */
    private fun slider(name: String, steps: Int, initial: Int, onMove: (Int) -> Unit, onDone: (Int) -> Unit) = SeekBar(ctx).apply {
        max = steps - 1
        progress = initial.coerceIn(0, steps - 1)
        contentDescription = name
        background = null
        splitTrack = false
        progressDrawable = track()
        thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(WHITE); setSize(dp(20), dp(20)) }
        thumbOffset = dp(10)
        setPadding(dp(14), 0, dp(14), 0)
        var dragging = false
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                onMove(p)
                if (!dragging) onDone(p)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                dragging = false
                onDone(progress)
            }
        })
    }

    private fun track(): Drawable {
        val h = dp(4)
        val fill = ClipDrawable(shape(WHITE, 2), Gravity.START, ClipDrawable.HORIZONTAL)
        return LayerDrawable(arrayOf(shape(TRACK, 2), fill)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
            for (i in 0..1) {
                setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
                setLayerHeight(i, h)
            }
        }
    }

    // --- small helpers ------------------------------------------------------------------------

    private fun live(update: () -> Unit) {
        live += update
        update()
    }

    private fun show(v: TextView, s: String) {
        if (v.text.toString() == s && (v.visibility == View.VISIBLE) == s.isNotEmpty()) return
        v.text = s
        v.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun heroText(size: Float) = text("", size, TEXT).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        maxLines = 1
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size * density() * textScale())
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** The phone's text size, up to what still fits on a bar. */
    private fun textScale() = ctx.resources.configuration.fontScale.coerceIn(0.85f, 1.2f)

    private fun row() = LinearLayout(ctx).apply {
        clipChildren = false
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
    }

    private fun card(radius: Int) = shape(CARD, radius)

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun asButton(v: View) {
        v.isClickable = true
        v.isFocusable = true
    }

    private fun asSwitch(v: View, name: String, on: () -> Boolean) {
        asButton(v)
        v.contentDescription = name
        v.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Switch"
                info.isCheckable = true
                @Suppress("DEPRECATION")
                info.isChecked = on()
            }
        }
    }

    private fun density() = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = Math.round(v * density())

    /** As tall as its contents, up to [cap]; only what is taller scrolls. */
    private class CappedScroll(ctx: Context) : ScrollView(ctx) {
        var cap = Int.MAX_VALUE
        override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }

    /** An on/off switch in the bar's own look. */
    class Pill(ctx: Context, initial: Boolean) : View(ctx) {
        var on = initial
            private set
        private var at = if (initial) 1f else 0f
        private val d = ctx.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var anim: ValueAnimator? = null

        fun set(value: Boolean) {
            if (on == value) return
            on = value
            anim?.cancel()
            anim = ValueAnimator.ofFloat(at, if (value) 1f else 0f).apply {
                duration = 140
                addUpdateListener { at = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((46 * d).toInt(), (28 * d).toInt())

        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            paint.color = if (at > 0.5f) WHITE else OFF
            c.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
            paint.color = if (at > 0.5f) INK else 0xFFE4E4E7.toInt()
            c.drawCircle(h / 2 + at * (width - h), h / 2, h / 2 - 3 * d, paint)
        }
    }

    private class Icon(private val size: Int, color: Int, private val kind: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        override fun getIntrinsicWidth() = size
        override fun getIntrinsicHeight() = size
        override fun draw(c: Canvas) {
            val s = bounds.width() / 24f
            paint.strokeWidth = (if (kind == CROSS) 2.6f else 1.8f) * s
            val p = Path()
            fun line(x: Float, y: Float, x2: Float, y2: Float) { p.moveTo(x * s, y * s); p.lineTo(x2 * s, y2 * s) }
            if (kind == CROSS) {
                line(4f, 4f, 20f, 20f); line(20f, 4f, 4f, 20f)
            } else {
                line(4f, 7f, 13f, 7f); line(19f, 7f, 20f, 7f); p.addCircle(16f * s, 7f * s, 2.5f * s, Path.Direction.CW)
                line(4f, 17f, 5f, 17f); line(11f, 17f, 20f, 17f); p.addCircle(8f * s, 17f * s, 2.5f * s, Path.Direction.CW)
            }
            c.save()
            c.translate(bounds.left.toFloat(), bounds.top.toFloat())
            c.drawPath(p, paint)
            c.restore()
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
        companion object { const val SLIDERS = 0; const val CROSS = 1 }
    }

    companion object {
        private const val TAG = "ControlBar"
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val WIDE_DP = 600
        private const val BAR = 72
        private const val MARGIN = 12
        private const val ROW = 44

        private const val CARD = 0xF51A1A1C.toInt()
        private const val BUTTON = 0xFF2E2E31.toInt()
        private const val BUTTON_ON = 0xFF3F3F43.toInt()
        private const val CHOSEN = 0xFF55555A.toInt()
        private const val TRACK = 0xFF48484C.toInt()
        private const val OFF = 0xFF48484C.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val INK = 0xFF1C1C1E.toInt()
        private const val TEXT = 0xFFF4F4F5.toInt()
        private const val SOFT = 0xFFD4D4D8.toInt()
        private const val MUTED = 0xFFB0B0B6.toInt()
        private const val RED = 0xFFFF9A92.toInt()
    }
}
