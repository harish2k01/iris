package dev.olympus.desk

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

internal data class MetricSample(val time: Long, val value: Float?)
internal data class NodeHistory(val start: Long, val end: Long, val step: Long, val series: Map<String, List<MetricSample>>)
internal data class NodeStats(val disk: Float?, val receive: Float?, val transmit: Float?)

/** A missing sample or missing interval must never become a continuous healthy line. */
internal fun historyEdges(points: List<MetricSample>, step: Long): List<Pair<MetricSample, MetricSample>> =
    points.zipWithNext().filter { (a, b) -> a.value?.isFinite() == true && b.value?.isFinite() == true && b.time > a.time && b.time - a.time <= step * 3 / 2 }

private fun JSONObject.reading(key: String): Float? = if (isNull(key)) null else optDouble(key).toFloat().takeIf { it.isFinite() }

internal fun parseNodeHistory(json: JSONObject): NodeHistory {
    val list = json.getJSONArray("series")
    return NodeHistory(json.getLong("start"), json.getLong("end"), json.getLong("step"), (0 until list.length()).associate { index ->
        val series = list.getJSONObject(index)
        val points = series.getJSONArray("points")
        series.getString("name") to (0 until points.length()).map { points.getJSONObject(it).let { point -> MetricSample(point.getLong("time"), point.reading("value")) } }
    })
}

internal fun networkLabel(receive: Float?, transmit: Float?): String {
    fun figure(value: Float) = String.format(java.util.Locale.US, "%.1f", value)
    return if (receive == null || transmit == null) "—" else "↓ ${figure(receive)}  ↑ ${figure(transmit)} MiB/s"
}

/** One node: CPU and memory over time, and what else it is short of. */
@Composable
internal fun NodeScreen(name: String, back: () -> Unit) {
    val context = LocalContext.current
    var range by rememberSaveable { mutableStateOf("6 h") }
    var history by remember(name, range) { mutableStateOf<NodeHistory?>(null) }
    var failed by remember(name, range) { mutableStateOf(false) }
    var stats by remember(name) { mutableStateOf<NodeStats?>(null) }
    val path = java.net.URLEncoder.encode(name, "UTF-8")
    suspend fun read(url: String): JSONObject { val pair = Pairing.read(context) ?: error("Not connected"); return withContext(Dispatchers.IO) { JSONObject(LiveRepository.request(pair, url)) } }
    LaunchedEffect(name, range) {
        while (true) {
            try { history = parseNodeHistory(read("/v1/metrics/history?kind=node&node=$path&range=${range.replace(" ", "")}")); failed = false }
            catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
            delay(60_000)
        }
    }
    LaunchedEffect(name) {
        while (true) {
            try { stats = read("/v1/nodes/$path").optJSONObject("stats")?.let { NodeStats(it.reading("diskUsedPercent"), it.reading("receiveMiBs"), it.reading("transmitMiBs")) } }
            catch (e: CancellationException) { throw e } catch (_: Exception) {}
            delay(60_000)
        }
    }
    val live = LiveRepository.state.startsWith("Live")
    val node = LiveRepository.nodes.find { it.name == name }
    NodeContent(name, node, node?.let { nodeHealth(it, currentVerdict().incidents, live) } ?: DomainHealth.Unknown, stats, history, failed, range, { range = it }, wideWindow(), ZoneId.systemDefault(), back)
}

@Composable
internal fun NodeContent(
    name: String, node: NodeMetric?, health: DomainHealth, stats: NodeStats?, history: NodeHistory?, failed: Boolean, range: String, setRange: (String) -> Unit,
    wide: Boolean, zone: ZoneId, back: () -> Unit
) {
    ScreenFrame(name, wide, back, mark = { StateMark(health, 15.dp) }, note = if (wide) node?.role?.lowercase().orEmpty() else "",
        trailing = { Box(Modifier.width(IntrinsicSize.Max)) { DeskSegments(listOf("1 h", "6 h", "24 h"), range, setRange) } }) {
        val charts = listOf(
            Triple("CPU", node?.cpuPercent?.takeIf { node.available }, node?.let { "of ${it.cores} cores" }.orEmpty()),
            Triple("Memory", node?.let(::nodeMemory), node?.let { String.format(java.util.Locale.US, "of %.1f GiB", it.memoryTotalGiB) }.orEmpty())
        )
        val facts = listOf(
            Triple("Disk", stats?.disk?.let { "${it.roundToInt()}% full" } ?: "—", (stats?.disk ?: 0f) >= 80f),
            Triple("Pods", node?.pods?.toString() ?: "—", false),
            Triple("Network", networkLabel(stats?.receive, stats?.transmit), false)
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { charts.forEach { NodeChart(it.first, it.second, it.third, history, failed, zone, Modifier.weight(1f)) } }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { facts.forEach { NodeFact(it.first, it.second, it.third, Modifier.weight(1f)) } }
            } else {
                charts.forEach { NodeChart(it.first, it.second, it.third, history, failed, zone, Modifier.fillMaxWidth()) }
                facts.forEach { NodeFact(it.first, it.second, it.third, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun NodeChart(label: String, current: Float?, capacity: String, history: NodeHistory?, failed: Boolean, zone: ZoneId, modifier: Modifier) {
    val points = history?.series?.get(label).orEmpty()
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(DeskColors.surface).padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(label, color = Glance.unknown, fontSize = 16.sp)
            Text(capacity, Modifier.weight(1f), color = DeskColors.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(percentage(current), color = DeskColors.text, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        val note = when { failed && history == null -> "History unavailable"; history == null -> "Loading…"; points.none { it.value != null } -> "No readings in this period"; else -> "" }
        val ink = DeskColors.blue
        Row(Modifier.height(100.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = "$label history, now ${percentage(current)}" }) {
                    listOf(0f, .5f, 1f).forEach { drawLine(barTrack, Offset(0f, size.height * it), Offset(size.width, size.height * it), 1.dp.toPx()) }
                    if (history == null) return@Canvas
                    val span = (history.end - history.start).coerceAtLeast(1).toFloat()
                    fun at(sample: MetricSample) = Offset((sample.time - history.start) / span * size.width, size.height * (1 - sample.value!!.coerceIn(0f, 100f) / 100f))
                    val edges = historyEdges(points, history.step)
                    // One shape for the whole fill, so neighbouring pieces leave no seams.
                    drawPath(Path().apply {
                        edges.forEachIndexed { index, (a, b) ->
                            val from = at(a); val to = at(b)
                            if (index == 0 || edges[index - 1].second != a) { moveTo(from.x, size.height); lineTo(from.x, from.y) }
                            lineTo(to.x, to.y)
                            if (index == edges.lastIndex || edges[index + 1].first != b) { lineTo(to.x, size.height); close() }
                        }
                    }, ink.copy(alpha = .14f))
                    edges.forEach { (a, b) -> drawLine(ink, at(a), at(b), 2.dp.toPx(), StrokeCap.Round) }
                }
                if (note.isNotEmpty()) Text(note, Modifier.background(DeskColors.surface).padding(horizontal = 8.dp), color = DeskColors.muted, fontSize = 14.sp)
            }
            Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                listOf("100%", "50%", "0%").forEach { Text(it, color = DeskColors.muted, fontSize = 12.sp, lineHeight = 13.sp) }
            }
        }
        if (history != null) Row(Modifier.fillMaxWidth().padding(end = 40.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val clock = remember(zone) { DateTimeFormatter.ofPattern("HH:mm").withZone(zone) }
            listOf(clock.format(Instant.ofEpochSecond(history.start)), clock.format(Instant.ofEpochSecond((history.start + history.end) / 2)), if (failed) clock.format(Instant.ofEpochSecond(history.end)) else "now")
                .forEach { Text(it, color = DeskColors.muted, fontSize = 12.sp, lineHeight = 15.sp) }
        }
    }
}

@Composable
private fun NodeFact(label: String, value: String, warn: Boolean, modifier: Modifier) {
    Row(modifier.clip(RoundedCornerShape(16.dp)).background(DeskColors.surface).semantics(mergeDescendants = true) {}.heightIn(min = 54.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Glance.unknown, fontSize = 16.sp, maxLines = 1)
        Text(value, color = if (warn) Glance.warnText else DeskColors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
