package com.lsfg.android.ui

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import com.lsfg.android.session.DllReport
import com.lsfg.android.ui.components.Choice
import com.lsfg.android.ui.components.ModelPicker
import com.lsfg.android.ui.components.NavRow
import com.lsfg.android.ui.components.SegmentedChoice
import com.lsfg.android.ui.components.ToggleRow
import com.lsfg.android.ui.components.setModel
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import com.lsfg.android.R
import com.lsfg.android.prefs.CaptureSource
import com.lsfg.android.prefs.LsfgPreferences
import com.lsfg.android.session.CrashReporter
import com.lsfg.android.session.LsfgForegroundService
import com.lsfg.android.session.SessionSummary
import com.lsfg.android.session.ShizukuCaptureEngine
import com.lsfg.android.ui.components.IconBadge
import com.lsfg.android.ui.components.LsfgCard
import com.lsfg.android.ui.components.LsfgLogoMark
import com.lsfg.android.ui.theme.LsfgPrimary
import rikka.shizuku.Shizuku

@Composable
fun HomeScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val prefs = remember { LsfgPreferences(ctx) }
    val state by produceConfigState(prefs).collectAsState()

    var lastError by remember { mutableStateOf<String?>(null) }
    var pendingTargetPkg by remember { mutableStateOf<String?>(null) }
    var pendingCaptureSource by remember { mutableStateOf(CaptureSource.MEDIA_PROJECTION) }
    var showCrashDialog by remember { mutableStateOf(false) }
    var crashPreview by remember { mutableStateOf("") }
    var showCrashDetail by remember { mutableStateOf(false) }
    var shizukuPermissionRetry by remember { mutableStateOf<(() -> Unit)?>(null) }

    var reporting by remember { mutableStateOf(false) }
    if (reporting) BugReportDialog { reporting = false }
    fun readSession() = if (LsfgForegroundService.isRunning) null
        else SessionSummary.load(ctx)?.takeUnless { SessionSummary.isHidden(ctx, it) }
    var lastSession by remember { mutableStateOf(readSession()) }
    // Back from a game: the session may have ended meanwhile.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) lastSession = readSession()
        }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o) }
    }

    LaunchedEffect(Unit) {
        if (CrashReporter.hasPendingCrash(ctx)) {
            crashPreview = CrashReporter.readCrashSummary(ctx)
            // Move the crash file aside immediately so the dialog never
            // reappears on the next launch (e.g. if the user swipes the app
            // away instead of tapping a button). The file is still kept
            // under last_crash_seen.txt so the share chip can attach it.
            CrashReporter.markPendingCrashSeen(ctx)
            showCrashDialog = true
        }
    }

    if (showCrashDialog) {
        AlertDialog(
            onDismissRequest = { showCrashDialog = false },
            icon = {
                IconBadge(
                    icon = Icons.Filled.BugReport,
                    tint = MaterialTheme.colorScheme.tertiary,
                    size = 44.dp,
                )
            },
            title = { Text(stringResource(R.string.crash_dialog_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.crash_dialog_body))
                    if (showCrashDetail) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = crashPreview.take(4000),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val intent = CrashReporter.buildShareIntent(ctx)
                    if (intent != null) {
                        ctx.startActivity(
                            Intent.createChooser(intent, "Share crash report")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                    CrashReporter.clearPendingCrash(ctx)
                    showCrashDialog = false
                }) { Text(stringResource(R.string.crash_dialog_share)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showCrashDetail = !showCrashDetail }) {
                        Text(stringResource(R.string.crash_dialog_view))
                    }
                    TextButton(onClick = {
                        CrashReporter.clearPendingCrash(ctx)
                        showCrashDialog = false
                    }) { Text(stringResource(R.string.crash_dialog_dismiss)) }
                }
            },
        )
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        val target = pendingTargetPkg
        val source = pendingCaptureSource
        pendingTargetPkg = null
        pendingCaptureSource = CaptureSource.MEDIA_PROJECTION
        if (result.resultCode != android.app.Activity.RESULT_OK || data == null) {
            lastError = ctx.getString(R.string.perm_capture_denied)
            return@rememberLauncherForActivityResult
        }
        val intent = LsfgForegroundService.buildStartIntent(
            ctx = ctx,
            resultCode = result.resultCode,
            resultData = data,
            targetPackage = target,
            fpsCounter = prefs.load().fpsCounterEnabled,
            captureSource = source,
        )
        ContextCompat.startForegroundService(ctx, intent)
    }

    DisposableEffect(Unit) {
        val listener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST && grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                shizukuPermissionRetry?.invoke()
                shizukuPermissionRetry = null
            } else if (requestCode == SHIZUKU_PERMISSION_REQUEST) {
                lastError = "Shizuku permission denied."
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        onDispose { Shizuku.removeRequestPermissionResultListener(listener) }
    }

    val canStart = state.shadersReady && state.targetPackage != null
    val lsfg4Available = remember(state.shadersReady) {
        DllReport.load(java.io.File(ctx.filesDir, "spirv"))?.lsfg40Translated == true
    }
    val start: () -> Unit = start@{
        lastError = null
        if (!Settings.canDrawOverlays(ctx)) {
            val uri = Uri.parse("package:${ctx.packageName}")
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            lastError = ctx.getString(R.string.perm_overlay_missing)
            return@start
        }
        val targetPkg = state.targetPackage
        pendingTargetPkg = targetPkg
        if (targetPkg != null) {
            ctx.packageManager.getLaunchIntentForPackage(targetPkg)?.let { launch ->
                ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        if (state.captureSource == CaptureSource.SHIZUKU) {
            val startShizukuHybrid = {
                ContextCompat.startForegroundService(
                    ctx,
                    LsfgForegroundService.buildShizukuStartIntent(
                        ctx = ctx,
                        targetPackage = targetPkg,
                        fpsCounter = prefs.load().fpsCounterEnabled,
                    ),
                )
            }
            val ready = runCatching {
                Shizuku.pingBinder() &&
                    Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (ready) {
                startShizukuHybrid()
            } else {
                shizukuPermissionRetry = startShizukuHybrid
                runCatching { ShizukuCaptureEngine.requestPermission(SHIZUKU_PERMISSION_REQUEST) }
                    .onFailure {
                        lastError = "Shizuku is not running or is too old. Start Shizuku, then try again."
                        shizukuPermissionRetry = null
                    }
            }
            return@start
        }
        if (state.captureSource == CaptureSource.ROOT) {
            ContextCompat.startForegroundService(
                ctx,
                LsfgForegroundService.buildRootStartIntent(
                    ctx = ctx,
                    targetPackage = targetPkg,
                    fpsCounter = prefs.load().fpsCounterEnabled,
                ),
            )
            return@start
        }
        pendingCaptureSource = CaptureSource.MEDIA_PROJECTION
        val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice())
        } else {
            mpm.createScreenCaptureIntent()
        }
        projectionLauncher.launch(captureIntent)
    }

    val options: @Composable (Modifier) -> Unit = { area ->
        Column(
            modifier = area
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LsfgLogoMark(size = 44.dp)
                Spacer(Modifier.size(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Early build. Expect bugs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!state.shadersReady) {
                NavRow(
                    icon = Icons.AutoMirrored.Filled.InsertDriveFile,
                    title = "Add Lossless.dll",
                    summary = "From your own copy of Lossless Scaling on Steam",
                    onClick = { nav.navigate(if (state.legalAccepted) Routes.DLL else Routes.LEGAL) },
                )
            }
            GameRow(state.targetPackage) { nav.navigate(Routes.APP_PICKER) }

            LsfgCard(Modifier.fillMaxWidth()) {
                QuickLabel("Model")
                ModelPicker(state, lsfg4Available) {
                    prefs.setModel(it)
                    refreshConfigState(prefs)
                }
                Spacer(Modifier.height(18.dp))
                QuickLabel("Frame rate")
                SegmentedChoice(
                    choices = listOf(Choice(2, "2×"), Choice(3, "3×"), Choice(4, "4×")),
                    selected = state.multiplier,
                    onSelect = {
                        prefs.setMultiplier(it)
                        refreshConfigState(prefs)
                    },
                )
                Hint(if (state.multiplier > 4) "Set to ${state.multiplier}× in Settings." else "2× turns 30 fps into 60. Start there.")
                Spacer(Modifier.height(18.dp))
                QuickLabel("Motion detail")
                SegmentedChoice(
                    choices = listOf(Choice(0.35f, "Low"), Choice(0.5f, "Medium"), Choice(0.75f, "High")),
                    selected = listOf(0.35f, 0.5f, 0.75f).firstOrNull { kotlin.math.abs(it - state.flowScale) < 0.01f },
                    onSelect = {
                        prefs.setFlowScale(it)
                        refreshConfigState(prefs)
                    },
                )
                Hint("Flow scale ${"%.2f".format(state.flowScale)}. Lower is faster, higher is cleaner.")
            }

            lastSession?.let { s ->
                LastSessionCard(s, onReport = { reporting = true }, onHide = {
                    SessionSummary.hide(ctx, s)
                    lastSession = null
                })
            }

            LsfgCard(Modifier.fillMaxWidth()) {
                ToggleRow(
                    icon = Icons.Filled.TouchApp,
                    title = "Touch mode",
                    description = if (state.touchMode)
                        "On. Taps reach the game, but moving things leave a ghost. For clean frames, connect a controller."
                    else "Off. Clean frames, but taps won't reach the game. Play with a controller.",
                    checked = state.touchMode,
                    onCheckedChange = {
                        prefs.setTouchMode(it)
                        refreshConfigState(prefs)
                    },
                )
            }
        }
    }
    val action: @Composable (Modifier) -> Unit = { area ->
        Column(area.padding(horizontal = 20.dp, vertical = 12.dp)) {
            lastError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
            }
            Button(
                onClick = start,
                enabled = canStart,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Start", style = MaterialTheme.typography.titleMedium)
            }
            Hint(
                when {
                    !state.shadersReady -> "Add Lossless.dll first."
                    state.targetPackage == null -> "Choose a game first."
                    state.captureSource == CaptureSource.MEDIA_PROJECTION ->
                        "When Android asks, share only the game, not the entire screen."
                    else -> "Uses ${if (state.captureSource == CaptureSource.ROOT) "root" else "Shizuku"} capture."
                },
            )
        }
    }
    // Start stays visible, whatever the scroll position.
    if (isShortScreen()) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            options(Modifier.weight(1f))
            action(Modifier.width(240.dp))
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            options(Modifier.weight(1f))
            action(Modifier)
        }
    }
}

@Composable
fun LastSessionCard(s: SessionSummary, onReport: () -> Unit, onHide: () -> Unit) {
    LsfgCard(Modifier.fillMaxWidth()) {
        QuickLabel("Last session")
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            s.game?.let { DetailRow("Game", it) }
            DetailRow("Length", if (s.seconds < 60) "${s.seconds} seconds" else "${s.seconds / 60} min")
            DetailRow("Real / total fps", "${s.realFps} / ${s.totalFps}")
            DetailRow("App latency", "${s.latencyMs} ms")
            DetailRow("Too slow", "${s.slowPercent}% of the time")
        }
        Hint(
            when {
                s.realFps < 25 -> "The game itself ran slowly. LSFG can't change that; lowering the game's graphics may."
                s.slowPercent >= 10 -> "The GPU fell behind at times. Try Find my settings in the in-game menu."
                else -> "Averages while the picture was moving. Saved only on this phone."
            },
        )
        Row {
            TextButton(onClick = onReport) { Text("Report a problem") }
            TextButton(onClick = onHide) { Text("Hide") }
        }
    }
}

@Composable
private fun GameRow(pkg: String?, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val name = remember(pkg) {
        pkg?.let { p ->
            runCatching {
                val pm = ctx.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString()
            }.getOrDefault(p)
        }
    }
    if (pkg == null || name == null) {
        NavRow(Icons.Filled.SportsEsports, "Choose a game", "The app to add frames to", onClick)
        return
    }
    val icon = rememberAppIconPainter(pkg, 128)
    LsfgCard(Modifier.fillMaxWidth(), onClick = onClick, contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Image(icon, contentDescription = null, modifier = Modifier.size(40.dp))
            else IconBadge(Icons.Filled.SportsEsports)
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Game", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            Text("Change", style = MaterialTheme.typography.labelLarge, color = LsfgPrimary)
        }
    }
}

@Composable
private fun QuickLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}

private const val SHIZUKU_PERMISSION_REQUEST = 6104
