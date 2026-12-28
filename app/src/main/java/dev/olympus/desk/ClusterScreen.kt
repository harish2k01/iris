package dev.olympus.desk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlin.math.roundToInt

/** Slower than this is worth a look; it is not an incident. */
internal const val SLOW_MS = 500f

internal fun percentage(value: Float?): String = value?.takeIf { it.isFinite() }?.let { "${it.roundToInt()}%" } ?: "—"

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

internal fun monitorHealth(monitor: MonitorState): DomainHealth = when (monitor.status) {
    "Up" -> if ((monitor.responseMs ?: 0f) > SLOW_MS) DomainHealth.Warning else DomainHealth.Healthy
    "Down" -> DomainHealth.Critical
    else -> DomainHealth.Unknown
}

/** Problems first, then slowest first: the order that answers "what is struggling?". */
internal fun monitorOrder(monitors: List<MonitorState>): List<MonitorState> =
    monitors.sortedWith(compareBy<MonitorState>({ when (it.status) { "Down" -> 0; "Unknown" -> 1; "Up" -> 3; else -> 2 } }, { -(it.responseMs ?: -1f) }))

internal fun responseLabel(ms: Float): String = if (ms >= 1000) String.format(java.util.Locale.US, "%.1f s", ms / 1000) else "${ms.roundToInt()} ms"

/** What the Cluster screen shows, so it can be rendered without a backend. */
internal data class ClusterModel(
    val nodes: List<NodeMetric>, val incidents: List<LabEvent>, val live: Boolean, val monitors: List<MonitorState>, val cpu: Float?, val memory: Float?
)

/** [ring] marks the small ring the glance's ring turns into; [arrival] is how far the screen has come in. */
@Composable
internal fun ClusterScreen(back: () -> Unit, ring: Modifier, arrival: () -> Float, openNode: (String) -> Unit) {
    val now = rememberMinute()
    ClusterContent(
        ClusterModel(LiveRepository.nodes, currentVerdict().incidents, LiveRepository.state.startsWith("Live"), LiveRepository.monitors, LiveRepository.cpuPercent, LiveRepository.memoryPercent),
        wideWindow(), back, openNode, arrival
    ) { MiniRing(clockText(now), currentHealth(now.toInstant()), ring) }
}

@Composable
internal fun ClusterContent(model: ClusterModel, wide: Boolean, back: () -> Unit, openNode: (String) -> Unit, arrival: () -> Float = { 1f }, mark: @Composable () -> Unit = {}) {
    @Composable fun totals(modifier: Modifier = Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(24.dp)) { Total("CPU", model.cpu); Total("Memory", model.memory) }
    ScreenFrame("Cluster", wide, back, mark = mark, note = if (model.live) "" else "Last known", trailing = { if (wide) totals() }, header = Modifier.rise(0, arrival, 0.dp)) {
        if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { NodeTable(model, arrival, openNode) }
            Column(Modifier.width(280.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp).rise(2, arrival)) { ServiceList(model) }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            totals(Modifier.rise(0, arrival)); NodeTable(model, arrival, openNode); Column(Modifier.rise(4, arrival)) { ServiceList(model) }
        }
    }
}

@Composable
private fun Total(label: String, value: Float?) = Text(buildAnnotatedString {
    append("$label ")
    withStyle(SpanStyle(color = DeskColors.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)) { append(percentage(value)) }
}, color = DeskColors.muted, fontSize = 15.sp, maxLines = 1)

@Composable
private fun ClusterCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(DeskColors.surface).padding(vertical = 4.dp), content = content)

@Composable
private fun NodeTable(model: ClusterModel, arrival: () -> Float, open: (String) -> Unit) = ClusterCard(Modifier.rise(0, arrival)) {
    @Composable fun RowScope.heading(text: String, weight: Float, end: Boolean = false) =
        Text(text, Modifier.weight(weight), color = DeskColors.muted, fontSize = 14.sp, maxLines = 1, textAlign = if (end) TextAlign.End else TextAlign.Start)
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 18.dp).clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        heading("Node", 1.25f); heading("CPU", 1f); heading("Memory", 1f); heading("Pods", .45f, end = true)
    }
    if (model.nodes.isEmpty()) Text("No node readings yet", Modifier.padding(18.dp), color = DeskColors.muted, fontSize = 16.sp)
    model.nodes.forEachIndexed { index, node ->
        HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = Glance.line)
        val health = nodeHealth(node, model.incidents, model.live)
        val cpu = node.cpuPercent.takeIf { node.available }
        val memory = nodeMemory(node)
        Row(Modifier.fillMaxWidth().rise(index + 1, arrival).clickable(role = Role.Button, onClickLabel = "Open node") { open(node.name) }
            .semantics(mergeDescendants = true) { contentDescription = "${node.name}, ${health.name.lowercase()}, CPU ${percentage(cpu)}, memory ${percentage(memory)}, ${node.pods ?: "unknown"} pods" }
            .heightIn(min = 60.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.weight(1.25f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StateMark(health, 13.dp)
                Text(node.name, color = DeskColors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Use(cpu, Modifier.weight(1f)); Use(memory, Modifier.weight(1f))
            Text(node.pods?.toString() ?: "—", Modifier.weight(.45f), color = Glance.unknown, fontSize = 16.sp, textAlign = TextAlign.End, maxLines = 1)
        }
    }
}

@Composable
private fun Use(value: Float?, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
    val full = (value ?: 0f) > 85f
    Text(percentage(value), color = if (full) Glance.warnText else DeskColors.text, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        style = LocalTextStyle.current.copy(fontFeatureSettings = TabularNumbers))
    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(barTrack)) {
        Box(Modifier.fillMaxWidth(((value ?: 0f) / 100f).coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(if (full) Glance.warn else DeskColors.blue))
    }
}

internal val barTrack = androidx.compose.ui.graphics.Color(0xFF262D36)

@Composable
private fun ServiceList(model: ClusterModel) = ClusterCard {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Services", Modifier.weight(1f), color = DeskColors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (model.monitors.isNotEmpty()) Text("${model.monitors.count { it.status == "Up" }} of ${model.monitors.size} up", color = DeskColors.muted, fontSize = 14.sp)
    }
    if (model.monitors.isEmpty()) Text("Uptime Kuma hasn't reported yet", Modifier.padding(18.dp), color = DeskColors.muted, fontSize = 16.sp)
    monitorOrder(model.monitors).forEach { monitor ->
        HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = Glance.line)
        val health = if (model.live) monitorHealth(monitor) else DomainHealth.Unknown
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.heightIn(min = 48.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StateMark(health, 13.dp)
            Text(monitor.name, Modifier.weight(1f), color = DeskColors.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (monitor.status == "Up") monitor.responseMs?.let(::responseLabel) ?: "Up" else monitor.status, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                color = when (health) { DomainHealth.Critical -> Glance.critText; DomainHealth.Warning -> Glance.warnText; else -> DeskColors.text },
                style = LocalTextStyle.current.copy(fontFeatureSettings = TabularNumbers))
        }
    }
}
