package com.lsfg.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.lsfg.android.SHOW_IMAGE_QUALITY
import com.lsfg.android.prefs.CaptureSource
import com.lsfg.android.prefs.LsfgPreferences
import com.lsfg.android.session.DllReport
import com.lsfg.android.session.PermissionsHelper
import com.lsfg.android.ui.components.Model
import com.lsfg.android.ui.components.NavRow
import com.lsfg.android.ui.components.model

@Composable
fun SettingsScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val prefs = remember { LsfgPreferences(ctx) }
    val state by produceConfigState(prefs).collectAsState()
    val report = remember(state.shadersReady) { DllReport.load(java.io.File(ctx.filesDir, "spirv")) }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(prefs.exportJson().toByteArray()) }
        }.isSuccess
        Toast.makeText(ctx, if (ok) "Settings saved" else "Couldn't save the file", Toast.LENGTH_SHORT).show()
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val result = runCatching {
            val text = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
            prefs.importJson(text)
        }
        Toast.makeText(
            ctx,
            result.fold({ "Loaded $it settings" }, { it.message ?: "This isn't an LSFG 4 Android settings file." }),
            Toast.LENGTH_LONG,
        ).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "Changes apply the next time you press Start. To change things while playing, tap the chicken on screen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val model = when (state.model(report?.lsfg40Translated == true)) {
            Model.Lsfg4 -> "LSFG 4"
            Model.Quality31 -> "LSFG 3.1"
            Model.Fast31 -> "LSFG 3.1 Fast"
        }
        NavRow(
            Icons.Filled.Timeline, "Frame generation",
            if (!state.lsfgEnabled) "Off"
            else if (state.adaptiveActive()) "$model, adaptive ${state.adaptiveTargetFps} fps, flow scale ${"%.2f".format(state.flowScale)}"
            else "$model, ${state.multiplier}×, flow scale ${"%.2f".format(state.flowScale)}",
        ) { nav.navigate(Routes.PARAMS_FRAMEGEN_PACING) }
        NavRow(
            Icons.Filled.Layers, "Overlay and touch",
            listOf(
                if (state.touchMode) "Touch mode on" else "Full overlay",
                if (state.fpsCounterEnabled) "FPS counter on" else "FPS counter off",
                when (state.captureSource) {
                    CaptureSource.SHIZUKU -> "Shizuku capture"
                    CaptureSource.ROOT -> "root capture"
                    else -> "standard capture"
                },
            ).joinToString(", "),
        ) { nav.navigate(Routes.OVERLAY_DISPLAY) }
        if (SHOW_IMAGE_QUALITY) {
            NavRow(Icons.Filled.AutoFixHigh, "Image quality", "Upscaling and sharpening") {
                nav.navigate(Routes.PARAMS_IMAGE_QUALITY)
            }
        }
        // The automatic overlay watches the foreground app through the accessibility service.
        if (PermissionsHelper.hasAccessibilityService(ctx)) {
            val n = state.autoEnabledApps.size
            NavRow(
                Icons.Filled.Bolt, "Start automatically",
                if (n == 0) "Off" else if (n == 1) "On for 1 game" else "On for $n games",
            ) { nav.navigate(Routes.AUTOMATIC_OVERLAY) }
        }
        NavRow(
            Icons.AutoMirrored.Filled.InsertDriveFile, "Lossless.dll",
            when {
                !state.shadersReady -> "Not added yet"
                report?.appVersion != null -> "Ready, from Lossless Scaling ${report.appVersion}"
                else -> "Ready"
            },
        ) { nav.navigate(if (state.legalAccepted) Routes.DLL else Routes.LEGAL) }
        Text(
            "Backup",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        NavRow(Icons.Filled.Upload, "Export settings", "Save all settings and per-game settings to a file. Lossless.dll isn't included.") {
            exportFile.launch("lsfg4-android-settings.json")
        }
        NavRow(Icons.Filled.Download, "Import settings", "Load a file you exported. Replaces the current settings.") {
            importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
    }
}
