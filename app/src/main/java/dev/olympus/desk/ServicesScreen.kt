package dev.olympus.desk

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.LiveRepository
import dev.olympus.desk.data.MonitorState
import dev.olympus.desk.data.ServiceWidgetState
import kotlin.math.roundToInt

/** Slower than this is worth a look; it is not an incident. */
internal const val SLOW_MS = 500f

internal fun monitorHealth(monitor: MonitorState): DomainHealth = when (monitor.status) {
    "Up" -> if ((monitor.responseMs ?: 0f) > SLOW_MS) DomainHealth.Warning else DomainHealth.Healthy
    "Down" -> DomainHealth.Critical
    else -> DomainHealth.Unknown
}

/** Problems first, then slowest first: the order that answers "what is struggling?". */
internal fun monitorOrder(monitors: List<MonitorState>): List<MonitorState> =
    monitors.sortedWith(compareBy<MonitorState>({ when (it.status) { "Down" -> 0; "Unknown" -> 1; "Up" -> 3; else -> 2 } }, { -(it.responseMs ?: -1f) }))

internal fun responseLabel(ms: Float): String = if (ms >= 1000) String.format(java.util.Locale.US, "%.1f s", ms / 1000) else "${ms.roundToInt()} ms"

/** "Queue 2 · Wanted 5": the counters that matter for each tool, in the order the backend sends them otherwise. */
internal fun integrationLine(service: ServiceWidgetState): String {
    val names = when (service.kind) {
        "sonarr", "radarr" -> listOf("Queued" to "Queue", "Wanted" to "Wanted", "Series" to "Series", "Movies" to "Movies")
        "prowlarr" -> listOf("Indexers" to "Indexers")
        else -> service.fields.keys.filter { it != "Health issues" }.take(3).map { it to it }
    }
    val counters = names.mapNotNull { (field, label) -> service.fields[field]?.let { "$label ${it.roundToInt()}" } }
    val issues = service.fields["Health issues"]?.roundToInt()?.takeIf { it > 0 }?.let { "$it issue${if (it == 1) "" else "s"}" }
    return (counters + listOfNotNull(issues)).joinToString(" · ").ifBlank { "No counters reported" }
}

@Composable
internal fun ServicesScreen(openMonitor: (String) -> Unit, openIntegration: (String) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("All") }
    ServicesContent(LiveRepository.monitors, LiveRepository.integrations, wideWindow(), all, search, status, { all = it }, { search = it }, { status = it }, openMonitor, openIntegration)
}

@Composable
internal fun ServicesContent(
    monitors: List<MonitorState>, integrations: List<ServiceWidgetState>, wide: Boolean, all: Boolean, search: String, status: String,
    showAll: (Boolean) -> Unit, setSearch: (String) -> Unit, setStatus: (String) -> Unit, openMonitor: (String) -> Unit, openIntegration: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val columns = if (wide) 4 else 2
        val ordered = monitorOrder(monitors)
        val shown = if (all) ordered.filter { it.name.contains(search, true) && (status == "All" || it.status == status) } else ordered.take(if (ordered.size > 8) 7 else 8)
        if (all) {
            DeskSearch(search, setSearch, "Search monitors")
            DeskSegments(listOf("All") + monitors.map { it.status }.distinct().sorted(), status, setStatus)
        }
        if (monitors.isEmpty()) DeskEmpty("Monitor readings unavailable", "Uptime Kuma hasn't reported yet.")
        else if (shown.isEmpty()) DeskEmpty("No matching monitors")
        val rest = ordered.size - shown.size
        val tiles: List<MonitorState?> = shown + if (!all && rest > 0) listOf(null) else emptyList()
        tiles.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { monitor ->
                    val tile = Modifier.weight(1f).fillMaxHeight()
                    if (monitor == null) Box(tile.clip(RoundedCornerShape(12.dp)).background(Color(0xFF101317)).clickable(role = Role.Button) { showAll(true) }.heightIn(min = 84.dp), contentAlignment = Alignment.Center) {
                        Text("$rest more", color = Color(0xFFB7ABFF), fontSize = 14.sp)
                    } else MonitorTile(monitor, tile) { openMonitor(monitor.id) }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (all && ordered.size > 8) DeskAction("Show fewer") { setSearch(""); setStatus("All"); showAll(false) }
        if (integrations.isNotEmpty()) {
            SectionLabel("Media and tools")
            integrations.chunked(if (wide) 3 else 1).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { service ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(DeskColors.surface).clickable(role = Role.Button) { openIntegration(service.name) }
                            .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                val issues = (service.fields["Health issues"] ?: 0f) > 0
                                StateMark(if (service.error.isNotBlank()) DomainHealth.Unknown else if (issues) DomainHealth.Warning else DomainHealth.Healthy, 11.dp)
                                Text(service.name.replaceFirstChar { it.titlecase() }, color = DeskColors.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(if (service.error.isBlank()) integrationLine(service) else "Not answering", color = DeskColors.text, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    repeat((if (wide) 3 else 1) - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun MonitorTile(monitor: MonitorState, modifier: Modifier, open: () -> Unit) {
    val health = monitorHealth(monitor)
    val shape = RoundedCornerShape(12.dp)
    val edge = when (health) { DomainHealth.Critical -> Color(0xFF3A1D1A); DomainHealth.Warning -> Color(0xFF3D2E12); else -> null }
    val figure = if (monitor.status == "Up") monitor.responseMs?.let(::responseLabel) ?: "Up" else monitor.status
    Column(modifier.clip(shape).background(DeskColors.surface).then(if (edge != null) Modifier.border(1.dp, edge, shape) else Modifier)
        .clickable(role = Role.Button, onClickLabel = "Open monitor", onClick = open).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            StateMark(health, 11.dp)
            Text(monitor.name, color = DeskColors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(figure, color = when (health) { DomainHealth.Critical -> Glance.critText; DomainHealth.Warning -> Glance.warnText; else -> DeskColors.text }, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(monitor.uptime24h?.let { String.format(java.util.Locale.US, "%.1f%% in 24 h", it * 100) } ?: "Uptime not reported", color = DeskColors.muted, fontSize = 12.sp, maxLines = 1)
    }
}
