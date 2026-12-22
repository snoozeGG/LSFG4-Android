package com.lsfg.android.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.lsfg.android.BuildConfig
import com.lsfg.android.R
import com.lsfg.android.session.CrashReporter
import com.lsfg.android.ui.components.LsfgCard
import com.lsfg.android.ui.components.NavRow
import com.lsfg.android.ui.theme.LsfgPrimary

private val steps = listOf(
    "Add Lossless.dll from your own copy of Lossless Scaling. LSFG 4 needs version 3.3 or newer.",
    "Choose your game, and cap it at 30 fps if you can. A steady 30 looks better than an uneven 45.",
    "Connect a controller. Touch mode then turns off and frames are clean.",
    "Press Start. When Android asks, share only the game.",
    "Tap the chicken in the game to change settings or end the session.",
    "Not sure what to pick? Tap Find my settings in that menu, then keep moving in the game while it tests.",
)

private val issues = listOf(
    "The game itself is slow" to "LSFG adds frames between the game's own. It can't raise a game that only reaches 15 or 20 fps. Lower the game's graphics or resolution first.",
    "Ghosting" to "Touch mode lets the live game show through the overlay, so moving things look doubled. Use a controller, or turn on No ghosting in touch mode (Settings > Overlay and touch), which needs Shizuku or root.",
    "Stuck at 60 Hz with a controller" to "Some phones slow the screen down when you don't touch it. Keep screen at 120 Hz (Settings > Overlay and touch) prevents that. It needs Shizuku or root and uses more battery.",
    "Artifacts in fast motion" to "Quick turns can smear, more so at a low frame rate. Raise Motion detail if your GPU has time to spare.",
    "Total fps lower than real fps" to "The GPU can't keep up. Lower Motion detail, use 2×, or switch to 3.1 Fast.",
    "Tested on one phone" to "So far that's a Galaxy S25. Other phones may not work.",
)

@Composable
fun HelpScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Help", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
        LsfgCard(Modifier.fillMaxWidth()) {
            Heading("Getting started")
            steps.forEachIndexed { i, s ->
                Row(Modifier.padding(top = 10.dp)) {
                    Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = LsfgPrimary, modifier = Modifier.width(24.dp))
                    Text(s, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        NavRow(Icons.Filled.Checklist, "Setup guide", "What the app needs, step by step") { nav.navigate(Routes.SETUP) }
        LsfgCard(Modifier.fillMaxWidth()) {
            Heading("Known issues")
            issues.forEach { (t, d) ->
                Spacer(Modifier.height(10.dp))
                Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(d, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (BuildConfig.REPO_URL.isNotEmpty()) {
            var reporting by remember { mutableStateOf(false) }
            NavRow(Icons.Filled.BugReport, "Report a problem", "Fills in your phone and last session on GitHub") { reporting = true }
            if (reporting) BugReportDialog { reporting = false }
        }
        NavRow(Icons.Filled.Share, "Share the log", "Attach it to your bug report") { shareLog(ctx) }
        NavRow(Icons.Filled.Speed, "Benchmark", "See how fast your phone generates frames") { nav.navigate(Routes.BENCHMARK) }
        NavRow(Icons.Filled.Gavel, "Legal notice", "You need your own Lossless Scaling license") { nav.navigate(Routes.LEGAL) }
        Text(
            "Version ${BuildConfig.VERSION_NAME}. A fork of LSFG-Android by FrankBarretta, built on lsfg-vk by PancakeTAS " +
                "and MAKO by eugeniosegala. Not affiliated with THS or Lossless Scaling.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)

private fun shareLog(ctx: Context) {
    val intent = CrashReporter.buildShareIntent(ctx)
    if (intent == null) {
        Toast.makeText(ctx, R.string.crash_export_none, Toast.LENGTH_SHORT).show()
    } else {
        ctx.startActivity(Intent.createChooser(intent, "Share the log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
