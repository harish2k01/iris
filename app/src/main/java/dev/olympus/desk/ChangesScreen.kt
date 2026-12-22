package dev.olympus.desk

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal suspend fun fetchChanges(context: android.content.Context, query: String = ""): ChangeReport {
    val pair = Pairing.read(context) ?: error("Not connected")
    return withContext(Dispatchers.IO) { parseChanges(JSONObject(LiveRepository.request(pair, "/v1/changes$query"))) }
}

private val changeKinds = linkedMapOf("All" to "", "Syncs" to "sync", "Rollouts" to "rollout", "Restarts" to "restart")

internal fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> day.format(DateTimeFormatter.ofPattern("EEEE d MMMM"))
}

internal fun filterChanges(changes: List<ClusterChange>, kind: String, search: String): List<ClusterChange> = changes.filter { change ->
    (kind.isBlank() || change.kind == kind) && (search.isBlank() || listOf(change.app, change.namespace, change.name, change.detail).any { it.contains(search.trim(), ignoreCase = true) })
}

@Composable
internal fun ChangesScreen(openApp: (String) -> Unit) {
    val context = LocalContext.current
    var report by remember { mutableStateOf<ChangeReport?>(null) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var kind by rememberSaveable { mutableStateOf("All") }
    var search by rememberSaveable { mutableStateOf("") }
    var count by rememberSaveable { mutableIntStateOf(40) }
    LaunchedEffect(refresh) {
        while (true) {
            try { report = fetchChanges(context); failed = false } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
            delay(60_000)
        }
    }
    ChangesContent(report, failed, wideWindow(), kind, search, count, ZoneId.systemDefault(), Instant.now(), { kind = it; count = 40 }, { search = it; count = 40 }, { count += 60 }, { refresh++ }, openApp) { link ->
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
    }
}

@Composable
internal fun ChangesContent(
    report: ChangeReport?, failed: Boolean, wide: Boolean, kind: String, search: String, count: Int, zone: ZoneId, now: Instant,
    setKind: (String) -> Unit, setSearch: (String) -> Unit, more: () -> Unit, retry: () -> Unit, openApp: (String) -> Unit, openLink: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (report == null) {
            if (failed) { DeskEmpty("Changes unavailable", "The backend didn't answer, or it is older than this app."); DeskAction("Retry", click = retry) }
            else Text("Loading changes…", color = DeskColors.muted, fontSize = 14.sp)
            return@Column
        }
        if (wide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1.5f)) { DeskSegments(changeKinds.keys.toList(), kind, setKind) }
            Box(Modifier.weight(1f)) { DeskSearch(search, setSearch, "App, namespace or version") }
        } else { DeskSegments(changeKinds.keys.toList(), kind, setKind); DeskSearch(search, setSearch, "App, namespace or version") }
        if (failed) Text("Couldn't refresh. This list may be out of date.", color = Glance.warnText, fontSize = 13.sp)
        else if (report.partial) Text("Some changes are missing because Kubernetes or Argo CD didn't answer.", color = Glance.warnText, fontSize = 13.sp)
        val matches = filterChanges(report.changes, changeKinds[kind].orEmpty(), search)
        if (matches.isEmpty()) DeskEmpty(if (report.changes.isEmpty()) "Nothing changed in 7 days" else "No matching changes")
        val today = now.atZone(zone).toLocalDate()
        matches.take(count).groupBy { it.time.atZone(zone).toLocalDate() }.forEach { (day, changes) ->
            SectionLabel(dayLabel(day, today))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface)) {
                changes.forEachIndexed { index, change ->
                    if (index > 0) HorizontalDivider(color = DeskColors.raised)
                    ChangeRow(change, change.time.atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm")), wide, openApp, openLink)
                }
            }
        }
        if (matches.size > count) DeskAction("${matches.size - count} more", click = more)
        if (report.changes.isNotEmpty()) Text("The last 7 days, from Argo CD, Deployments and pods. Only a container's latest restart is kept.", color = DeskColors.muted, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
internal fun ChangeTag(kind: String) {
    val (label, ground, ink) = when (kind) {
        "sync" -> Triple("Sync", Color(0xFF1A1631), Color(0xFFC9BFFF))
        "restart" -> Triple("Restart", Glance.warnSurface, Glance.warnText)
        else -> Triple("Rollout", Color(0xFF1D2329), Glance.unknown)
    }
    val width = with(LocalDensity.current) { 12.sp.toDp() * 5.4f }
    Text(label, Modifier.width(width).clip(RoundedCornerShape(6.dp)).background(ground).padding(vertical = 3.dp), color = ink, fontSize = 12.sp, lineHeight = 15.sp,
        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1)
}

@Composable
private fun ChangeRow(change: ClusterChange, time: String, wide: Boolean, openApp: (String) -> Unit, openLink: (String) -> Unit) {
    val open = if (change.app.isBlank()) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Open ${change.app}") { openApp(change.app) }
    Row(open.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp, end = if (change.link.isBlank()) 14.dp else 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(time, color = DeskColors.muted, fontSize = 14.sp, maxLines = 1, style = androidx.compose.material3.LocalTextStyle.current.copy(fontFeatureSettings = TabularNumbers))
        if (wide) ChangeTag(change.kind)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (!wide) ChangeTag(change.kind)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(change.name) }
                append("  ")
                withStyle(SpanStyle(color = Glance.unknown)) { append(change.detail) }
            }, color = DeskColors.text, fontSize = 14.sp, lineHeight = 19.sp, maxLines = if (wide) 2 else 4, overflow = TextOverflow.Ellipsis)
        }
        if (wide && change.namespace != change.name) Text(change.namespace, Modifier.widthIn(max = 150.dp), color = DeskColors.muted, fontFamily = GeistMono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (change.link.isNotBlank()) Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = "Open the commit") { openLink(change.link) }.padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center) { Text("Commit ↗", color = Color(0xFFB7ABFF), fontSize = 13.sp, maxLines = 1) }
    }
}

/** The part of an incident that answers "what changed before this?". */
@Composable
internal fun LeadUpCard(lead: LeadUp, start: Instant, partial: Boolean, openApp: (String) -> Unit, openChanges: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("What changed before this", Modifier.weight(1f))
            Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = openChanges), contentAlignment = Alignment.Center) { Text("All changes", color = Color(0xFFB7ABFF), fontSize = 13.sp) }
        }
        lead.near.take(4).forEach { change ->
            val minutes = java.time.Duration.between(change.time, start).toMinutes()
            val before = when { minutes < 1 -> "just before"; minutes < 60 -> "$minutes min before"; else -> "${minutes / 60} h ${minutes % 60} min before" }
            Row(Modifier.fillMaxWidth().then(if (change.app.isBlank()) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Open ${change.app}") { openApp(change.app) }).heightIn(min = 44.dp).padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ChangeTag(change.kind)
                Column(Modifier.weight(1f)) {
                    Text("${change.name} · $before", color = DeskColors.text, fontSize = 14.sp, lineHeight = 19.sp)
                    Text(change.detail, color = DeskColors.muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val elsewhere = if (lead.elsewhere == 0) "" else "${lead.elsewhere} change${if (lead.elsewhere == 1) "" else "s"} elsewhere in the cluster"
        val text = when {
            lead.near.size > 4 -> "+${lead.near.size - 4} more here" + if (elsewhere.isBlank()) "" else " · $elsewhere"
            lead.near.isNotEmpty() -> elsewhere
            else -> "Nothing here in the 2 hours before." + if (elsewhere.isBlank()) "" else " $elsewhere."
        }
        if (text.isNotBlank()) Text(text, Modifier.padding(vertical = 4.dp), color = DeskColors.muted, fontSize = 13.sp, lineHeight = 18.sp)
        if (partial) Text("Some changes couldn't be read.", color = Glance.warnText, fontSize = 13.sp)
    }
}
