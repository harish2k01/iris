package dev.olympus.desk

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlin.math.roundToInt

/** What the Cluster screen shows, so it can be rendered without a backend. */
internal data class ClusterModel(
 val nodes: List<NodeMetric>, val apps: List<ServiceState>, val incidents: List<LabEvent>, val live: Boolean,
 val restarts: Int?, val certificates: CertificateSummary?, val chores: List<Chore>
)

/** "4 nodes · 20 cores · 41.5 GiB" */
internal fun clusterSubtitle(nodes: List<NodeMetric>): String = if (nodes.isEmpty()) "" else listOf(
 "${nodes.size} node${if (nodes.size == 1) "" else "s"}", "${nodes.sumOf { it.cores }} cores",
 String.format(java.util.Locale.US, "%.1f GiB", nodes.sumOf { it.memoryTotalGiB.toDouble() })
).joinToString(" · ")

internal fun nodeMemory(node: NodeMetric): Float? = if (node.available && node.memoryTotalGiB > 0) node.memoryUsedGiB / node.memoryTotalGiB * 100 else null

/**
 * Incidents that are about a node or what runs on it. An application alert names the node of the pod that
 * reported it, which says nothing about that node.
 */
internal fun nodeIncidents(name: String, incidents: List<LabEvent>): List<LabEvent> = incidents.filter {
 it.id == "node:$name" || it.id.startsWith("node:$name:") || (it.node == name && domainOf(it) in setOf(LabDomain.Nodes, LabDomain.Workloads, LabDomain.Storage))
}

/** A node is as bad as its worst incident; otherwise amber only when it is close to full. */
internal fun nodeHealth(node: NodeMetric, incidents: List<LabEvent>, live: Boolean): DomainHealth {
 val own = nodeIncidents(node.name, incidents)
 return when {
  !live -> DomainHealth.Unknown
  !node.ready || own.any { it.kind.equals("critical", true) } -> DomainHealth.Critical
  own.isNotEmpty() || (node.cpuPercent.takeIf { node.available } ?: 0f) > 85f || (nodeMemory(node) ?: 0f) > 85f -> DomainHealth.Warning
  !node.available -> DomainHealth.Unknown
  else -> DomainHealth.Healthy
 }
}

@Composable
internal fun ClusterOverview(openHistory: (String, String) -> Unit, openNode: (String) -> Unit, openApps: () -> Unit) {
 var range by rememberSaveable { mutableStateOf("24h") }
 val model = ClusterModel(LiveRepository.nodes, LiveRepository.services, currentVerdict().incidents, LiveRepository.state.startsWith("Live"),
  LiveRepository.restarts24h, LiveRepository.certificates, LiveRepository.later.filter { it.kind in setOf("certificate", "volume", "churn", "upgrade") })
 val memory = LiveRepository.usedMemory?.let { used -> LiveRepository.totalMemory?.let { String.format(java.util.Locale.US, "%.1f of %.1f GiB", used, it) } } ?: "of memory"
 ClusterContent(model, wideWindow(), range, { range = it }, openNode, openApps) { modifier ->
  TrendCard("cpu", "CPU", LiveRepository.cpuPercent, "of ${LiveRepository.totalCores} cores", range, modifier) { openHistory("cpu", range) }
  TrendCard("memory", "Memory", LiveRepository.memoryPercent, memory, range, modifier) { openHistory("memory", range) }
 }
}

@Composable
internal fun ClusterContent(
 model: ClusterModel, wide: Boolean, range: String, setRange: (String) -> Unit, openNode: (String) -> Unit, openApps: () -> Unit, trends: @Composable (Modifier) -> Unit
) {
 Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
  DeskSegments(listOf("1 h", "6 h", "24 h"), range.replace("h", " h"), { setRange(it.replace(" ", "")) })
  if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { trends(Modifier.weight(1f)) } else trends(Modifier.fillMaxWidth())
  if (model.nodes.isEmpty()) Text("Node readings unavailable", color = DeskColors.muted, fontSize = 14.sp)
  model.nodes.chunked(if (wide) 4 else 2).forEach { row ->
   Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    row.forEach { NodeCard(it, nodeHealth(it, model.incidents, model.live), nodeIncidents(it.name, model.incidents).size, Modifier.weight(1f)) { openNode(it.name) } }
    repeat((if (wide) 4 else 2) - row.size) { Spacer(Modifier.weight(1f)) }
   }
  }
  ArgoLine(model, openApps)
  ClusterFacts(model)
 }
}

@Composable
private fun NodeCard(node: NodeMetric, health: DomainHealth, incidents: Int, modifier: Modifier, open: () -> Unit) {
 val shape = RoundedCornerShape(14.dp)
 val note = when { !node.ready -> "Not ready"; incidents > 0 -> "$incidents need${if (incidents == 1) "s" else ""} you"; else -> "" }
 Column(modifier.clip(shape).background(DeskColors.surface).then(if (health == DomainHealth.Critical) Modifier.border(1.dp, Color(0xFF3A1D1A), shape) else Modifier)
  .clickable(role = Role.Button, onClickLabel = "Open node", onClick = open).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
   StateMark(health)
   Text(node.name, color = DeskColors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
  Text(note.ifBlank { listOfNotNull(node.role.takeIf(String::isNotBlank), node.pods?.let { "$it pods" }).joinToString(" · ") },
   color = if (note.isBlank()) DeskColors.muted else if (health == DomainHealth.Critical) Glance.critText else Glance.warnText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
  @Composable fun use(label: String, value: Float?) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
   Text(label, Modifier.width(with(LocalDensity.current) { 12.sp.toDp() * 2.6f }), color = DeskColors.muted, fontSize = 12.sp, maxLines = 1)
   ClusterResourceBar(value, Modifier.weight(1f))
   Text(clusterPercentage(value), Modifier.width(with(LocalDensity.current) { 12.sp.toDp() * 2.8f }), color = DeskColors.text, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
  }
  use("CPU", node.cpuPercent.takeIf { node.available })
  use("Mem", nodeMemory(node))
 }
}

@Composable
private fun ArgoLine(model: ClusterModel, open: () -> Unit) {
 val troubled = model.apps.filter { it.health != "Healthy" || it.sync != "Synced" }
 Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface).clickable(role = Role.Button, onClickLabel = "Show all apps", onClick = open)
  .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
  Column(Modifier.weight(1f)) {
   Text(if (model.apps.isEmpty()) "No Argo CD apps reported" else "${model.apps.count { it.sync == "Synced" }}/${model.apps.size} apps synced", color = DeskColors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
   if (troubled.isNotEmpty()) Text("Needs a look: " + troubled.take(3).joinToString { it.name } + if (troubled.size > 3) " +${troubled.size - 3}" else "", color = Glance.warnText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
  Text("All apps ›", color = Color(0xFFB7ABFF), fontSize = 14.sp)
 }
}

@Composable
private fun ClusterFacts(model: ClusterModel) {
 val lines = listOfNotNull(
  model.restarts?.let { "$it container restart${if (it == 1) "" else "s"} in 24 h" },
  model.certificates?.let { certificateLine(it) }
 ) + model.chores.map { it.title }
 if (lines.isEmpty()) return
 Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
  SectionLabel("Upkeep")
  lines.forEach { Text(it, color = DeskColors.text, fontSize = 14.sp, lineHeight = 19.sp) }
 }
}

@Composable
internal fun ClusterFilter(label: String, selected: Boolean, onClick: () -> Unit) {
 Box(
  Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(20.dp))
   .background(if (selected) DeskColors.blue.copy(alpha = .19f) else DeskColors.raised)
   .selectable(selected = selected, role = Role.Tab, onClick = onClick)
   .padding(horizontal = 12.dp),
  contentAlignment = Alignment.Center
 ) {
  Text(label, color = if (selected) DeskColors.blue else DeskColors.text,
   fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
 }
}

internal fun clusterPercentage(value: Float?): String =
 value?.takeIf { it.isFinite() }?.let { "${it.roundToInt()}%" } ?: "—"

@Composable
internal fun ClusterResourceBar(value: Float?, modifier: Modifier = Modifier, warnWhenFull: Boolean = true) {
 LinearProgressIndicator(
  progress = { ((value ?: 0f) / 100f).coerceIn(0f, 1f) },
  modifier = modifier.height(6.dp).clip(RoundedCornerShape(3.dp)),
  color = if (warnWhenFull && (value ?: 0f) > 85f) Glance.warn else DeskColors.blue,
  trackColor = DeskColors.track,
  drawStopIndicator = {}
 )
}

/** "12 certificates · next renews in 9 days (wildcard-lab)". */
internal fun certificateLine(c: dev.olympus.desk.data.CertificateSummary, now: java.time.Instant = java.time.Instant.now()): String {
 val days = runCatching { java.time.Duration.between(now, java.time.Instant.parse(c.nextExpiry)).toDays() }.getOrNull()
 val next = when {
  days == null -> ""
  days < 0 -> " · ${c.nextName} has expired"
  else -> " · next renews in $days days" + if (c.nextName.isNotBlank()) " (${c.nextName})" else ""
 }
 return "${c.total} certificate${if (c.total == 1) "" else "s"}$next"
}
