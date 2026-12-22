package dev.olympus.desk

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The Argo CD application an incident belongs to: named by the incident itself, or the longest name its pod starts with. */
internal fun appFor(event: LabEvent, apps: List<ServiceState>): ServiceState? =
    if (event.id.startsWith("app:")) apps.firstOrNull { it.name == event.id.removePrefix("app:") }
    else if (event.pod.isBlank()) null
    else apps.filter { it.namespace == event.namespace && event.pod.startsWith(it.name) }.maxByOrNull { it.name.length }

/** An alert about an application or a disk names the pod that reported it, which is not the pod with the problem. */
internal fun affectedPod(event: LabEvent): String = event.pod.takeIf { domainOf(event) == LabDomain.Workloads && event.namespace.isNotBlank() }.orEmpty()

/** Where the reader goes next, outside Iris or to a node. */
internal sealed interface NextStop {
    data class Link(val label: String, val url: String) : NextStop
    data class Node(val name: String) : NextStop
}

internal fun nextStop(event: LabEvent, links: Map<String, String>): NextStop? {
    val pod = affectedPod(event)
    val domain = domainOf(event)
    val grafana = links["grafana"]
    val argo = links["argo"]?.trimEnd('/')
    return when {
        pod.isNotBlank() && grafana != null -> NextStop.Link("Logs in Grafana ↗", grafanaLogs(grafana, event.namespace, pod))
        domain == LabDomain.Apps && argo != null ->
            NextStop.Link("Open in Argo CD ↗", argo + "/applications" + if (event.id.startsWith("app:")) "/" + encoded(event.id.removePrefix("app:")) else "")
        alertLink(event, links.values) != null -> alertLink(event, links.values)
        domain in setOf(LabDomain.Nodes, LabDomain.Storage, LabDomain.Workloads) && event.node.isNotBlank() -> NextStop.Node(event.node)
        else -> null
    }
}

private val markdownLink = Regex("\\[([^\\]]+)]\\((https://[^)\\s]+)\\)")

/** The link an alert rule carries in its description, when it goes to a tool the backend already names. Anyone who can send an event could write any other. */
private fun alertLink(event: LabEvent, tools: Collection<String>): NextStop.Link? {
    fun host(url: String) = runCatching { java.net.URI(url).host }.getOrNull()
    val hosts = tools.mapNotNull(::host).toSet()
    return markdownLink.findAll(event.detail).firstOrNull { host(it.groupValues[2]) in hosts }?.let { NextStop.Link("${it.groupValues[1]} ↗", it.groupValues[2]) }
}

/** Alert rules are written in Markdown for chat; here only the words matter. */
internal fun plainText(markdown: String): String = markdown.lines()
    .map { it.replace(markdownLink) { link -> if (it.trim() == link.value) "" else link.groupValues[1] }.replace("**", "").replace("`", "").trim() }
    .filter(String::isNotBlank).joinToString("\n")

private fun encoded(value: String) = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

/** Grafana Explore on the pod's last hour of logs. The Loki data source's uid is "loki". */
internal fun grafanaLogs(grafana: String, namespace: String, pod: String): String {
    fun quoted(value: String) = value.filter { it.isLetterOrDigit() || it in "-._" }
    val source = """{"type":"loki","uid":"loki"}"""
    val expression = """{namespace=\"${quoted(namespace)}\",pod=\"${quoted(pod)}\"}"""
    val panes = """{"iris":{"datasource":"loki","queries":[{"refId":"A","expr":"$expression","datasource":$source}],"range":{"from":"now-1h","to":"now"}}}"""
    return "${grafana.trimEnd('/')}/explore?schemaVersion=1&orgId=1&panes=${encoded(panes)}"
}

/** The one cluster write that could help: sync an application, or restart what is failing. */
internal fun suggestedAction(event: LabEvent): PendingAction? = when {
    event.id.startsWith("app:") -> syncAction(event.id.removePrefix("app:"))
    else -> restartTargetFor(event.namespace, affectedPod(event))?.let(::restartAction)
}

internal fun problemMessage(event: LabEvent): String {
    val data = runCatching { JSONObject(event.detail) }.getOrNull()
    val text = if (data == null) event.detail.replace(Regex("(?i)Response body:\\s*$"), "").trim()
    else listOf("message", "description", "msg").map { data.optString(it) }.firstOrNull(String::isNotBlank).orEmpty()
    return when {
        event.id.startsWith("app:") -> argoMessage(event)
        text.isBlank() || text == event.title -> event.nextStep.ifBlank { glanceTitle(event) + "." }
        else -> plainText(text)
    }
}

private fun argoMessage(event: LabEvent): String {
    val (health, sync) = event.title.substringAfter(" · ", "").split(" / ").let { it.first() to it.getOrElse(1) { "" } }
    return listOfNotNull(
        when (health) {
            "Degraded" -> "Part of this app is failing."
            "Missing" -> "Part of this app is missing from the cluster."
            "Progressing" -> "This app is still rolling out."
            else -> null
        },
        if (sync == "OutOfSync") "The cluster doesn't match what is in Git." else null
    ).joinToString(" ").ifBlank { "Argo CD can't confirm this app." }
}

internal fun problemPlace(event: LabEvent): String {
    val pod = affectedPod(event)
    val place = if (pod.isNotBlank()) "${event.namespace}/$pod" else event.namespace
    val node = event.node.takeIf { it.isNotBlank() && domainOf(event) != LabDomain.Apps }?.let { "on $it" }
    return listOfNotNull(place.ifBlank { event.source }, node).joinToString(" · ")
}

internal fun problemTime(event: LabEvent, now: Instant, zone: ZoneId): String {
    fun clock(value: String) = runCatching {
        val at = Instant.parse(value).atZone(zone)
        at.format(DateTimeFormatter.ofPattern(if (at.toLocalDate() == now.atZone(zone).toLocalDate()) "HH:mm" else "d MMM HH:mm"))
    }.getOrDefault("")
    if (event.state == "Resolved" || event.state == "Recovery") return "resolved ${clock(event.resolvedAt.ifBlank { event.lastSeen.ifBlank { event.time } })}".trim()
    val since = clock(event.time)
    return if (since.isBlank()) "" else listOf("since $since", eventAge(event, now)).filter(String::isNotBlank).joinToString(" · ")
}

internal suspend fun fetchChanges(context: android.content.Context, query: String = ""): ChangeReport {
    val pair = Pairing.read(context) ?: error("Not connected")
    return withContext(Dispatchers.IO) { parseChanges(JSONObject(LiveRepository.request(pair, "/v1/changes$query"))) }
}

/** One problem: what is wrong, what changed just before, and what can be done about it. */
@Composable
internal fun ProblemScreen(id: String, fallback: LabEvent?, back: () -> Unit, openNode: (String) -> Unit) {
    val context = LocalContext.current
    val wide = wideWindow()
    val current = (LiveRepository.active + LiveRepository.events).find { it.id == id } ?: fallback?.takeIf { it.id == id }
    var retained by remember(id) { mutableStateOf<LabEvent?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(id, retry) {
        if (current != null) return@LaunchedEffect
        failed = false
        try {
            val pair = Pairing.read(context) ?: error("Not connected")
            retained = withContext(Dispatchers.IO) { LiveRepository.event(JSONObject(LiveRepository.request(pair, "/v1/events/item?id=${encoded(id)}"))) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    LaunchedEffect(current) { if (current != null) retained = current }
    val event = current ?: retained
    if (event == null) {
        ScreenFrame("Problem", wide, back) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (failed) "This problem is no longer recorded, or the backend can't be reached." else "Loading…", color = DeskColors.muted, fontSize = 16.sp)
                if (failed) DeskAction("Try again") { retry++ }
            }
        }
        return
    }
    val app = appFor(event, LiveRepository.services)
    var changes by remember(event.id, event.time) { mutableStateOf<ChangeReport?>(null) }
    LaunchedEffect(event.id, event.time) {
        val start = runCatching { Instant.parse(event.time) }.getOrNull() ?: return@LaunchedEffect
        changes = try { fetchChanges(context, "?since=${encoded(start.minus(leadUpWindow).toString())}&until=${encoded(start.toString())}") }
        catch (e: CancellationException) { throw e } catch (_: Exception) { ChangeReport(emptyList(), partial = true) }
    }
    ProblemContent(event, changes?.let { report -> leadUp(event, app?.name, report.changes)?.let { it to report.partial } }, wide, Instant.now(), back) {
        ProblemActions(event, openNode)
    }
}

@Composable
internal fun ProblemContent(event: LabEvent, lead: Pair<LeadUp, Boolean>?, wide: Boolean, now: Instant, back: () -> Unit, actions: @Composable () -> Unit) {
    val time = problemTime(event, now, ZoneId.systemDefault())
    ScreenFrame(glanceTitle(event), wide, back, mark = { if (event.state == "Firing") SeverityDot(event.kind.equals("critical", true), 18.dp) },
        trailing = { if (wide) Text(time, color = DeskColors.muted, fontSize = 16.sp, maxLines = 1) }) {
        @Composable fun evidence() {
            ProblemCard {
                Text(problemMessage(event), color = DeskColors.text, fontSize = 19.sp, lineHeight = 27.sp, fontWeight = FontWeight.Medium, maxLines = 6, overflow = TextOverflow.Ellipsis)
                Text(problemPlace(event), color = DeskColors.muted, fontSize = 14.sp, lineHeight = 19.sp, fontFamily = GeistMono)
                if (!wide && time.isNotBlank()) Text(time, color = DeskColors.muted, fontSize = 15.sp)
            }
            if (lead != null) ChangedBefore(lead.first, lead.second, runCatching { Instant.parse(event.time) }.getOrNull() ?: now)
        }
        val gap = Arrangement.spacedBy(14.dp)
        if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = gap) { evidence() }
            Column(Modifier.width(240.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { actions() }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = gap) {
            evidence()
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { actions() }
        }
    }
}

@Composable
private fun ProblemCard(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(DeskColors.surface).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

internal fun beforeLabel(minutes: Long): String = when {
    minutes < 1 -> "just before"
    minutes < 60 -> "$minutes min before"
    minutes % 60 == 0L -> "${minutes / 60} h before"
    else -> "${minutes / 60} h ${minutes % 60} min before"
}

@Composable
private fun ChangedBefore(lead: LeadUp, partial: Boolean, start: Instant) = ProblemCard {
    Text("Changed just before", color = DeskColors.muted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    lead.near.take(3).forEach { change ->
        Column {
            Text(change.detail.ifBlank { change.name }, color = DeskColors.text, fontSize = 16.sp, lineHeight = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${change.name} · ${beforeLabel(Duration.between(change.time, start).toMinutes())}", color = DeskColors.muted, fontSize = 14.sp, lineHeight = 19.sp)
        }
    }
    if (lead.near.isEmpty()) Text(if (partial) "Changes couldn't be read." else "Nothing here in the 2 hours before.", color = DeskColors.text, fontSize = 16.sp)
    else if (partial) Text("Some changes couldn't be read.", color = Glance.warnText, fontSize = 14.sp)
}

@Composable
private fun ProblemActions(event: LabEvent, openNode: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember(event.id) { mutableStateOf<PendingAction?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember(event.id) { mutableStateOf("") }
    val firing = event.state == "Firing"
    ProblemButtons(nextStop(event, LiveRepository.dashboardLinks), suggestedAction(event).takeIf { firing && LiveRepository.actionsEnabled }, firing, Snoozes.isSnoozed(event), busy, message,
        go = { stop ->
            when (stop) {
                is NextStop.Node -> openNode(stop.name)
                is NextStop.Link -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(stop.url))) }.onFailure { message = "No browser on this phone can open it." }
            }
        },
        ask = { pending = it },
        snooze = { on -> if (on) { Snoozes.snooze(event, 60); message = "Off the glance for 1 h" } else { Snoozes.clear(event); message = "Back on the glance" } })
    pending?.let { action ->
        ConfirmActionDialog(action, cancel = { pending = null }) {
            pending = null
            val pair = Pairing.read(context)
            if (pair == null) message = "Not connected"
            else if (!busy) {
                busy = true
                message = "Asking the backend…"
                scope.launch {
                    val error = withContext(Dispatchers.IO) { action.run(pair) }
                    busy = false
                    message = error ?: action.done
                }
            }
        }
    }
}

@Composable
internal fun ProblemButtons(
    stop: NextStop?, action: PendingAction?, firing: Boolean, snoozed: Boolean, busy: Boolean, message: String,
    go: (NextStop) -> Unit, ask: (PendingAction) -> Unit, snooze: (Boolean) -> Unit
) {
    val full = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    if (stop != null) DeskAction(when (stop) { is NextStop.Link -> stop.label; is NextStop.Node -> "See ${stop.name}" }, primary = true, modifier = full) { go(stop) }
    if (action != null) DeskAction("${action.verb} ${action.target}…", enabled = !busy, modifier = full) { ask(action) }
    if (firing || snoozed) DeskAction(if (snoozed) "Undo snooze" else "Snooze 1 h", modifier = full) { snooze(!snoozed) }
    if (message.isNotEmpty()) Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Glance.irisText, fontSize = 15.sp, lineHeight = 20.sp)
}
