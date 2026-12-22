package dev.olympus.desk

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.ExperimentalUnitApi
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONObject
import kotlinx.coroutines.*

private val EventPaper: Color @Composable get() = DeskColors.text
private val EventMuted: Color @Composable get() = DeskColors.muted
private val EventWarm: Color @Composable get() = DeskColors.apricot
private fun sourceApp(source:String)=LiveRepository.services.find{it.name.replace("-","").equals(source.replace(" ","").replace("-",""),true)}
private fun eventTag(event: LabEvent): String = when (event.state) {
 "Firing" -> "FIRING"
 "Pending" -> "PENDING"
 "Resolved", "Recovery" -> "RESOLVED"
 "Unknown" -> "UNCONFIRMED"
 else -> if (event.source == "Kubernetes") "EVENT" else "NOTICE"
}

private fun groupingKey(e: LabEvent) =
 listOf(e.source, e.title, e.detail, e.kind, eventTag(e), e.namespace, e.resource, e.pod, e.container)

@Composable internal fun NotificationInbox(initialSource:String="All",initialSection:String="All",recentOnly:Boolean=false,open:(LabEvent)->Unit){
 val context=LocalContext.current;val scope=rememberCoroutineScope()
 var source by rememberSaveable(initialSource){mutableStateOf(initialSource)}
 var historyJob by remember{mutableStateOf<Job?>(null)}
 LaunchedEffect(Unit){Pairing.read(context)?.let{LiveRepository.loadDeliveries(it)}}

 var older by remember{mutableStateOf(emptyList<LabEvent>())};var next by remember{mutableIntStateOf(0)};var total by remember{mutableIntStateOf(-1)};var loading by remember{mutableStateOf(false)};var historyError by remember{mutableStateOf(false)}
 fun more(){historyJob?.cancel();val requestSource=source;historyJob=scope.launch{loading=true;historyError=false;try{val pair=Pairing.read(context)?:error("Pairing required");val page=withContext(Dispatchers.IO){JSONObject(LiveRepository.request(pair,"/v1/events/history?offset=$next&source="+java.net.URLEncoder.encode(requestSource,"UTF-8")))};if(requestSource!=source)return@launch;val list=page.getJSONArray("events");older=(older+(0 until list.length()).map{val e=list.getJSONObject(it);LiveRepository.event(e)}).distinctBy{it.id};next=page.getInt("next");total=page.getInt("total")}catch(e:CancellationException){throw e}catch(_:Exception){historyError=true}finally{loading=false}}}
 var query by rememberSaveable{mutableStateOf("")};var period by rememberSaveable(initialSection){mutableStateOf(initialSection)}
 var kindFilter by rememberSaveable { mutableStateOf("All") }
 val showTests=LocalShowTests.current
 LaunchedEffect(period){kindFilter="All"}
 LaunchedEffect(source,period){historyJob?.cancel();older=emptyList();next=0;total=-1;more()}


 if (period == "History" && recentOnly) Text("Last 24 hours", color = EventMuted, fontSize = 11.sp)
 val all = (LiveRepository.active + LiveRepository.events + older).distinctBy { it.id }
 val filters = listOf("All", "Firing", "Pending", "Resolved", "Notices", "Events")
 val activeIds = LiveRepository.active.map { it.id }.toSet()
 val scopedEvents = all.filter { event ->
  val inWindow = !recentOnly || runCatching {
   java.time.Instant.parse(event.resolvedAt.ifBlank { event.time }).isAfter(java.time.Instant.now().minusSeconds(86400))
  }.getOrDefault(false)
  inWindow && (period != "History" || event.id !in activeIds) &&
   (query.isBlank() || event.title.contains(query, true) || event.detail.contains(query, true) || event.source.contains(query, true)) &&
   (source == "All" || event.source == source) && (showTests || !(event.kind == "Test" || event.source == "Test" || event.title == "Test"))
 }
 val events = scopedEvents.filter { event ->
  val tag = eventTag(event)
  val matchesKind = when (kindFilter) {
   "Notices" -> tag == "NOTICE"
   "Events" -> tag == "EVENT"
   "All" -> true
   else -> tag.equals(kindFilter, ignoreCase = true)
  }
  matchesKind
 }
 InboxFilters(filters, kindFilter, events = scopedEvents, onSelect = { kindFilter = it })
 if(events.isEmpty())DeskEmpty(if(query.isNotBlank()||source!="All"||kindFilter!="All")"No matching records"else if(period=="Active")"No active incidents"else"No activity received",when{query.isNotBlank()||source!="All"->"Try another source or search.";!LiveRepository.state.startsWith("Live")->"Connection unavailable · showing last known state.";LiveRepository.signals.values.any{!it}->"Some sources are unavailable. Check source delivery below.";period=="Active"->"Connected sources report no active incidents.";else->"Received notifications will appear here."})
 if (events.isNotEmpty()) {
  val groups = events.groupBy(::groupingKey).values
   .sortedByDescending { it.first().resolvedAt.ifBlank { it.first().time } }
  val groupModifier = Modifier.fillMaxWidth()
   .clip(RoundedCornerShape(24.dp)).background(DeskColors.surface).padding(horizontal = 14.dp, vertical = 7.dp)
  Column(groupModifier) {
   groups.forEachIndexed { index, group ->
    if (index > 0) HorizontalDivider(color = DeskColors.raised)
    NotificationRow(group.first(), group.size) { open(group.first()) }
   }
  }
  if (events.any { eventTag(it) == "EVENT" }) Text(
   "Kubernetes event counts describe recorded observations.", color = EventMuted, fontSize = 12.sp
  )
 }
 DeskDisclosure("Search and sources") {
  DeskSearch(query, { query = it }, "Search events")
  DeskSegments(listOf("All") + (all.map { it.source } + LiveRepository.deliveries.map { it.name })
   .filter { showTests || it != "Test" }.distinct().sorted(), source, { source = it })
 }
 if(total<0||next<total||historyError)DeskAction(if(loading)"Loading…"else if(historyError)"Retry history"else"Load history",enabled=!loading){more()}
 DeskDisclosure("Source delivery"){
  LiveRepository.signals.forEach{(name,available)->Row(Modifier.fillMaxWidth().padding(vertical=6.dp),horizontalArrangement=Arrangement.SpaceBetween){Text(name,color=EventPaper,fontSize=12.sp);Text(if(available)"Collection available"else"Collection unavailable",color=if(available)DeskColors.green else EventWarm,fontSize=11.sp)}}
  LiveRepository.deliveries.forEach{delivery->Row(Modifier.fillMaxWidth().padding(vertical=6.dp).clickable{source=delivery.name;period="History"},horizontalArrangement=Arrangement.SpaceBetween){Text("${delivery.name} · ${delivery.count}",color=EventPaper,fontSize=12.sp);Text("Last received · ${localTime(delivery.lastReceived)}",color=EventMuted,fontSize=11.sp)}}
  if(LiveRepository.deliveryError){Text("Source history unavailable",color=EventWarm,fontSize=12.sp);DeskAction("Retry source history"){scope.launch{Pairing.read(context)?.let{LiveRepository.loadDeliveries(it,true)}}}}

  Text("Collection health and webhook delivery are measured separately.",color=EventMuted,fontSize=11.sp)
 }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun InboxFilters(filters: List<String>, selected: String, events: List<LabEvent>, onSelect: (String) -> Unit) {
 FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
  filters.forEach { filter ->
   val count = if (filter == "Firing" || filter == "Pending") events.count { it.state == filter } else 0
   val active = selected == filter
   Text(
    if (count > 0) "$filter $count" else filter,
    modifier = Modifier.clip(CircleShape)
     .background(if (active) MaterialTheme.colorScheme.secondaryContainer else DeskColors.raised)
     .clickable { onSelect(filter) }.padding(horizontal = 12.dp, vertical = 9.dp),
    color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else EventPaper,
    fontSize = 12.sp, fontWeight = FontWeight.SemiBold
   )
  }
 }
}

@Composable private fun NotificationRow(event: LabEvent, count: Int, click: () -> Unit) {
 val tag = eventTag(event)
 val tint = when (tag) {
  "FIRING" -> if (event.kind.equals("critical", true)) DeskColors.critical else EventWarm
  "NOTICE" -> DeskColors.blue
  else -> EventMuted
 }
 val target = listOf(event.namespace, event.pod.ifBlank { event.resource })
  .filter(String::isNotBlank).distinct().joinToString("/").ifBlank { event.node }
 val subtitle = listOf(event.source, target, if (count > 1) "$count records" else "")
  .filter(String::isNotBlank).joinToString(" · ")
 Row(
  Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = click).padding(vertical = 10.dp),
  verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
 ) {
  Column(Modifier.weight(1f)) {
   Text(incidentTitle(event), color = EventPaper, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
   Text(subtitle, color = EventMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
  }
  Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
   val shape = RoundedCornerShape(6.dp)
   Text(tag, Modifier.border(1.dp, tint, shape).padding(horizontal = 7.dp, vertical = 3.dp),
    color = tint, fontSize = 10.sp, letterSpacing = .4.sp, fontWeight = FontWeight.Bold)
   Text(inboxTime(event.resolvedAt.ifBlank { event.received.ifBlank { event.time } }), color = EventMuted, fontSize = 12.sp)
  }
 }
}

/** The Argo CD application an incident belongs to: named by the incident itself, or the longest name its pod starts with. */
internal fun appFor(event: LabEvent, apps: List<ServiceState>): ServiceState? =
 if (event.id.startsWith("app:")) apps.firstOrNull { it.name == event.id.removePrefix("app:") }
 else if (event.pod.isBlank()) null
 else apps.filter { it.namespace == event.namespace && event.pod.startsWith(it.name) }.maxByOrNull { it.name.length }

/** Minutes from the application's last sync to the incident, when the sync came first and within two hours. */
internal fun minutesAfterSync(event: LabEvent, app: ServiceState?): Long? = runCatching {
 java.time.Duration.between(Instant.parse(app!!.lastSync), Instant.parse(event.time)).toMinutes()
}.getOrNull()?.takeIf { it in 0..120 && !Instant.parse(app!!.lastSync).isAfter(Instant.parse(event.time)) }

private fun eventMessage(event: LabEvent): String {
 val data = runCatching { JSONObject(event.detail) }.getOrNull()
 val text = if (data == null) cleanEventMessage(event.detail) else listOf("message", "description", "msg").map { data.optString(it) }.firstOrNull(String::isNotBlank).orEmpty()
 return text.takeIf { it != event.title }.orEmpty()
}

/** Title bar for an incident: what it is, how bad, and since when. */
@Composable internal fun IncidentHeader(event: LabEvent, wide: Boolean, back: () -> Unit, trailing: @Composable () -> Unit) {
 val firing = event.state == "Firing"
 val critical = event.kind.equals("critical", true)
 val state = eventTag(event)
 val label = if (firing) "${event.kind.ifBlank { "warning" }.uppercase()} · $state" else state
 val ink = if (!firing) EventMuted else if (critical) Glance.critText else Glance.warnText
 val pill: @Composable () -> Unit = {
  Text(label, Modifier.clip(RoundedCornerShape(6.dp)).background(if (!firing) DeskColors.raised else if (critical) Glance.critSurface else Glance.warnSurface)
   .padding(horizontal = 8.dp, vertical = 4.dp), color = ink, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
 }
 val since: @Composable () -> Unit = {
  if (event.time.isNotBlank()) Text((if (firing) "since " else "") + inboxTime(event.resolvedAt.ifBlank { event.time }), color = EventMuted, fontSize = 14.sp, maxLines = 1)
 }
 Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
   Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(DeskColors.surface).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Back", onClick = back),
    contentAlignment = Alignment.Center) { LabGlyph("Back", Glance.unknown, 20.dp) }
   Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
   if (firing) SeverityDot(critical)
   Text(glanceTitle(event), Modifier.weight(1f, fill = false), color = EventPaper, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold,
    maxLines = if (wide) 1 else 2, overflow = TextOverflow.Ellipsis)
   if (wide) pill()
   }
   if (wide) since()
   trailing()
  }
  if (!wide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { pill(); since() }
 }
}

@Composable internal fun IncidentDetail(event: LabEvent, open: (String) -> Unit) {
 val app = appFor(event, LiveRepository.services)
 val related = LiveRepository.events.filter { it.id != event.id && it.source == event.source }.take(8)
 val context = LocalContext.current
 var changes by remember(event.id, event.time) { mutableStateOf<ChangeReport?>(null) }
 LaunchedEffect(event.id, event.time) {
  val start = runCatching { Instant.parse(event.time) }.getOrNull() ?: return@LaunchedEffect
  fun encoded(value: Instant) = java.net.URLEncoder.encode(value.toString(), "UTF-8")
  // Without an answer the card falls back to the last Argo CD sync, which every snapshot carries.
  changes = try { fetchChanges(context, "?since=${encoded(start.minus(leadUpWindow))}&until=${encoded(start)}") } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
 }
 IncidentContent(event, app, related, wideWindow(), open, changes) { IncidentActions(event, app, open) }
}

/** Landscape keeps the actions beside the evidence; portrait puts them straight under the facts. */
@Composable internal fun IncidentContent(event: LabEvent, app: ServiceState?, related: List<LabEvent>, wide: Boolean, open: (String) -> Unit, changes: ChangeReport? = null, actions: @Composable () -> Unit) {
 val lead = changes?.let { leadUp(event, app?.name, it.changes) }
 @Composable fun before() {
  if (changes == null || lead == null) SyncBefore(event, app, open)
  else LeadUpCard(lead, Instant.parse(event.time), changes.partial, { open("app:$it") }) { open("changes") }
 }
 val gap = Arrangement.spacedBy(12.dp)
 @Composable fun suggestion() {
  val synced = lead?.near?.any { it.kind != "restart" && app != null && it.app == app.name } ?: (minutesAfterSync(event, app) != null)
  val text = event.nextStep.ifBlank {
   if (event.state == "Firing" && synced) "This started soon after a change here. Check the logs; if it keeps failing, revert it in Git." else ""
  }
  if (text.isNotBlank()) Text(text, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1A1631)).padding(horizontal = 14.dp, vertical = 12.dp),
   color = Color(0xFFDCD6FF), fontSize = 14.sp, lineHeight = 20.sp)
 }
 if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
  Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 14.dp), verticalArrangement = gap) {
   IncidentFacts(event); before(); IncidentEvidence(event, related)
  }
  Column(Modifier.width(256.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
   suggestion(); actions(); IncidentLinks(event, app, open)
  }
 } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 14.dp), verticalArrangement = gap) {
  IncidentFacts(event); before(); suggestion()
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { actions(); IncidentLinks(event, app, open) }
  IncidentEvidence(event, related)
 }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun IncidentFacts(event: LabEvent) {
 val workload = listOf(event.namespace, event.pod).filter(String::isNotBlank).joinToString("/").ifBlank { event.resource }
 val message = eventMessage(event)
 Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface).padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
  if (message.isNotBlank()) Text(message, color = EventPaper, fontSize = 15.sp, lineHeight = 21.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
  FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
   @Composable fun fact(label: String, value: String, mono: Boolean = false) {
    if (value.isNotBlank()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
     SectionLabel(label)
     Text(value, color = EventPaper, fontSize = if (mono) 13.sp else 15.sp, lineHeight = 20.sp, fontFamily = if (mono) GeistMono else Geist, fontWeight = FontWeight.Medium)
    }
   }
   event.throttledPeriodsPercent?.let { fact("Periods throttled", String.format(java.util.Locale.US, "%.1f%%", it)) }
   fact("CPU limit", event.cpuLimit)
   fact("Where", workload, mono = true)
   fact("Node", event.node)
   fact("Source", event.source)
   if (event.state == "Resolved") fact("Resolved", inboxTime(event.resolvedAt.ifBlank { event.lastSeen }))
   else if (event.lastSeen.isNotBlank()) fact("Last confirmed", inboxTime(event.lastSeen))
  }
 }
}

@Composable private fun SyncBefore(event: LabEvent, app: ServiceState?, open: (String) -> Unit) {
 val after = minutesAfterSync(event, app) ?: return
 if (app == null) return
 Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface)
  .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open application") { open("app:${app.name}") }.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
  SectionLabel("What changed before this")
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
   Text(if (after == 0L) "just before" else "$after min before", color = EventMuted, fontSize = 14.sp)
   Text("Argo CD synced ${app.name}", Modifier.weight(1f), color = EventPaper, fontSize = 14.sp)
  }
 }
}

/** Where to look next. */
@Composable private fun IncidentLinks(event: LabEvent, app: ServiceState?, open: (String) -> Unit) {
 val full = Modifier.fillMaxWidth()
 if (event.state != "Firing" && event.pod.isNotBlank() && event.namespace.isNotBlank()) DeskAction("Inspect workload", modifier = full) { open("pod:${event.namespace}/${event.pod}@${event.node}") }
 val application = app ?: sourceApp(event.source)
 if (application != null) DeskAction("Application · ${application.name}", modifier = full) { open("app:${application.name}") }
 if (event.node.isNotBlank()) DeskAction("Node · ${event.node}", modifier = full) { open("node:${event.node}") }
}

@Composable private fun IncidentEvidence(event: LabEvent, related: List<LabEvent>) {
 val data = remember(event.detail) { runCatching { JSONObject(event.detail) }.getOrNull() }
 val historyKind = when {
  event.title.contains("throttl", true) -> "throttling"
  event.title.contains("OOMKilled", true) || event.labels["reason"] == "OOMKilled" -> "container-memory"
  else -> null
 }
 if (historyKind != null && event.namespace.isNotBlank() && event.pod.isNotBlank() && event.container.isNotBlank()) {
  fun encoded(value: String) = java.net.URLEncoder.encode(value, "UTF-8")
  MetricHistoryPanel("kind=$historyKind&namespace=${encoded(event.namespace)}&pod=${encoded(event.pod)}&container=${encoded(event.container)}")
 }
 Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
  SectionLabel("Timeline")
  listOf((if (event.domainState()) "Started" else "Observed") to event.time, "Received" to event.received, "Last confirmed" to event.lastSeen, "Resolved" to event.resolvedAt)
   .filter { it.second.isNotBlank() }.distinctBy { it.second }.forEach { (label, time) ->
    Row(Modifier.fillMaxWidth().heightIn(min = 26.dp), verticalAlignment = Alignment.CenterVertically) {
     Text(label, Modifier.weight(1f), color = EventPaper, fontSize = 14.sp)
     Text(inboxTime(time), color = EventMuted, fontSize = 13.sp)
    }
   }
  if (event.evidence.isNotBlank()) Text(event.evidence, color = EventMuted, fontSize = 13.sp, lineHeight = 18.sp)
 }
 val payload = listOf("movie", "series", "episode", "release", "monitor", "heartbeat").mapNotNull { key ->
  data?.optJSONObject(key)?.let { item ->
   item.keys().asSequence().mapNotNull { field -> item.opt(field)?.takeIf { it is String || it is Number || it is Boolean }?.let { "$field · $it" } }.take(6).joinToString(" · ")
  }?.takeIf(String::isNotBlank)
 }
 if (payload.isNotEmpty()) DeskDisclosure("Reported details") { payload.forEach { Text(it, color = EventMuted, fontSize = 13.sp, lineHeight = 18.sp) } }
 if (historyKind == "throttling") DeskDisclosure("About throttling") { Text("A container can reach its CPU quota without high node CPU usage. The reported percentage counts throttled scheduling periods, not node CPU utilization.", color = EventMuted, fontSize = 13.sp, lineHeight = 18.sp) }
 DeskDisclosure("Technical details") {
  DetailTable("Reference", listOf("Field", "Value"), listOf(180, 560), listOf(listOf("Event ID", event.id), listOf("Resource", event.resource), listOf("Container", event.container), listOf("Original title", event.title), listOf("Original message", cleanEventMessage(event.detail))).filter { it[1].isNotBlank() } + event.labels.map { listOf(it.key, it.value) })
 }
 if (related.isNotEmpty()) DeskDisclosure("Related activity · ${related.size}") { related.forEach { Text("${localTime(it.time)} · ${incidentTitle(it)}", color = EventMuted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)) } }
}

private fun LabEvent.domainState() = state in listOf("Firing", "Pending", "Unknown", "Resolved")

private fun inboxTime(value: String): String = runCatching {
 val zone = ZoneId.systemDefault()
 val dateTime = Instant.parse(value).atZone(zone)
 val pattern = if (dateTime.toLocalDate() == LocalDate.now(zone)) "HH:mm" else "dd MMM · HH:mm"
 dateTime.format(DateTimeFormatter.ofPattern(pattern))
}.getOrDefault("—")

private fun cleanEventMessage(message:String)=message.replace(Regex("(?i)Response body:\\s*$"),"").trim()

@Composable internal fun EventRoute(id:String,fallback:LabEvent?,resolved:(LabEvent)->Unit={},open:(String)->Unit){
 val context=LocalContext.current
 val current=(LiveRepository.active+LiveRepository.events).find{it.id==id}?:fallback?.takeIf{it.id==id}
 var retained by remember(id){mutableStateOf<LabEvent?>(null)};var failed by remember(id){mutableStateOf(false)};var retry by remember{mutableIntStateOf(0)}
 LaunchedEffect(id,retry){if(current==null){failed=false;try{val pair=Pairing.read(context)?:error("Not paired");retained=withContext(Dispatchers.IO){LiveRepository.event(JSONObject(LiveRepository.request(pair,"/v1/events/item?id="+java.net.URLEncoder.encode(id,"UTF-8"))))}}catch(e:CancellationException){throw e}catch(_:Exception){failed=true}}}
 val event=current?:retained
 LaunchedEffect(event){event?.let(resolved)}
 if(event!=null){IncidentDetail(event,open)}else if(failed){DeskEmpty("Record unavailable","It may have expired, or the backend is unreachable.");DeskAction("Retry"){retry++}}else Text("Loading incident…",color=DeskColors.muted)
}
