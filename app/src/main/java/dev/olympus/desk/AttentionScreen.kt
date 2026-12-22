package dev.olympus.desk

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*

internal fun snoozedIncidents(): List<LabEvent> =
    LiveRepository.active.filter { it.state == "Firing" && Snoozes.isSnoozed(it) }

/** Incidents by area, keeping the incoming order: the area with the most severe incident comes first. */
internal fun incidentsByDomain(incidents: List<LabEvent>): List<Pair<LabDomain, List<LabEvent>>> =
    incidents.groupBy(::domainOf).toList()

/** Attention: what needs you now, chores for later, what you snoozed, and the full history. */
@Composable
internal fun AttentionScreen(open: (LabEvent) -> Unit) {
    var section by rememberSaveable { mutableStateOf("Now") }
    val state = currentVerdict()
    AttentionContent(state.incidents, LiveRepository.later, snoozedIncidents(), LiveRepository.state, state.verdict == Verdict.Calm, wideWindow(), section, { section = it }, open) {
        NotificationInbox(open = open)
    }
}

@Composable
internal fun AttentionContent(
    now: List<LabEvent>, later: List<Chore>, snoozed: List<LabEvent>, connection: String, confirmed: Boolean, wide: Boolean,
    section: String, choose: (String) -> Unit, open: (LabEvent) -> Unit, history: @Composable () -> Unit
) {
    val live = connection.startsWith("Live")
    val labels = listOf("Now" to now.size, "Later" to later.size, "Snoozed" to snoozed.size, "History" to 0)
        .associate { (name, count) -> name to if (count > 0) "$name $count" else name }
    @Composable fun Tabs(modifier: Modifier) = Box(modifier) {
        DeskSegments(labels.values.toList(), labels.getValue(section), { choice -> choose(choice.substringBefore(' ')) })
    }
    Column(Modifier.fillMaxSize().padding(top = if (wide) 12.dp else 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Attention", color = DeskColors.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            if (wide) Tabs(Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            Text(if (live) "Live" else connection, color = DeskColors.muted, fontSize = 13.sp, maxLines = 1)
        }
        if (!wide) Tabs(Modifier.fillMaxWidth())
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (section) {
                "Now" -> {
                    when {
                        now.isNotEmpty() -> IncidentGroups(now, wide, open)
                        confirmed -> AttentionEmpty("Nothing needs you", if (later.isEmpty()) "No chores waiting either." else "The chores below can wait.")
                        live -> AttentionEmpty("Nothing firing, but not confirmed", "Some sources are missing or out of date. See Source delivery under History.")
                        else -> AttentionEmpty("Can't tell right now", "The backend isn't answering, so incidents can't be confirmed.")
                    }
                    if (later.isNotEmpty()) LaterLine(later) { choose("Later") }
                }
                "Later" -> if (later.isEmpty()) AttentionEmpty("No chores", "Certificates, volumes, upgrades and dependency updates show up here before they become urgent.")
                    else {
                        Text("Chores never change the glance.", color = DeskColors.muted, fontSize = 13.sp)
                        later.forEach { ChoreRow(it) }
                    }
                "Snoozed" -> if (snoozed.isEmpty()) AttentionEmpty("Nothing snoozed", "Snoozed incidents wait here until their time is up.")
                    else IncidentGroups(snoozed, wide, open)
                else -> history()
            }
        }
    }
}

@Composable
private fun IncidentGroups(incidents: List<LabEvent>, wide: Boolean, open: (LabEvent) -> Unit) {
    incidentsByDomain(incidents).forEach { (domain, group) ->
        SectionLabel(domain.label)
        group.forEach { AttentionIncidentRow(it, wide, open) }
    }
}

@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier.semantics { heading() }, color = DeskColors.muted, fontSize = 12.sp, letterSpacing = .6.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun AttentionEmpty(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = DeskColors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(body, color = DeskColors.muted, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun LaterLine(later: List<Chore>, open: () -> Unit) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = Glance.unknown, fontWeight = FontWeight.SemiBold)) { append("Later ${later.size}") }
            append("  " + later.joinToString(" · ") { it.title })
        },
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF101317))
            .clickable(role = Role.Button, onClickLabel = "Show chores", onClick = open).heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 12.dp),
        color = DeskColors.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun AttentionIncidentRow(event: LabEvent, wide: Boolean, open: (LabEvent) -> Unit) {
    val critical = event.kind.equals("critical", true)
    val snoozed = Snoozes.isSnoozed(event)
    val shape = RoundedCornerShape(16.dp)
    val target = listOf(event.namespace, event.pod).filter(String::isNotBlank).joinToString("/")
    val age = eventAge(event, java.time.Instant.now())
    Row(
        Modifier.fillMaxWidth().clip(shape).background(DeskColors.surface)
            .then(if (critical) Modifier.border(1.dp, Color(0xFF3A1D1A), shape) else Modifier)
            .clickable(role = Role.Button, onClickLabel = "Open incident") { open(event) }
            .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SeverityDot(critical)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(glanceTitle(event), color = DeskColors.text, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = if (wide) 1 else 2, overflow = TextOverflow.Ellipsis)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = if (critical) Glance.critText else Glance.warnText, fontWeight = FontWeight.SemiBold)) { append(if (critical) "Critical" else "Warning") }
                if (!wide && age.isNotBlank()) append(" · $age")
                if (event.node.isNotBlank()) append(" · ${event.node}")
                if (target.isNotBlank()) { append(" · "); withStyle(SpanStyle(fontFamily = GeistMono, fontSize = 12.sp)) { append(target) } }
                else if (event.source.isNotBlank()) append(" · ${event.source}")
            }, color = DeskColors.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (wide && age.isNotBlank()) Text(age, color = Glance.unknown, fontSize = 15.sp, maxLines = 1)
        DeskAction(if (snoozed) "Unsnooze" else "Snooze 1 h") { if (snoozed) Snoozes.clear(event) else Snoozes.snooze(event, 60) }
        if (wide) DeskAction("Open", primary = true) { open(event) }
    }
}

@Composable
private fun ChoreRow(chore: Chore) {
    val context = LocalContext.current
    val link = chore.link.takeIf { it.startsWith("https://") }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(DeskColors.surface)
            .then(if (link != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open link") {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
            } else Modifier)
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(Modifier.size(12.dp).border(2.dp, DeskColors.muted, RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f)) {
            Text(chore.title, color = DeskColors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (chore.detail.isNotBlank()) Text(chore.detail, color = DeskColors.muted, fontSize = 13.sp, maxLines = 2)
        }
        if (link != null) Text("Open ↗", color = DeskColors.blue, fontSize = 14.sp)
    }
}
