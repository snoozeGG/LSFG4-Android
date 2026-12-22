package com.lsfg.android.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lsfg.android.BuildConfig
import com.lsfg.android.session.DllReport
import com.lsfg.android.session.SessionSummary
import java.io.File
import java.net.URLEncoder

/** The details a bug report starts with. Nothing is sent: the browser opens GitHub's form with them. */
data class BugDetails(
    val phone: String,
    val version: String,
    val losslessScaling: String?,
    val session: SessionSummary?,
) {
    fun url(repo: String, includeGame: Boolean): String {
        val q = LinkedHashMap<String, String>()
        q["template"] = "bug.yml"
        q["phone"] = phone
        q["version"] = version
        losslessScaling?.let { q["ls"] = it }
        session?.let { s ->
            if (includeGame) s.game?.let { q["game"] = it }
            q["model"] = s.model
            q["touch"] = if (s.touchMode) "Yes" else "No"
            q["what"] = "(Say what went wrong here.)\n\nLast session: ${s.settings}, Touch mode ${if (s.touchMode) "on" else "off"}\n" +
                "Average: ${s.realFps} real / ${s.totalFps} total fps, ${s.latencyMs} ms app latency, too slow ${s.slowPercent}% of the time"
        }
        return "$repo/issues/new?" + q.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8").replace("+", "%20")}" }
    }

    companion object {
        fun collect(ctx: Context): BugDetails {
            val maker = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
            return BugDetails(
                phone = "$maker ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                version = BuildConfig.VERSION_NAME,
                losslessScaling = DllReport.load(File(ctx.filesDir, "spirv"))?.appVersion,
                session = SessionSummary.load(ctx),
            )
        }
    }
}

/** Shows everything the form will be filled with before the browser opens. */
@Composable
fun BugReportDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val details = remember { BugDetails.collect(ctx) }
    var includeGame by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Report a problem") },
        text = { BugReportContent(details, includeGame) { includeGame = it } },
        confirmButton = {
            TextButton(onClick = {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse(details.url(BuildConfig.REPO_URL, includeGame)))
                runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onSuccess { onClose() }
                    .onFailure { Toast.makeText(ctx, "No browser found", Toast.LENGTH_SHORT).show() }
            }) { Text("Open GitHub") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
fun BugReportContent(d: BugDetails, includeGame: Boolean, onIncludeGame: (Boolean) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "This opens the bug form on GitHub with these details filled in. You can change them there, and nothing is posted until you submit it. Issues are public.",
            style = MaterialTheme.typography.bodyMedium,
        )
        DetailRow("Phone", d.phone)
        DetailRow("App", d.version)
        d.losslessScaling?.let { DetailRow("Lossless Scaling", it) }
        d.session?.let { s ->
            if (includeGame) s.game?.let { DetailRow("Game", it) }
            DetailRow("Settings", s.settings)
            DetailRow("Touch mode", if (s.touchMode) "On" else "Off")
            DetailRow("Real / total fps", "${s.realFps} / ${s.totalFps}")
            DetailRow("App latency", "${s.latencyMs} ms")
            DetailRow("Too slow", "${s.slowPercent}% of the time")
            if (s.game != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Include the game's name", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = includeGame, onCheckedChange = onIncludeGame)
            }
        } ?: Text("No session recorded yet, so add your game and settings on the form.", style = MaterialTheme.typography.bodyMedium)
        Text(
            "The log isn't included. If it helps, use Help > Share the log and add the file to the form.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(116.dp).padding(top = 1.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
