package com.lsfg.android.prefs

import android.content.Context
import android.content.SharedPreferences

data class LsfgConfig(
    val dllUri: String?,
    val dllDisplayName: String?,
    val shadersReady: Boolean,
    val lsfgEnabled: Boolean,
    val multiplier: Int,
    val flowScale: Float,
    /** Run LSFG 4 instead of 3.1. Experimental; the native side falls back when it cannot start. */
    val lsfg4Enabled: Boolean,
    val performanceMode: Boolean,
    val hdrMode: Boolean,
    val antiArtifacts: Boolean,
    val gpuPriority: Boolean = true,
    val cleanMotion: Boolean = true,
    /**
     * When true, the render loop loads the precompiled SPIR-V FP16 shader
     * variants from Lossless.dll (resource IDs 304..351) instead of
     * translating the DXBC FP32 set (255..302) via dxvk. Requires
     * `VK_KHR_shader_float16_int8` + `shaderFloat16` on the GPU. The UI
     * gates this via [NativeBridge.isFramegenFp16Supported] so unsupported
     * hardware never sees the toggle.
     */
    val framegenFp16: Boolean,
    val targetPackage: String?,
    val captureSource: CaptureSource,
    val legalAccepted: Boolean,
    val fpsCounterEnabled: Boolean,
    val frameGraphEnabled: Boolean,
    val drawerEdge: DrawerEdge,
    val overlayMode: OverlayMode,
    val npuPostProcessingEnabled: Boolean,
    val npuPostProcessingPreset: NpuPostProcessingPreset,
    val npuUpscaleFactor: Int,
    val npuAmount: Float,
    val npuRadius: Float,
    val npuThreshold: Float,
    val npuFp16: Boolean,
    val cpuPostProcessingEnabled: Boolean,
    val cpuPostProcessingPreset: CpuPostProcessingPreset,
    val cpuStrength: Float,
    val cpuSaturation: Float,
    val cpuVibrance: Float,
    val cpuVignette: Float,
    val gpuPostProcessingEnabled: Boolean,
    val gpuPostProcessingStage: GpuPostProcessingStage,
    val gpuPostProcessingMethod: GpuPostProcessingMethod,
    val gpuUpscaleFactor: Float,
    val gpuSharpness: Float,
    val gpuStrength: Float,
    val pacingPreset: PacingPreset,
    val vsyncAlignmentEnabled: Boolean,
    val vsyncRefreshOverride: VsyncRefreshOverride,
    val targetFpsCap: Int,
    val emaAlpha: Float,
    val outlierRatio: Float,
    val vsyncSlackMs: Float,
    val queueDepth: Int,
    val autoEnabledApps: Set<String>,
    val trustedOverlay: Boolean,
    /** Keep the overlay translucent enough for Android 12+ to let touches reach the game. */
    val touchMode: Boolean,
    /** Adaptive frame generation: aim for [adaptiveTargetFps] instead of a fixed multiplier. */
    val adaptiveEnabled: Boolean = false,
    val adaptiveTargetFps: Int = 60,
    /** The floating icon while playing. */
    val iconOpacity: Float = 1f,
    val iconSizeDp: Int = 48,
    val iconFadeWhenIdle: Boolean = true,
    /** Hide the icon while a controller is connected; hold L3 + R3 to open the menu instead. */
    val hideIconWithController: Boolean = false,
    val fpsCounterStyle: FpsCounterStyle = FpsCounterStyle.DETAILED,
    val fpsCounterCorner: ScreenCorner = ScreenCorner.TOP_LEFT,
    /** Remember frame generation settings for each game. */
    val perGameSettings: Boolean = false,
) {
    /** Adaptive mode needs LSFG 4; with 3.1 the fixed multiplier applies. */
    fun adaptiveActive(): Boolean = adaptiveEnabled && lsfg4Enabled

    /** The preset these settings match, or null when the user has their own mix. */
    fun activePreset(): QuickPreset? {
        fun detail(v: Float) = kotlin.math.abs(flowScale - v) < 0.01f
        return when {
            adaptiveEnabled || multiplier != 2 -> null
            lsfg4Enabled && cleanMotion && detail(0.75f) -> QuickPreset.QUALITY
            lsfg4Enabled && cleanMotion && detail(0.5f) -> QuickPreset.BALANCED
            !lsfg4Enabled && performanceMode && detail(0.25f) -> QuickPreset.BATTERY
            else -> null
        }
    }

    /**
     * How many frames per real frame the engine makes room for. In adaptive mode the number
     * varies, and a gap without a real frame needs one more, so this covers the target from a
     * game running at 20 fps.
     */
    fun engineMultiplier(): Int =
        if (adaptiveActive()) ((adaptiveTargetFps + 19) / 20 + 1).coerceIn(2, 8) else multiplier
}

enum class FpsCounterStyle(val prefValue: String) {
    SIMPLE("simple"),
    DETAILED("detailed");

    companion object {
        fun fromPref(value: String?): FpsCounterStyle = values().firstOrNull { it.prefValue == value } ?: DETAILED
    }
}

enum class ScreenCorner(val prefValue: String, val label: String) {
    TOP_LEFT("top_left", "Top left"),
    TOP_RIGHT("top_right", "Top right"),
    BOTTOM_LEFT("bottom_left", "Bottom left"),
    BOTTOM_RIGHT("bottom_right", "Bottom right");

    companion object {
        fun fromPref(value: String?): ScreenCorner = values().firstOrNull { it.prefValue == value } ?: TOP_LEFT
    }
}

/** One-tap settings in the in-game menu. */
enum class QuickPreset(val label: String) {
    QUALITY("Quality"),
    BALANCED("Balanced"),
    BATTERY("Battery"),
}

enum class DrawerEdge(val prefValue: String) {
    LEFT("left"),
    RIGHT("right"),
    TOP("top"),
    BOTTOM("bottom");

    companion object {
        fun fromPref(value: String?): DrawerEdge =
            values().firstOrNull { it.prefValue == value } ?: RIGHT
    }
}

/** The look of the in-game menu. */
enum class MenuStyle(val prefValue: String) {
    BAR("bar"),
    CLASSIC("classic");

    companion object {
        fun fromPref(value: String?): MenuStyle = values().firstOrNull { it.prefValue == value } ?: BAR
    }
}

/**
 * In-game settings overlay entry affordance.
 *
 *  - [ICON_BUTTON] (default): a small draggable circular icon floats on top of the
 *    target app. Tapping it opens the same settings panel from the chosen edge.
 *  - [DRAWER]: legacy edge-swipe handle. Reliable on most devices but a few OEM
 *    skins clip TYPE_APPLICATION_OVERLAY edges so the user can end up unable to
 *    drag the drawer back closed — see the warning shown in the UI.
 */
enum class OverlayMode(val prefValue: String) {
    ICON_BUTTON("icon_button"),
    DRAWER("drawer");

    companion object {
        fun fromPref(value: String?): OverlayMode =
            values().firstOrNull { it.prefValue == value } ?: ICON_BUTTON
    }
}

enum class CaptureSource(val prefValue: String) {
    MEDIA_PROJECTION("media_projection"),
    SHIZUKU("shizuku"),
    ROOT("root");

    companion object {
        fun fromPref(value: String?): CaptureSource =
            values().firstOrNull { it.prefValue == value } ?: MEDIA_PROJECTION
    }
}

/**
 * NPU enhance presets. Every entry maps to a handcrafted NNAPI graph built
 * inside nnapi_postprocess.cpp — OFF produces no graph, any other value
 * requires a dedicated NNAPI accelerator.
 */
enum class NpuPostProcessingPreset(val prefValue: String, val nativeValue: Int) {
    OFF("off", 0),
    SHARPEN("sharpen", 1),
    DETAIL_BOOST("detail_boost", 2),
    CHROMA_CLEAN("chroma_clean", 3),
    GAME_CRISP("game_crisp", 4);

    companion object {
        fun fromPref(value: String?): NpuPostProcessingPreset =
            values().firstOrNull { it.prefValue == value } ?: OFF
    }
}

/**
 * CPU post-process presets. Pure CPU pixel work that runs after the NPU
 * stage on the blit thread. Keep it cheap: these kernels fit in a couple
 * of milliseconds for 1080p.
 */
enum class CpuPostProcessingPreset(val prefValue: String, val nativeValue: Int) {
    OFF("off", 0),
    ENHANCE_LUT("enhance_lut", 1),
    WARM("warm", 2),
    COOL("cool", 3),
    VIGNETTE("vignette", 4),
    GAMER_SHARP("gamer_sharp", 5),
    CINEMATIC("cinematic", 6);

    companion object {
        fun fromPref(value: String?): CpuPostProcessingPreset =
            values().firstOrNull { it.prefValue == value } ?: OFF
    }
}

enum class GpuPostProcessingStage(val prefValue: String, val nativeValue: Int) {
    BEFORE_LSFG("before_lsfg", 0),
    AFTER_LSFG("after_lsfg", 1);

    companion object {
        fun fromPref(value: String?): GpuPostProcessingStage =
            values().firstOrNull { it.prefValue == value } ?: AFTER_LSFG
    }
}

enum class PacingPreset(val prefValue: String) {
    SMOOTH("smooth"),
    BALANCED("balanced"),
    LOW_LATENCY("low_latency"),
    CUSTOM("custom");

    companion object {
        fun fromPref(value: String?): PacingPreset =
            values().firstOrNull { it.prefValue == value } ?: BALANCED
    }
}

enum class VsyncRefreshOverride(val prefValue: String, val hz: Int) {
    AUTO("auto", 0),
    HZ_60("60", 60),
    HZ_90("90", 90),
    HZ_120("120", 120),
    HZ_144("144", 144);

    companion object {
        fun fromPref(value: String?): VsyncRefreshOverride =
            values().firstOrNull { it.prefValue == value } ?: AUTO
    }
}

enum class GpuPostProcessingMethod(val prefValue: String, val nativeValue: Int) {
    FSR1_EASU_RCAS("fsr1_easu_rcas", 0),
    AMD_CAS("amd_cas", 1),
    NVIDIA_NIS("nvidia_nis", 2),
    LANCZOS("lanczos", 3),
    BICUBIC("bicubic", 4),
    BILINEAR("bilinear", 5),
    CATMULL_ROM("catmull_rom", 6),
    MITCHELL_NETRAVALI("mitchell_netravali", 7),
    ANIME4K_ULTRAFAST("anime4k_ultrafast", 8),
    ANIME4K_RESTORE("anime4k_restore", 9),
    XBRZ("xbrz", 10),
    EDGE_DIRECTED("edge_directed", 11),
    UNSHARP_MASK("unsharp_mask", 12),
    LUMA_SHARPEN("luma_sharpen", 13),
    CONTRAST_ADAPTIVE("contrast_adaptive", 14),
    DEBAND("deband", 15);

    companion object {
        fun fromPref(value: String?): GpuPostProcessingMethod =
            values().firstOrNull { it.prefValue == value } ?: FSR1_EASU_RCAS
    }
}

object PacingDefaults {
    const val EMA_ALPHA: Float = 0.125f
    const val OUTLIER_RATIO: Float = 4.0f
    const val VSYNC_SLACK_MS: Float = 2.0f
    const val QUEUE_DEPTH: Int = 4
    const val TARGET_FPS_CAP: Int = 0
    const val VSYNC_ALIGNMENT: Boolean = true

    data class Params(val emaAlpha: Float, val outlierRatio: Float, val vsyncSlackMs: Float, val queueDepth: Int)

    fun forPreset(preset: PacingPreset, custom: Params): Params = when (preset) {
        PacingPreset.SMOOTH -> Params(0.08f, 6.0f, 3.0f, 6)
        PacingPreset.BALANCED -> Params(EMA_ALPHA, OUTLIER_RATIO, VSYNC_SLACK_MS, QUEUE_DEPTH)
        PacingPreset.LOW_LATENCY -> Params(0.2f, 3.0f, 1.5f, 2)
        PacingPreset.CUSTOM -> custom
    }
}

class LsfgPreferences(ctx: Context) {

    private val prefs: SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(): LsfgConfig = LsfgConfig(
        dllUri = prefs.getString(KEY_DLL_URI, null),
        dllDisplayName = prefs.getString(KEY_DLL_NAME, null),
        shadersReady = prefs.getBoolean(KEY_SHADERS_READY, false),
        lsfgEnabled = prefs.getBoolean(KEY_LSFG_ENABLED, true),
        multiplier = prefs.getInt(KEY_MULTIPLIER, 2).coerceIn(2, 8),
        flowScale = prefs.getFloat(KEY_FLOW_SCALE, 0.5f).coerceIn(0.25f, 1.0f),
        performanceMode = prefs.getBoolean(KEY_PERF, true),
        hdrMode = prefs.getBoolean(KEY_HDR, false),
        antiArtifacts = prefs.getBoolean(KEY_ANTI_ARTIFACTS, false),
        gpuPriority = prefs.getBoolean(KEY_GPU_PRIORITY, true),
        cleanMotion = prefs.getBoolean(KEY_CLEAN_MOTION, true),
        framegenFp16 = prefs.getBoolean(KEY_FRAMEGEN_FP16, false),
        lsfg4Enabled = prefs.getBoolean(KEY_LSFG4, true),
        targetPackage = prefs.getString(KEY_TARGET, null),
        captureSource = CaptureSource.fromPref(prefs.getString(KEY_CAPTURE_SOURCE, null)),
        legalAccepted = prefs.getBoolean(KEY_LEGAL, false),
        fpsCounterEnabled = prefs.getBoolean(KEY_FPS_COUNTER, false),
        frameGraphEnabled = prefs.getBoolean(KEY_FRAME_GRAPH, false),
        drawerEdge = DrawerEdge.fromPref(prefs.getString(KEY_DRAWER_EDGE, null)),
        overlayMode = OverlayMode.fromPref(prefs.getString(KEY_OVERLAY_MODE, null)),
        npuPostProcessingEnabled = prefs.getBoolean(KEY_NPU_POST, false),
        npuPostProcessingPreset = NpuPostProcessingPreset.fromPref(prefs.getString(KEY_NPU_PRESET, null)),
        npuUpscaleFactor = prefs.getInt(KEY_NPU_UPSCALE, 1).coerceIn(1, 2),
        npuAmount = prefs.getFloat(KEY_NPU_AMOUNT, 0.5f).coerceIn(0f, 1f),
        npuRadius = prefs.getFloat(KEY_NPU_RADIUS, 1.0f).coerceIn(0.5f, 2.0f),
        npuThreshold = prefs.getFloat(KEY_NPU_THRESHOLD, 0.0f).coerceIn(0f, 1f),
        npuFp16 = prefs.getBoolean(KEY_NPU_FP16, true),
        cpuPostProcessingEnabled = prefs.getBoolean(KEY_CPU_POST, false),
        cpuPostProcessingPreset = CpuPostProcessingPreset.fromPref(prefs.getString(KEY_CPU_PRESET, null)),
        cpuStrength = prefs.getFloat(KEY_CPU_STRENGTH, 0.5f).coerceIn(0f, 1f),
        cpuSaturation = prefs.getFloat(KEY_CPU_SATURATION, 0.5f).coerceIn(0f, 1f),
        cpuVibrance = prefs.getFloat(KEY_CPU_VIBRANCE, 0.0f).coerceIn(0f, 1f),
        cpuVignette = prefs.getFloat(KEY_CPU_VIGNETTE, 0.0f).coerceIn(0f, 1f),
        gpuPostProcessingEnabled = prefs.getBoolean(KEY_GPU_POST, false),
        gpuPostProcessingStage = GpuPostProcessingStage.fromPref(prefs.getString(KEY_GPU_STAGE, null)),
        gpuPostProcessingMethod = GpuPostProcessingMethod.fromPref(prefs.getString(KEY_GPU_METHOD, null)),
        gpuUpscaleFactor = prefs.getFloat(KEY_GPU_UPSCALE, 1.0f).coerceIn(1.0f, 2.0f),
        gpuSharpness = prefs.getFloat(KEY_GPU_SHARPNESS, 0.5f).coerceIn(0f, 1f),
        gpuStrength = prefs.getFloat(KEY_GPU_STRENGTH, 0.5f).coerceIn(0f, 1f),
        pacingPreset = PacingPreset.fromPref(prefs.getString(KEY_PACING_PRESET, null)),
        vsyncAlignmentEnabled = prefs.getBoolean(KEY_VSYNC_ALIGN, PacingDefaults.VSYNC_ALIGNMENT),
        vsyncRefreshOverride = VsyncRefreshOverride.fromPref(prefs.getString(KEY_VSYNC_OVERRIDE, null)),
        targetFpsCap = prefs.getInt(KEY_TARGET_FPS_CAP, PacingDefaults.TARGET_FPS_CAP).coerceIn(0, 240),
        emaAlpha = prefs.getFloat(KEY_EMA_ALPHA, PacingDefaults.EMA_ALPHA).coerceIn(0.05f, 0.5f),
        outlierRatio = prefs.getFloat(KEY_OUTLIER_RATIO, PacingDefaults.OUTLIER_RATIO).coerceIn(2.0f, 8.0f),
        vsyncSlackMs = prefs.getFloat(KEY_VSYNC_SLACK_MS, PacingDefaults.VSYNC_SLACK_MS).coerceIn(1.0f, 5.0f),
        queueDepth = prefs.getInt(KEY_QUEUE_DEPTH, PacingDefaults.QUEUE_DEPTH).coerceIn(2, 6),
        autoEnabledApps = decodeAutoEnabledApps(prefs.getString(KEY_AUTO_ENABLED_APPS, null)),
        trustedOverlay = prefs.getBoolean(KEY_TRUSTED_OVERLAY, false),
        touchMode = touchModeOn(),
        adaptiveEnabled = prefs.getBoolean(KEY_ADAPTIVE, false),
        adaptiveTargetFps = prefs.getInt(KEY_ADAPTIVE_TARGET, 60).coerceIn(30, 240),
        iconOpacity = prefs.getFloat(KEY_ICON_OPACITY, 1f).coerceIn(0.15f, 1f),
        iconSizeDp = prefs.getInt(KEY_ICON_SIZE, 48).coerceIn(32, 72),
        iconFadeWhenIdle = prefs.getBoolean(KEY_ICON_FADE, true),
        hideIconWithController = prefs.getBoolean(KEY_ICON_HIDE_CONTROLLER, false),
        fpsCounterStyle = FpsCounterStyle.fromPref(prefs.getString(KEY_FPS_STYLE, null)),
        fpsCounterCorner = ScreenCorner.fromPref(prefs.getString(KEY_FPS_CORNER, null)),
        perGameSettings = prefs.getBoolean(KEY_PER_GAME, false),
    )

    fun setAdaptiveEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_ADAPTIVE, value).apply()
    fun setAdaptiveTargetFps(value: Int) = prefs.edit().putInt(KEY_ADAPTIVE_TARGET, value.coerceIn(30, 240)).apply()
    fun setIconOpacity(value: Float) = prefs.edit().putFloat(KEY_ICON_OPACITY, value.coerceIn(0.15f, 1f)).apply()
    fun setIconSizeDp(value: Int) = prefs.edit().putInt(KEY_ICON_SIZE, value.coerceIn(32, 72)).apply()
    fun setIconFadeWhenIdle(value: Boolean) = prefs.edit().putBoolean(KEY_ICON_FADE, value).apply()
    fun setHideIconWithController(value: Boolean) = prefs.edit().putBoolean(KEY_ICON_HIDE_CONTROLLER, value).apply()
    fun setFpsCounterStyle(value: FpsCounterStyle) = prefs.edit().putString(KEY_FPS_STYLE, value.prefValue).apply()
    fun setFpsCounterCorner(value: ScreenCorner) = prefs.edit().putString(KEY_FPS_CORNER, value.prefValue).apply()
    /** L3 + R3 has opened or closed the menu at least once, so hiding the icon is safe. */
    fun shortcutSeen(): Boolean = prefs.getBoolean(KEY_SHORTCUT_SEEN, false)
    fun setShortcutSeen() = prefs.edit().putBoolean(KEY_SHORTCUT_SEEN, true).apply()
    fun setPerGameSettings(value: Boolean) = prefs.edit().putBoolean(KEY_PER_GAME, value).apply()

    /** Frame generation settings of one preset; the caller restarts the engine. */
    fun applyPreset(preset: QuickPreset) {
        val e = prefs.edit().putBoolean(KEY_LSFG_ENABLED, true).putBoolean(KEY_ADAPTIVE, false).putInt(KEY_MULTIPLIER, 2)
        when (preset) {
            QuickPreset.QUALITY -> e.putBoolean(KEY_LSFG4, true).putFloat(KEY_FLOW_SCALE, 0.75f).putBoolean(KEY_CLEAN_MOTION, true)
            QuickPreset.BALANCED -> e.putBoolean(KEY_LSFG4, true).putFloat(KEY_FLOW_SCALE, 0.5f).putBoolean(KEY_CLEAN_MOTION, true)
            QuickPreset.BATTERY -> e.putBoolean(KEY_LSFG4, false).putBoolean(KEY_PERF, true).putFloat(KEY_FLOW_SCALE, 0.25f)
        }
        e.apply()
    }

    // --- Per-game settings -----------------------------------------------------------------

    private val profiles: SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PROFILES_FILE, Context.MODE_PRIVATE)

    fun hasProfile(pkg: String): Boolean = profiles.contains(pkg)

    /** Saves the current frame generation settings for [pkg]. */
    fun saveProfile(pkg: String) {
        val o = org.json.JSONObject()
        for (k in PROFILE_KEYS) {
            when (val v = prefs.all[k]) { null -> Unit; else -> o.put(k, v) }
        }
        profiles.edit().putString(pkg, o.toString()).apply()
    }

    /** Loads the settings saved for [pkg]. Returns false when there are none. */
    fun applyProfile(pkg: String): Boolean {
        val o = runCatching { org.json.JSONObject(profiles.getString(pkg, null) ?: return false) }.getOrNull() ?: return false
        val e = prefs.edit()
        for (k in PROFILE_KEYS) {
            if (!o.has(k)) continue
            when (val v = o.get(k)) {
                is Boolean -> e.putBoolean(k, v)
                is Int -> if (k == KEY_FLOW_SCALE) e.putFloat(k, v.toFloat()) else e.putInt(k, v)
                is Double -> e.putFloat(k, v.toFloat())
                is Float -> e.putFloat(k, v)
            }
        }
        e.commit()
        return true
    }

    fun forgetProfile(pkg: String) = profiles.edit().remove(pkg).apply()

    // --- Backup ------------------------------------------------------------------------------

    /** All settings and per-game settings as JSON. Leaves out the DLL and what depends on it. */
    fun exportJson(): String {
        val settings = org.json.JSONObject()
        for ((k, v) in prefs.all) {
            if (k in NOT_EXPORTED || v == null) continue
            val t = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> continue }
            settings.put(k, org.json.JSONObject().put("t", t).put("v", v))
        }
        val games = org.json.JSONObject()
        for ((k, v) in profiles.all) if (v is String) games.put(k, v)
        return org.json.JSONObject()
            .put("app", "LSFG 4 Android").put("format", 1)
            .put("settings", settings).put("games", games)
            .toString(2)
    }

    /** Replaces settings with those in [json]. Returns how many were read; throws if it isn't a backup. */
    fun importJson(json: String): Int {
        val root = org.json.JSONObject(json)
        require(root.optString("app") == "LSFG 4 Android") { "This isn't an LSFG 4 Android settings file." }
        val settings = root.getJSONObject("settings")
        val e = prefs.edit()
        var n = 0
        for (k in settings.keys()) {
            if (k in NOT_EXPORTED || !k.matches(Regex("[a-z0-9_]{1,64}"))) continue
            val item = settings.optJSONObject(k) ?: continue
            when (item.optString("t")) {
                "b" -> e.putBoolean(k, item.getBoolean("v"))
                "i" -> e.putInt(k, item.getInt("v"))
                "l" -> e.putLong(k, item.getLong("v"))
                "f" -> e.putFloat(k, item.getDouble("v").toFloat())
                "s" -> e.putString(k, item.getString("v"))
                else -> continue
            }
            n++
        }
        e.commit()
        root.optJSONObject("games")?.let { games ->
            val pe = profiles.edit()
            for (k in games.keys()) pe.putString(k, games.getString(k))
            pe.apply()
        }
        return n
    }

    fun getAutoEnabledApps(): Set<String> =
        decodeAutoEnabledApps(prefs.getString(KEY_AUTO_ENABLED_APPS, null))

    fun setAutoEnabledApps(value: Set<String>) {
        prefs.edit()
            .putString(KEY_AUTO_ENABLED_APPS, value.joinToString("\n"))
            .apply()
    }

    fun setDll(uri: String, displayName: String) = prefs.edit()
        .putString(KEY_DLL_URI, uri)
        .putString(KEY_DLL_NAME, displayName)
        .putBoolean(KEY_SHADERS_READY, false)
        .apply()

    fun setShadersReady(ready: Boolean) = prefs.edit()
        .putBoolean(KEY_SHADERS_READY, ready)
        .apply()

    fun setLsfgEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_LSFG_ENABLED, value).apply()
    fun setMultiplier(value: Int) = prefs.edit().putInt(KEY_MULTIPLIER, value).apply()
    fun setFlowScale(value: Float) = prefs.edit().putFloat(KEY_FLOW_SCALE, value).apply()
    fun setPerformance(value: Boolean) = prefs.edit().putBoolean(KEY_PERF, value).apply()
    fun setHdr(value: Boolean) = prefs.edit().putBoolean(KEY_HDR, value).apply()
    fun setAntiArtifacts(value: Boolean) = prefs.edit().putBoolean(KEY_ANTI_ARTIFACTS, value).apply()
    fun setLsfg4Enabled(value: Boolean) = prefs.edit().putBoolean(KEY_LSFG4, value).apply()
    fun setFramegenFp16(value: Boolean) = prefs.edit().putBoolean(KEY_FRAMEGEN_FP16, value).apply()
    fun setTargetPackage(pkg: String?) = prefs.edit().putString(KEY_TARGET, pkg).apply()
    fun setCaptureSource(value: CaptureSource) = prefs.edit()
        .putString(KEY_CAPTURE_SOURCE, value.prefValue)
        .apply()
    fun setLegalAccepted(value: Boolean) = prefs.edit().putBoolean(KEY_LEGAL, value).apply()
    fun setFpsCounterEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_FPS_COUNTER, value).apply()
    fun setFrameGraphEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_FRAME_GRAPH, value).apply()
    fun setDrawerEdge(value: DrawerEdge) = prefs.edit()
        .putString(KEY_DRAWER_EDGE, value.prefValue)
        .apply()
    fun menuStyle(): MenuStyle = MenuStyle.fromPref(prefs.getString(KEY_MENU_STYLE, null))
    fun setMenuStyle(value: MenuStyle) = prefs.edit().putString(KEY_MENU_STYLE, value.prefValue).apply()

    fun setOverlayMode(value: OverlayMode) = prefs.edit()
        .putString(KEY_OVERLAY_MODE, value.prefValue)
        .apply()
    fun setNpuPostProcessingEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_NPU_POST, value).apply()
    fun setNpuPostProcessingPreset(value: NpuPostProcessingPreset) = prefs.edit()
        .putString(KEY_NPU_PRESET, value.prefValue)
        .apply()
    fun setNpuUpscaleFactor(value: Int) = prefs.edit().putInt(KEY_NPU_UPSCALE, value.coerceIn(1, 2)).apply()
    fun setNpuAmount(value: Float) = prefs.edit().putFloat(KEY_NPU_AMOUNT, value.coerceIn(0f, 1f)).apply()
    fun setNpuRadius(value: Float) = prefs.edit().putFloat(KEY_NPU_RADIUS, value.coerceIn(0.5f, 2.0f)).apply()
    fun setNpuThreshold(value: Float) = prefs.edit().putFloat(KEY_NPU_THRESHOLD, value.coerceIn(0f, 1f)).apply()
    fun setNpuFp16(value: Boolean) = prefs.edit().putBoolean(KEY_NPU_FP16, value).apply()
    fun setCpuPostProcessingEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_CPU_POST, value).apply()
    fun setCpuPostProcessingPreset(value: CpuPostProcessingPreset) = prefs.edit()
        .putString(KEY_CPU_PRESET, value.prefValue)
        .apply()
    fun setCpuStrength(value: Float) = prefs.edit().putFloat(KEY_CPU_STRENGTH, value.coerceIn(0f, 1f)).apply()
    fun setCpuSaturation(value: Float) = prefs.edit().putFloat(KEY_CPU_SATURATION, value.coerceIn(0f, 1f)).apply()
    fun setCpuVibrance(value: Float) = prefs.edit().putFloat(KEY_CPU_VIBRANCE, value.coerceIn(0f, 1f)).apply()
    fun setCpuVignette(value: Float) = prefs.edit().putFloat(KEY_CPU_VIGNETTE, value.coerceIn(0f, 1f)).apply()
    fun setGpuPostProcessingEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_GPU_POST, value).apply()
    fun setGpuPostProcessingStage(value: GpuPostProcessingStage) = prefs.edit()
        .putString(KEY_GPU_STAGE, value.prefValue)
        .apply()
    fun setGpuPostProcessingMethod(value: GpuPostProcessingMethod) = prefs.edit()
        .putString(KEY_GPU_METHOD, value.prefValue)
        .apply()
    fun setGpuUpscaleFactor(value: Float) = prefs.edit()
        .putFloat(KEY_GPU_UPSCALE, value.coerceIn(1.0f, 2.0f))
        .apply()
    fun setGpuSharpness(value: Float) = prefs.edit()
        .putFloat(KEY_GPU_SHARPNESS, value.coerceIn(0f, 1f))
        .apply()
    fun setGpuStrength(value: Float) = prefs.edit()
        .putFloat(KEY_GPU_STRENGTH, value.coerceIn(0f, 1f))
        .apply()

    fun setCleanMotion(value: Boolean) = prefs.edit().putBoolean(KEY_CLEAN_MOTION, value).apply()
    fun setGpuPriority(value: Boolean) = prefs.edit().putBoolean(KEY_GPU_PRIORITY, value).apply()
    fun setPacingPreset(value: PacingPreset) = prefs.edit()
        .putString(KEY_PACING_PRESET, value.prefValue)
        .apply()
    fun setVsyncAlignmentEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_VSYNC_ALIGN, value).apply()
    fun setVsyncRefreshOverride(value: VsyncRefreshOverride) = prefs.edit()
        .putString(KEY_VSYNC_OVERRIDE, value.prefValue)
        .apply()
    fun setTargetFpsCap(value: Int) = prefs.edit().putInt(KEY_TARGET_FPS_CAP, value.coerceIn(0, 240)).apply()
    fun setEmaAlpha(value: Float) = prefs.edit().putFloat(KEY_EMA_ALPHA, value.coerceIn(0.05f, 0.5f)).apply()
    fun setOutlierRatio(value: Float) = prefs.edit().putFloat(KEY_OUTLIER_RATIO, value.coerceIn(2.0f, 8.0f)).apply()
    fun setVsyncSlackMs(value: Float) = prefs.edit().putFloat(KEY_VSYNC_SLACK_MS, value.coerceIn(1.0f, 5.0f)).apply()
    fun setQueueDepth(value: Int) = prefs.edit().putInt(KEY_QUEUE_DEPTH, value.coerceIn(2, 6)).apply()

    /** Until the user picks a value: on for touch play, off while a controller is connected. */
    fun touchModeOn(): Boolean =
        prefs.getBoolean(KEY_TOUCH_MODE, !com.lsfg.android.session.Controllers.connected())

    /** Keeps HUD text from doubling. Off until it is tested on more phones and games. */
    fun textFix(): Boolean = prefs.getBoolean(KEY_TEXT_FIX, false)
    fun setTextFix(value: Boolean) = prefs.edit().putBoolean(KEY_TEXT_FIX, value).apply()

    /** Shows frames at planned display refreshes. A small gain at 30 fps x2, so it stays optional. */
    fun steadyTiming(): Boolean = prefs.getBoolean(KEY_STEADY_TIMING, false)
    fun setSteadyTiming(value: Boolean) = prefs.edit().putBoolean(KEY_STEADY_TIMING, value).apply()

    /** One short line during a game that runs slowly by itself. */
    fun lowFpsNotice(): Boolean = prefs.getBoolean(KEY_LOW_FPS_NOTICE, true)
    fun setLowFpsNotice(value: Boolean) = prefs.edit().putBoolean(KEY_LOW_FPS_NOTICE, value).apply()

    /** Touch mode without ghosting, through Shizuku or root. */
    fun solidTouch(): Boolean = prefs.getBoolean(KEY_SOLID_TOUCH, false)
    fun setSolidTouch(value: Boolean) = prefs.edit().putBoolean(KEY_SOLID_TOUCH, value).commit()

    /** The system's touch limit from before a session, until it is put back; "" when it wasn't set. */
    fun touchLimitToRestore(): String? = prefs.getString(KEY_TOUCH_LIMIT, null)
    fun setTouchLimitToRestore(value: String?) {
        prefs.edit().apply { if (value == null) remove(KEY_TOUCH_LIMIT) else putString(KEY_TOUCH_LIMIT, value) }.commit()
    }

    /** The setup guide opens by itself only once. */
    fun setupSeen(): Boolean = prefs.getBoolean(KEY_SETUP_SEEN, false)
    fun setSetupSeen() = prefs.edit().putBoolean(KEY_SETUP_SEEN, true).apply()

    /** The screen stays at its highest refresh rate during a session, through Shizuku or root. */
    fun keepScreenRate(): Boolean = prefs.getBoolean(KEY_KEEP_RATE, false)
    fun setKeepScreenRate(value: Boolean) = prefs.edit().putBoolean(KEY_KEEP_RATE, value).commit()

    /** The system's refresh rate settings from before a session, until they are put back. */
    fun screenRateToRestore(): String? = prefs.getString(KEY_RATE_BEFORE, null)
    fun setScreenRateToRestore(value: String?) {
        prefs.edit().apply { if (value == null) remove(KEY_RATE_BEFORE) else putString(KEY_RATE_BEFORE, value) }.commit()
    }

    fun setTouchMode(value: Boolean) = prefs.edit().putBoolean(KEY_TOUCH_MODE, value).apply()

    /** Calls [onChange] on the main thread. Keep the result; pass it to [stopWatchingTouchMode]. */
    fun watchTouchMode(onChange: (Boolean) -> Unit): android.content.SharedPreferences.OnSharedPreferenceChangeListener {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_TOUCH_MODE || key == KEY_SOLID_TOUCH) onChange(touchModeOn())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    /** Calls [onChange] on the main thread when the FPS counter's style or corner changes. */
    fun watchFpsCounter(onChange: (FpsCounterStyle, ScreenCorner) -> Unit): android.content.SharedPreferences.OnSharedPreferenceChangeListener {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_FPS_STYLE || key == KEY_FPS_CORNER) load().let { onChange(it.fpsCounterStyle, it.fpsCounterCorner) }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    fun stopWatchingTouchMode(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    fun setTrustedOverlay(value: Boolean) = prefs.edit().putBoolean(KEY_TRUSTED_OVERLAY, value).apply()

    companion object {
        private const val FILE = "lsfg_prefs"
        private const val PROFILES_FILE = "lsfg_game_profiles"
        private const val KEY_ADAPTIVE = "adaptive"
        private const val KEY_ADAPTIVE_TARGET = "adaptive_target_fps"
        private const val KEY_ICON_OPACITY = "icon_opacity"
        private const val KEY_ICON_SIZE = "icon_size_dp"
        private const val KEY_ICON_FADE = "icon_fade_idle"
        private const val KEY_ICON_HIDE_CONTROLLER = "icon_hide_controller"
        private const val KEY_FPS_STYLE = "fps_counter_style"
        private const val KEY_FPS_CORNER = "fps_counter_corner"
        private const val KEY_PER_GAME = "per_game_settings"
        private const val KEY_SHORTCUT_SEEN = "shortcut_seen"
        private const val KEY_TEXT_FIX = "text_fix"
        private const val KEY_STEADY_TIMING = "steady_timing"
        private const val KEY_LOW_FPS_NOTICE = "low_fps_notice"
        private const val KEY_SOLID_TOUCH = "solid_touch"
        private const val KEY_TOUCH_LIMIT = "touch_limit_to_restore"
        private const val KEY_SETUP_SEEN = "setup_seen"
        private const val KEY_KEEP_RATE = "keep_screen_rate"
        private const val KEY_RATE_BEFORE = "screen_rate_to_restore"
        private const val KEY_DLL_URI = "dll_uri"
        private const val KEY_DLL_NAME = "dll_name"
        private const val KEY_SHADERS_READY = "shaders_ready"
        private const val KEY_LSFG_ENABLED = "lsfg_enabled"
        private const val KEY_MULTIPLIER = "multiplier"
        private const val KEY_FLOW_SCALE = "flow_scale"
        private const val KEY_PERF = "performance"
        private const val KEY_HDR = "hdr"
        private const val KEY_ANTI_ARTIFACTS = "anti_artifacts"
        private const val KEY_LSFG4 = "lsfg4_enabled"
        private const val KEY_FRAMEGEN_FP16 = "framegen_fp16"
        private const val KEY_TARGET = "target_pkg"
        private const val KEY_CAPTURE_SOURCE = "capture_source"
        private const val KEY_LEGAL = "legal_accepted"
        private const val KEY_FPS_COUNTER = "fps_counter"
        private const val KEY_FRAME_GRAPH = "frame_graph"
        private const val KEY_DRAWER_EDGE = "drawer_edge"
        private const val KEY_MENU_STYLE = "menu_style"
        private const val KEY_OVERLAY_MODE = "overlay_mode"
        private const val KEY_NPU_POST = "npu_post_processing"
        private const val KEY_NPU_PRESET = "npu_post_processing_preset"
        private const val KEY_NPU_UPSCALE = "npu_upscale_factor"
        private const val KEY_NPU_AMOUNT = "npu_amount"
        private const val KEY_NPU_RADIUS = "npu_radius"
        private const val KEY_NPU_THRESHOLD = "npu_threshold"
        private const val KEY_NPU_FP16 = "npu_fp16"
        private const val KEY_CPU_POST = "cpu_post_processing"
        private const val KEY_CPU_PRESET = "cpu_post_processing_preset"
        private const val KEY_CPU_STRENGTH = "cpu_strength"
        private const val KEY_CPU_SATURATION = "cpu_saturation"
        private const val KEY_CPU_VIBRANCE = "cpu_vibrance"
        private const val KEY_CPU_VIGNETTE = "cpu_vignette"
        private const val KEY_GPU_POST = "gpu_post_processing"
        private const val KEY_GPU_STAGE = "gpu_post_processing_stage"
        private const val KEY_GPU_METHOD = "gpu_post_processing_method"
        private const val KEY_GPU_UPSCALE = "gpu_upscale_factor"
        private const val KEY_GPU_SHARPNESS = "gpu_sharpness"
        private const val KEY_GPU_STRENGTH = "gpu_strength"
        private const val KEY_CLEAN_MOTION = "clean_motion"
        private const val KEY_GPU_PRIORITY = "gpu_priority"
        private const val KEY_PACING_PRESET = "pacing_preset"
        private const val KEY_VSYNC_ALIGN = "vsync_alignment"
        private const val KEY_VSYNC_OVERRIDE = "vsync_refresh_override"
        private const val KEY_TARGET_FPS_CAP = "target_fps_cap"
        private const val KEY_EMA_ALPHA = "pacing_ema_alpha"
        private const val KEY_OUTLIER_RATIO = "pacing_outlier_ratio"
        private const val KEY_VSYNC_SLACK_MS = "pacing_vsync_slack_ms"
        private const val KEY_QUEUE_DEPTH = "pacing_queue_depth"
        private const val KEY_AUTO_ENABLED_APPS = "auto_enabled_apps"
        private const val KEY_TOUCH_MODE = "touch_mode"
        private const val KEY_TRUSTED_OVERLAY = "trusted_overlay"

        private fun decodeAutoEnabledApps(raw: String?): Set<String> {
            if (raw.isNullOrEmpty()) return emptySet()
            return raw.split('\n').mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
        }
        /** Frame generation settings that per-game settings cover. */
        private val PROFILE_KEYS = listOf(
            "lsfg_enabled", "multiplier", "flow_scale", "performance", "lsfg4_enabled",
            "clean_motion", "adaptive", "adaptive_target_fps",
        )
        /** The DLL belongs to the user's install and the rest depends on it. */
        private val NOT_EXPORTED = setOf("touch_limit_to_restore", "screen_rate_to_restore", "keep_screen_rate", "setup_seen", "solid_touch", "shortcut_seen", "dll_uri", "dll_name", "shaders_ready", "legal_accepted")
    }
}
