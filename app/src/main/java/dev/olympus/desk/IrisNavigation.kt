package dev.olympus.desk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class Destination(val tab: String, val label: String, val glyph: String) {
    Glance("Home", "Glance", "NavGlance"),
    Attention("Attention", "Attention", "Events"),
    Cluster("Cluster", "Cluster", "Nodes"),
    Services("Services", "Services", "Monitors"),
    Storage("Storage", "Storage", "Storage"),
    Changes("Changes", "Changes", "Changes"),
    Settings("Settings", "Settings", "Sliders")
}

private fun spoken(destination: Destination, waiting: Int) =
    if (destination == Destination.Attention && waiting > 0) "${destination.label}, $waiting need you" else destination.label

@Composable
private fun NavGlyph(destination: Destination, selected: Boolean, waiting: Int) {
    Box {
        LabGlyph(destination.glyph, if (selected) Color(0xFFC9BFFF) else DeskColors.muted, 22.dp, decorative = true)
        if (destination == Destination.Attention && waiting > 0) Box(
            Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-7).dp).defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                .clip(RoundedCornerShape(8.dp)).background(Glance.crit).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) { Text(if (waiting > 9) "9+" else waiting.toString(), color = Color(0xFF2A0C09), fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold) }
    }
}

/** Landscape navigation: icons down the left edge, Settings at the bottom. */
@Composable
internal fun IrisRail(selected: String, waiting: Int, select: (Destination) -> Unit) {
    BoxWithConstraints(Modifier.width(72.dp).fillMaxHeight().background(Color(0xFF0F1216))) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(vertical = 12.dp).selectableGroup(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Destination.entries.filter { it != Destination.Settings }.forEach { RailItem(it, selected == it.tab, waiting, select) }
            }
            RailItem(Destination.Settings, selected == Destination.Settings.tab, waiting, select)
        }
    }
}

@Composable
private fun RailItem(destination: Destination, selected: Boolean, waiting: Int, select: (Destination) -> Unit) {
    val name = spoken(destination, waiting)
    Box(
        Modifier.size(52.dp, 46.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) Glance.irisSurface else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab) { select(destination) }.semantics { contentDescription = name },
        contentAlignment = Alignment.Center
    ) { NavGlyph(destination, selected, waiting) }
}

/** Portrait navigation: the same destinations along the bottom. Seven labels don't fit, so only the current one is named. */
@Composable
internal fun IrisBottomBar(selected: String, waiting: Int, select: (Destination) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF0F1216)).padding(horizontal = 6.dp, vertical = 6.dp).selectableGroup()) {
        Destination.entries.forEach { destination ->
            val on = selected == destination.tab
            val name = spoken(destination, waiting)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) Glance.irisSurface else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab) { select(destination) }.semantics { contentDescription = name }
                    .heightIn(min = 52.dp).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
            ) {
                NavGlyph(destination, on, waiting)
                if (on) Text(destination.label, color = Glance.irisText, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
            }
        }
    }
}
