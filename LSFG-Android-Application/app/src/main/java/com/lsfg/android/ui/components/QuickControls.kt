package com.lsfg.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lsfg.android.prefs.LsfgConfig
import com.lsfg.android.prefs.LsfgPreferences
import com.lsfg.android.ui.theme.LsfgPrimary

data class Choice<T>(val value: T, val label: String, val enabled: Boolean = true)

/** One-of-several picker with equal-width segments. */
@Composable
fun <T> SegmentedChoice(
    choices: List<Choice<T>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        choices.forEach { c ->
            val on = c.value == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (on) LsfgPrimary else Color.Transparent)
                    .selectable(selected = on, enabled = c.enabled, role = Role.RadioButton) { onSelect(c.value) }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
            ) {
                Text(
                    text = c.label,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = when {
                        on -> MaterialTheme.colorScheme.onPrimary
                        c.enabled -> MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    },
                )
            }
        }
    }
}

enum class Model { Lsfg4, Quality31, Fast31 }

fun LsfgConfig.model(lsfg4Available: Boolean): Model = when {
    lsfg4Enabled && lsfg4Available -> Model.Lsfg4
    performanceMode -> Model.Fast31
    else -> Model.Quality31
}

fun LsfgPreferences.setModel(m: Model) {
    setLsfg4Enabled(m == Model.Lsfg4)
    // LSFG 4 keeps the last 3.1 choice, which is what it falls back to.
    if (m != Model.Lsfg4) setPerformance(m == Model.Fast31)
}

fun Model.hint(): String = when (this) {
    Model.Lsfg4 -> "Newest model. Works the GPU hardest."
    Model.Quality31 -> "The older model at full quality."
    Model.Fast31 -> "The lightest option. Try it if your phone can't keep up."
}

@Composable
fun ModelPicker(state: LsfgConfig, lsfg4Available: Boolean, onSelect: (Model) -> Unit) {
    val model = state.model(lsfg4Available)
    Column {
        SegmentedChoice(
            choices = listOf(
                Choice(Model.Lsfg4, "LSFG 4", enabled = lsfg4Available),
                Choice(Model.Quality31, "3.1"),
                Choice(Model.Fast31, "3.1 Fast"),
            ),
            selected = model,
            onSelect = onSelect,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = if (!lsfg4Available && state.shadersReady)
                "LSFG 4 needs Lossless.dll from Lossless Scaling 3.3 or newer."
            else model.hint(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Row that opens another screen. */
@Composable
fun NavRow(icon: ImageVector, title: String, summary: String, onClick: () -> Unit) {
    LsfgCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon = icon)
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.size(2.dp))
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.size(8.dp))
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
