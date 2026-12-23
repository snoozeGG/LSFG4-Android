package com.lsfg.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lsfg.android.prefs.MenuStyle

/** The in-game menu's looks side by side, each with a small picture of where it sits. */
@Composable
fun MenuStylePicker(selected: MenuStyle, onSelected: (MenuStyle) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (style in MenuStyle.values()) {
                val on = style == selected
                Column(
                    Modifier.weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                        .selectable(on, role = Role.RadioButton) { onSelected(style) }
                        .padding(10.dp),
                ) {
                    Canvas(Modifier.fillMaxWidth().aspectRatio(1.9f)) { if (style == MenuStyle.BAR) bar() else panel() }
                    Spacer(Modifier.height(10.dp))
                    Text(if (style == MenuStyle.BAR) "Bar" else "Classic", style = MaterialTheme.typography.titleMedium, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    Text(
                        if (style == MenuStyle.BAR) "Slim, at the bottom" else "The original side menu",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Takes effect the next time you press Start.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun DrawScope.box(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float) =
    drawRoundRect(color, Offset(x * size.width, y * size.height), Size(w * size.width, h * size.height), CornerRadius(r * size.height))

private val Game = Color(0xFF56616A)
private val Line = Color(0xFF4A4A50)

private fun DrawScope.bar() {
    box(Game, 0f, 0f, 1f, 1f, 0.09f)
    box(Color(0xFF1A1A1C), 0.05f, 0.7f, 0.9f, 0.22f, 0.08f)
    box(Color.White, 0.09f, 0.77f, 0.09f, 0.08f, 0.04f)
    box(Line, 0.23f, 0.795f, 0.3f, 0.03f, 0.015f)
    box(Color.White, 0.23f, 0.795f, 0.12f, 0.03f, 0.015f)
    box(Line, 0.6f, 0.75f, 0.13f, 0.12f, 0.04f)
    box(Line, 0.76f, 0.75f, 0.13f, 0.12f, 0.04f)
}

private fun DrawScope.panel() {
    box(Color(0xFF343B41), 0f, 0f, 1f, 1f, 0.09f)
    box(Color(0xFF141B20), 0.55f, 0.07f, 0.4f, 0.86f, 0.08f)
    val cyan = Color(0xFF7FE3FF)
    for (i in 0..3) {
        val y = 0.18f + i * 0.18f
        box(Line, 0.6f, y, if (i % 2 == 0) 0.17f else 0.3f, 0.04f, 0.02f)
        if (i % 2 == 0) box(cyan, 0.83f, y - 0.02f, 0.07f, 0.08f, 0.04f) else box(cyan, 0.6f, y, 0.14f, 0.04f, 0.02f)
    }
}
