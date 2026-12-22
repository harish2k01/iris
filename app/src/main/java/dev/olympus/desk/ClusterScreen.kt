package dev.olympus.desk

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
import dev.olympus.desk.data.LiveRepository
import kotlin.math.roundToInt

@Composable
internal fun ClusterOverview(
 openHistory: (String, String) -> Unit,
 openNode: (String) -> Unit
) {
 ClusterChores()
 ClusterNodeCards(openNode)
 var metric by rememberSaveable { mutableStateOf("cpu") }
 @Composable fun metricOverview() {
  MetricHistoryPanel(
   "kind=cluster-$metric",
   openExpanded = { range -> openHistory(metric, range) },
   clusterMetric = metric,
   changeClusterMetric = { metric = it }
  )
 }
 if (wideWindow()) {
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
   Column(Modifier.weight(1.15f)) {
    metricOverview()
   }
   Column(Modifier.weight(1f)) { ClusterNodes(openNode) }
  }
 } else {
  metricOverview()
  ClusterNodes(openNode)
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
internal fun ClusterResourceBar(value: Float?, modifier: Modifier = Modifier) {
 LinearProgressIndicator(
  progress = { ((value ?: 0f) / 100f).coerceIn(0f, 1f) },
  modifier = modifier.height(8.dp),
  color = if ((value ?: 0f) >= 75f) DeskColors.apricot else DeskColors.blue,
  trackColor = DeskColors.raised,
  drawStopIndicator = {}
 )
}

@Composable
private fun ClusterNodes(open: (String) -> Unit) {
 CompanionPanel("Nodes") {
  val nodes = LiveRepository.nodes
  if (nodes.isEmpty()) Text("Node readings unavailable", color = DeskColors.muted, fontSize = 13.sp)
  nodes.forEachIndexed { index, node ->
   val cpu = node.cpuPercent.takeIf { node.available }
   val memory = if (node.available && node.memoryTotalGiB > 0) node.memoryUsedGiB / node.memoryTotalGiB * 100 else null
   val verdict = when {
    !node.ready -> Verdict.Unknown
    (memory ?: 0f) >= 75f -> Verdict.Attention
    else -> Verdict.Calm
   }
   Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open(node.name) },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp)
   ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
     Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
      Text(node.name, color = DeskColors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
       maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
      VerdictMark(verdict, 11.dp)
      Spacer(Modifier.weight(1f))
      val columnWidth = with(androidx.compose.ui.platform.LocalDensity.current) { 60.sp.toDp() }
      val valueColor = DeskColors.text
      listOf("CPU" to cpu, "MEM" to memory).forEach { (label, value) ->
       Text(androidx.compose.ui.text.buildAnnotatedString {
        append("$label ")
        pushStyle(androidx.compose.ui.text.SpanStyle(fontSize = 14.sp, color = valueColor))
        append(clusterPercentage(value))
        pop()
       }, Modifier.width(columnWidth),
        color = DeskColors.muted, fontSize = 12.sp, maxLines = 1,
        textAlign = androidx.compose.ui.text.style.TextAlign.End)
      }
     }
     Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      ClusterResourceBar(cpu, Modifier.weight(1f))
      ClusterResourceBar(memory, Modifier.weight(1f))
     }
    }
    Text("›", color = DeskColors.text, fontSize = 20.sp)
   }
   if (index < nodes.lastIndex) HorizontalDivider(color = DeskColors.raised)
  }
 }
}

/** Cluster-level chores (certificates, volumes, upgrades) at the top of Cluster, in the glance style. */
@Composable
private fun ClusterChores() {
 val chores = LiveRepository.later.filter { it.kind in setOf("certificate", "volume", "upgrade") }
 val restarts = LiveRepository.restarts24h
 if (chores.isEmpty() && restarts == null && LiveRepository.certificates == null) return
 Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
  if (restarts != null) Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(DeskColors.surface).padding(14.dp)) {
   Text("Restarts · 24 h", color = DeskColors.muted, fontSize = 13.sp)
   Text(restarts.toString(), color = DeskColors.text, fontFamily = Geist, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
  }
  Column(Modifier.weight(2f).clip(RoundedCornerShape(16.dp)).background(DeskColors.surface).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
   Text("Later", color = DeskColors.muted, fontSize = 13.sp)
   LiveRepository.certificates?.let { c -> Text(certificateLine(c), color = DeskColors.text, fontSize = 15.sp, maxLines = 1) }
   if (chores.isEmpty()) Text("Certificates, volumes and Talos are up to date", color = DeskColors.text, fontSize = 15.sp)
   chores.take(3).forEach { Text(it.title, color = DeskColors.text, fontSize = 15.sp, maxLines = 1) }
   if (chores.size > 3) Text("+ ${chores.size - 3} more in Attention", color = DeskColors.muted, fontSize = 13.sp)
  }
 }
}

/** One card per node with CPU and memory bars; amber when a node is busy, red when not ready. */
@Composable
private fun ClusterNodeCards(openNode: (String) -> Unit) {
 val nodes = LiveRepository.nodes
 if (nodes.isEmpty()) return
 Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
  nodes.forEach { node ->
   val memory = if (node.memoryTotalGiB > 0) node.memoryUsedGiB / node.memoryTotalGiB * 100 else null
   val cpu = node.cpuPercent.takeIf { node.available }
   val busy = (cpu ?: 0f) > 70f || (memory ?: 0f) > 85f
   Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(DeskColors.surface)
    .clickable(role = Role.Button, onClickLabel = "Open node") { openNode(node.name) }.padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
     Box(Modifier.size(9.dp).clip(RoundedCornerShape(if (busy) 2.dp else 5.dp))
      .background(if (!node.ready) Glance.crit else if (busy) Glance.warn else Glance.ok))
     Text(node.name, color = DeskColors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    @Composable fun bar(label: String, value: Float?) {
     Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text(label, color = DeskColors.muted, fontSize = 12.sp)
      Text(value?.let { "${it.roundToInt()}%" } ?: "—", color = DeskColors.text, fontSize = 12.sp)
     }
     LinearProgressIndicator(progress = { ((value ?: 0f) / 100f).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
      color = if ((value ?: 0f) > 80f) Glance.warn else Glance.info, trackColor = DeskColors.track, drawStopIndicator = {})
    }
    bar("CPU", cpu)
    bar("Memory", memory)
    Text(if (node.ready) listOfNotNull(node.pods?.let { "$it pods" }, "${node.cores} cores").joinToString(" · ") else "Not ready", color = if (node.ready) DeskColors.muted else Glance.crit, fontSize = 12.sp)
   }
  }
 }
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
