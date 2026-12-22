package dev.olympus.desk

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import org.json.JSONObject

@Composable internal fun CompanionPanel(title:String,content:@Composable ColumnScope.()->Unit){
 Column(Modifier.fillMaxWidth().padding(vertical=4.dp).clip(RoundedCornerShape(14.dp)).background(DeskColors.surface).padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
  if (title.isNotEmpty()) SectionLabel(title)
  content()
 }
}

/** Up to 200 recent lines from one container of a pod, read-only. */
@Composable internal fun PodLogs(namespace: String, pod: String, startWithPrevious: Boolean = false, initialContainer: String = "") {
 val context = LocalContext.current
 var containers by remember(namespace, pod) { mutableStateOf<List<String>?>(null) }
 var container by androidx.compose.runtime.saveable.rememberSaveable(namespace, pod, initialContainer) { mutableStateOf(initialContainer) }
 var previous by androidx.compose.runtime.saveable.rememberSaveable(namespace, pod) { mutableStateOf(startWithPrevious) }
 var refresh by remember { mutableIntStateOf(0) }
 var log by remember(namespace, pod) { mutableStateOf<String?>(null) }
 var failed by remember(namespace, pod) { mutableStateOf(false) }
 var collected by remember { mutableStateOf("") }
 fun encoded(value: String) = java.net.URLEncoder.encode(value, "UTF-8")
 LaunchedEffect(namespace, pod, container, previous, refresh) {
  log = null; failed = false
  try {
   val pair = Pairing.read(context) ?: error("Not paired")
   val identity = "namespace=${encoded(namespace)}&pod=${encoded(pod)}"
   suspend fun fetch(path: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { JSONObject(LiveRepository.request(pair, path)) }
   if (containers == null) {
    val data = fetch("/v1/workload?$identity")
    containers = listOf("containers", "initContainers").flatMap { key -> data.optJSONArray(key).let { list -> List(list?.length() ?: 0) { list!!.getJSONObject(it).optString("Name") } } }
   }
   if (container.isBlank()) { container = containers.orEmpty().firstOrNull() ?: error("No containers"); return@LaunchedEffect }
   val result = fetch("/v1/workload/logs?$identity&container=${encoded(container)}&previous=$previous")
   collected = result.optString("collectedAt"); log = result.optString("text")
  } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { failed = true }
 }
 PodLogsContent(containers.orEmpty(), container, previous, log, failed, collected, { container = it }, { previous = it }) { refresh++ }
}

@Composable internal fun PodLogsContent(containers: List<String>, container: String, previous: Boolean, log: String?, failed: Boolean, collected: String, chooseContainer: (String) -> Unit, choosePrevious: (Boolean) -> Unit, refresh: () -> Unit) {
 Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
  if (containers.size > 1) DeskSegments(containers, container, chooseContainer)
  DeskSegments(listOf("Current", "Previous"), if (previous) "Previous" else "Current", { choosePrevious(it == "Previous") }, refresh)
  when {
   failed -> DeskEmpty("Logs unavailable", if (previous) "There may be no previous container, or the pod is gone." else "The container may not have started, or the pod is gone.")
   log == null -> Text("Loading logs…", color = DeskColors.muted, fontSize = 13.sp)
   log.isBlank() -> DeskEmpty("No log lines in the last hour")
   else -> {
    androidx.compose.foundation.text.selection.SelectionContainer {
     Text(log, Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), color = Glance.unknown, fontSize = 12.sp, lineHeight = 18.sp, fontFamily = GeistMono)
    }
    Text("Up to 200 lines · ${localTime(collected)} · read-only", color = DeskColors.muted, fontSize = 12.sp)
   }
  }
 }
}

/** On-demand bounded inspection; pod environment and secrets are never requested. */
@Composable internal fun WorkloadScreen(target:String,open:(String)->Unit){
 // "#logs" and "#previous" open the logs straight away, the latter from the container that last crashed.
 val route=target.substringBefore('#');val aim=target.substringAfter('#',"")
 val context=LocalContext.current
 val namespace=route.substringBefore('@').substringBefore('/')
 val name=route.substringBefore('@').substringAfter('/')
 var data by remember(route){mutableStateOf<JSONObject?>(null)}
 var failed by remember(route){mutableStateOf(false)}
 var refresh by remember{mutableIntStateOf(0)}
 var section by androidx.compose.runtime.saveable.rememberSaveable(route){mutableStateOf(if(aim.isBlank())"Containers" else "Logs")}
 var container by androidx.compose.runtime.saveable.rememberSaveable(route){mutableStateOf("")}
 var log by remember(route){mutableStateOf<String?>(null)}
 var collected by remember{mutableStateOf("")}
 fun encoded(v:String)=java.net.URLEncoder.encode(v,"UTF-8")
 val identity="namespace=${encoded(namespace)}&pod=${encoded(name)}"
 LaunchedEffect(route,refresh){data=null;failed=false;try{val pair=Pairing.read(context)?:error("Not paired");data=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){JSONObject(LiveRepository.request(pair,"/v1/workload?$identity"))};if(container.isBlank())container=data?.optJSONArray("containers")?.optJSONObject(0)?.optString("Name").orEmpty()}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){failed=true}}
 val node=data?.optString("node").orEmpty().ifBlank{route.substringAfter('@',"")}
 Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
  StatusPill(data?.optString("phase")?:if(failed)"Unavailable"else"Loading",if(data?.optString("phase")=="Running")DeskColors.green else DeskColors.apricot)
  Text(namespace,color=DeskColors.muted,fontSize=12.sp,modifier=Modifier.weight(1f))
  if(node.isNotBlank())DeskAction(node){open("node:$node")}
 }
 DeskSegments(listOf("Containers","Logs","Events"),section,{section=it}){refresh++}
 val containers=listOf("containers","initContainers").flatMap{key->val list=data?.optJSONArray(key);(0 until (list?.length()?:0)).map{list!!.getJSONObject(it)}}
 when(section){
  "Containers"->{
   if(failed){DeskEmpty("Workload unavailable","The pod may have moved or terminated.");DeskAction("Retry"){refresh++}}
   containers.forEach{item->
    val statuses=listOf("statuses","initStatuses").flatMap{key->val list=data?.optJSONArray(key);(0 until (list?.length()?:0)).map{list!!.getJSONObject(it)}}
    val status=statuses.find{it.optString("Name")==item.optString("Name")}
    CompanionPanel(item.optString("Name")){
     Text(item.optString("Image"),color=DeskColors.muted,fontSize=12.sp)
     Text("${if(status?.optBoolean("Ready")==true)"Ready"else"Not ready"} · ${status?.optInt("RestartCount")?:0} restarts",color=DeskColors.text,fontSize=13.sp)
     status?.optJSONObject("State")?.keys()?.asSequence()?.forEach{key->val state=status.optJSONObject("State")?.optJSONObject(key);Text(key.replaceFirstChar{it.uppercase()}+state?.optString("reason").orEmpty().let{if(it.isBlank())""else" · $it"},color=DeskColors.muted,fontSize=12.sp)}
     DeskAction("View logs"){container=item.optString("Name");section="Logs"}
    }
   }
  }
  "Logs"->{
   PodLogs(namespace,name,startWithPrevious=aim=="previous",initialContainer=container)
  }
  else->{val related=(LiveRepository.active+LiveRepository.events).distinctBy{it.id}.filter{it.namespace==namespace&&it.pod==name};if(related.isEmpty())DeskEmpty("No related activity");related.forEach{event->EventRow(event){open("event:${event.id}")}}}
 }
}

@Composable internal fun MonitorDetailScreen(id:String,open:(String)->Unit){
 val monitor=LiveRepository.monitors.find{it.id==id}
 if(monitor==null){Text("Monitor unavailable",color=DeskColors.muted);return}
 Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
  StatusPill(monitor.status,if(monitor.status=="Up")DeskColors.green else DeskColors.apricot)
  Text(monitor.responseMs?.let{"${it.toInt()} ms"}?:"Latency unavailable",color=DeskColors.text,fontSize=18.sp)
  Text("${monitor.type.uppercase()} · Uptime Kuma",color=DeskColors.muted,fontSize=11.sp,modifier=Modifier.weight(1f))
  if(!LiveRepository.state.startsWith("Live"))Text("Last known",color=DeskColors.apricot,fontSize=11.sp)
 }
 MetricHistoryPanel("kind=monitor&id="+java.net.URLEncoder.encode(id,"UTF-8"))
 val related=(LiveRepository.active+LiveRepository.events).distinctBy{it.id}.filter{it.source.contains("Kuma",true)&&(it.title.contains(monitor.name,true)||it.detail.contains(monitor.name,true))}
 CompanionPanel("Related notifications"){
  if(related.isEmpty())Text("No matching notifications received",color=DeskColors.muted,fontSize=13.sp)
  related.take(12).forEach{event->EventRow(event){open("event:${event.id}")}}
 }
}

@Composable internal fun IntegrationDetailScreen(name:String,open:(String)->Unit){
 val context = LocalContext.current
 val integration=LiveRepository.integrations.find{it.name==name}
 val app=LiveRepository.services.find{it.name==name}
 val displayName = name.replaceFirstChar { it.titlecase() }
 val ageSeconds = integration?.time?.let { stamp ->
  runCatching { java.time.Duration.between(java.time.Instant.parse(stamp), java.time.Instant.now()).seconds.coerceAtLeast(0) }.getOrNull()
 }
 val live = LiveRepository.state.startsWith("Live")
 val reachable = live && integration?.error == ""
 val status = when {
  integration == null -> "Integration unavailable"
  !live -> "Cached"
  integration.error.isNotBlank() -> "Some fields unavailable"
  else -> "Reachable"
 }
 val age = when {
  ageSeconds == null -> null
  ageSeconds >= 300 -> "Stale · ${ageSeconds / 60} min old"
  ageSeconds >= 60 -> "Updated ${ageSeconds / 60} min ago"
  else -> "Updated ${ageSeconds} s ago"
 }
 Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
  IntegrationPill(status, if (reachable) Verdict.Calm else Verdict.Unknown)
  if (age != null) IntegrationPill(age)
 }
 val counters = integration?.let { service ->
  if (service.kind !in listOf("sonarr", "radarr")) service.fields.toList()
  else {
   val total = service.fields["Queued"]
   val downloading = service.queue?.takeIf { it.size.toFloat() == total }
    ?.count { it.status.equals("downloading", ignoreCase = true) }?.toFloat()
   listOf("Queue" to total, "Downloading" to downloading,
    "Health" to service.fields["Health issues"], "Missing" to service.fields["Wanted"])
  }
 }.orEmpty()
 val columns = if (wideWindow()) 4 else 2
 counters.chunked(columns).forEach { fields ->
  val showHealthNote = fields.any { (label, value) -> label == "Health" && (value ?: 0f) > 0 }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
   fields.forEach { (label, value) ->
    Box(Modifier.weight(1f)) {
     CompanionPanel(label) {
      val warn = label == "Health" && (value ?: 0f) > 0
      Text(value?.toInt()?.toString() ?: "—", color = if (warn) DeskColors.apricot else DeskColors.text, fontSize = 34.sp, fontWeight = FontWeight.Bold)
      if (showHealthNote) {
       Text(if (warn) { if (value == 1f) "issue" else "issues" } else " ",
        color = DeskColors.muted, fontSize = 12.sp)
      }
     }
    }
   }
   if (fields.size < columns) Spacer(Modifier.weight((columns - fields.size).toFloat()))
  }
 }
 if (integration?.kind in listOf("sonarr", "radarr")) CompanionPanel("Queue") {
  val queue = integration?.queue
  when {
   queue == null -> Text("Queue details unavailable", color = DeskColors.muted)
   queue.isEmpty() -> Text("No queued items returned", color = DeskColors.muted)
   else -> queue.forEachIndexed { index, item ->
    if (index > 0) HorizontalDivider(color = DeskColors.raised)
    Text(item.title.ifBlank { "Untitled queue item" }, color = DeskColors.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Text(listOfNotNull(item.status.takeIf(String::isNotBlank), item.progress?.let { "${it.toInt()}%" }).joinToString(" · "),
     color = DeskColors.muted, fontSize = 12.sp)
   }
  }
 }
 CompanionPanel("Health messages") {
  val health = integration?.health
  when {
   health == null -> Text("Health check unavailable", color = DeskColors.muted, fontSize = 13.sp)
   health.isEmpty() -> Text("No health messages reported", color = DeskColors.muted, fontSize = 13.sp)
   else -> health.forEach { check ->
    val contextLabel = listOf(check.type, check.source).filter(String::isNotBlank).joinToString(" · ")
    if (contextLabel.isNotBlank()) Text(contextLabel, color = DeskColors.apricot, fontSize = 11.sp)
    Text(check.message, color = DeskColors.text, fontSize = 13.sp)
    if (check.wikiUrl.startsWith("https://")) DeskAction("Health documentation") {
     runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(check.wikiUrl))) }
    }
   }
  }
 }
 val related=(LiveRepository.active+LiveRepository.events).distinctBy{it.id}.filter{it.source.replace(" ","").equals(name.replace("-",""),true)||it.source.equals(name,true)}
 if (integration?.kind in listOf("sonarr", "radarr")) Text("Only fields $displayName provides are shown.", color = DeskColors.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
 if (app?.url?.startsWith("https://") == true) {
  FilledTonalButton(
   onClick = {
    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(app.url))) }
   },
   modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
  ) { Text("Open $displayName  ↗", fontWeight = FontWeight.Bold) }
 }
 DeskDisclosure("Related app information") {
  if (app != null) DeskAction("Inspect application resources") { open("app:${app.name}") }
  CompanionPanel("App notifications") {
   if (related.isEmpty()) Text("No notifications received from this app", color = DeskColors.muted, fontSize = 13.sp)
   related.take(12).forEach { event -> EventRow(event) { open("event:${event.id}") } }
  }
 }
}

@Composable
private fun IntegrationPill(label: String, verdict: Verdict? = null) {
 Row(
  Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(16.dp)).background(DeskColors.raised).padding(horizontal = 12.dp),
  verticalAlignment = Alignment.CenterVertically,
  horizontalArrangement = Arrangement.spacedBy(6.dp)
 ) {
  if (verdict != null) VerdictMark(verdict)
  Text(label, color = DeskColors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
 }
}