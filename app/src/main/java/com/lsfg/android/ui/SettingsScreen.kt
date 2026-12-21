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
            if (state.lsfgEnabled) "$model, ${state.multiplier}×, flow scale ${"%.2f".format(state.flowScale)}" else "Off",
        ) { nav.navigate(Routes.PARAMS_FRAMEGEN_PACING) }
        NavRow(
            Icons.Filled.Layers, "Overlay and touch",
            listOf(
                if (state.touchMode) "Touch mode on" else "Full overlay",
                if (state.fpsCounterEnabled) "FPS counter on" else "FPS counter off",
                when (state.captureSource) {
                    CaptureSource.SHIZUKU -> "Shizuku capture"
                    CaptureSource.ROOT -> "root capture"
                    else -> "screen capture"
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
    }
}
