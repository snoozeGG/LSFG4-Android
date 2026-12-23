package com.lsfg.android.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import com.lsfg.android.prefs.LsfgPreferences
import com.lsfg.android.session.DllReport
import com.lsfg.android.ui.components.LsfgCard
import com.lsfg.android.ui.components.LsfgTopBar
import com.lsfg.android.ui.theme.LsfgPrimary
import com.lsfg.android.ui.theme.LsfgStatusWarn
import java.io.File

/** What a new user still has to do. Each step is read from the phone, not remembered. */
data class SetupProgress(val dll: Boolean, val overlay: Boolean, val game: Boolean) {
    val done get() = listOf(dll, overlay, game).count { it }
    val complete get() = done == TOTAL
    /** The step to show open: the first unfinished one, or 0 when all are done. */
    val current get() = listOf(dll, overlay, game).indexOf(false) + 1

    companion object { const val TOTAL = 3 }
}

fun canShowOverGames(ctx: Context): Boolean = runCatching { Settings.canDrawOverlays(ctx) }.getOrDefault(false)

@Composable
fun SetupScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val prefs = remember { LsfgPreferences(ctx) }
    val state by produceConfigState(prefs).collectAsState()
    var overlay by remember { mutableStateOf(canShowOverGames(ctx)) }
    // Back from Android's settings, where the permission is given.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) overlay = canShowOverGames(ctx) }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o) }
    }
    val report = remember(state.shadersReady) {
        if (state.shadersReady) DllReport.load(File(ctx.filesDir, "spirv")) else null
    }
    SetupContent(
        progress = SetupProgress(state.shadersReady, overlay, state.targetPackage != null),
        gameName = state.targetPackage?.let { appName(ctx, it) },
        noLsfg4 = report != null && !report.lsfg40Translated,
        onBack = { nav.popBackStack() },
        onDll = { nav.navigate(if (state.legalAccepted) Routes.DLL else Routes.LEGAL) },
        onOverlay = {
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        },
        onGame = { nav.navigate(Routes.APP_PICKER) },
    )
}

private fun appName(ctx: Context, pkg: String): String = runCatching {
    ctx.packageManager.let { it.getApplicationLabel(it.getApplicationInfo(pkg, 0)).toString() }
}.getOrDefault(pkg)

@Composable
fun SetupContent(
    progress: SetupProgress,
    gameName: String?,
    noLsfg4: Boolean,
    onBack: () -> Unit,
    onDll: () -> Unit,
    onOverlay: () -> Unit,
    onGame: () -> Unit,
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LsfgTopBar(title = "Setup guide", onBack = onBack)
            Text(
                if (progress.complete) "All set. Read this once before your first game."
                else "Three steps, then you can play. ${progress.done} of ${SetupProgress.TOTAL} done.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SetupStep(1, progress.current, progress.dll, "Add Lossless.dll", if (noLsfg4) "Added, without LSFG 4" else "Added") {
                Body("The app needs this file from your own copy of Lossless Scaling, a paid app on Steam. It can't be included here.")
                Numbered(
                    "On your PC, update Lossless Scaling in Steam. LSFG 4 needs version 3.3 or newer.",
                    "Right-click it in Steam, then choose Manage > Browse local files.",
                    "Copy Lossless.dll to your phone, for example with a USB cable, into Download.",
                    "Tap the button below and pick the file.",
                )
                StepButton("Add Lossless.dll", onDll)
            }
            if (noLsfg4) {
                LsfgCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
                    Text("This file has no LSFG 4", style = MaterialTheme.typography.titleSmall, color = LsfgStatusWarn)
                    Body("You can use LSFG 3.1 with it. For LSFG 4, update Lossless Scaling in Steam, copy the new Lossless.dll to your phone and add it again.")
                    TextButton(onClick = onDll, contentPadding = PaddingValues(0.dp)) { Text("Add a newer file") }
                }
            }
            SetupStep(2, progress.current, progress.overlay, "Let the app show over games", "Allowed") {
                Body("The new frames are drawn on top of your game. Android asks you to allow that first. Find LSFG 4 Android in the list if needed, and turn it on.")
                StepButton("Open Android settings", onOverlay)
            }
            SetupStep(3, progress.current, progress.game, "Choose a game", gameName ?: "Chosen") {
                Body("Pick the app to add frames to. Emulators and video apps work too. Some streaming apps block screen capture and stay black.")
                StepButton("Choose a game", onGame)
            }
            if (progress.complete) {
                LsfgCard(Modifier.fillMaxWidth(), accent = true) {
                    Text("Before you press Start", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Tip("Cap the game at 30 fps", "Do it in the game or emulator if you can. A steady 30 looks better than an uneven 45. A game that only reaches 15 or 20 fps needs lower graphics first.")
                    Tip("A controller looks best", "Playing with touch adds ghosting. With Shizuku or root you can turn on No ghosting in touch mode in Settings.")
                    Tip("Share only the game", "When Android asks what to share, pick the game, not the entire screen. Nothing leaves your phone.")
                    Tip("Tap the chicken while playing", "It opens a bar with the main settings. The last button shows all of them, and End session. Tap the game to close it. Hold the chicken to pause.")
                }
            }
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            if (progress.complete) {
                Button(onClick = onBack, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text("Go to Play", style = MaterialTheme.typography.titleMedium)
                }
            } else {
                TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Do this later") }
            }
        }
    }
}

/** Only the current step is open, so there is one thing to do at a time. */
@Composable
private fun SetupStep(number: Int, current: Int, done: Boolean, title: String, doneText: String, body: @Composable () -> Unit) {
    val open = number == current
    LsfgCard(Modifier.fillMaxWidth(), accent = open, contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(CircleShape)
                    .background(if (done) LsfgPrimary else MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                if (done) Icon(Icons.Filled.Check, contentDescription = "Done", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
                else Text("$number", style = MaterialTheme.typography.titleSmall, color = if (open) LsfgPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = if (open || done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                if (done) Text(doneText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (open) body()
    }
}

@Composable
private fun Body(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))

@Composable
private fun Numbered(vararg lines: String) = lines.forEachIndexed { i, s ->
    Row(Modifier.padding(top = 8.dp)) {
        Text("${i + 1}.", style = MaterialTheme.typography.bodyMedium, color = LsfgPrimary, modifier = Modifier.size(width = 22.dp, height = 20.dp))
        Text(s, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Tip(title: String, text: String) {
    Spacer(Modifier.height(12.dp))
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun StepButton(text: String, onClick: () -> Unit) {
    Button(onClick = onClick, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().padding(top = 14.dp).height(48.dp)) { Text(text) }
}
