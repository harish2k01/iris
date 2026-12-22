package dev.olympus.desk

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DetailPaper: Color @Composable get() = DeskColors.text
private val DetailMuted: Color @Composable get() = DeskColors.muted
private val DetailCard: Color @Composable get() = DeskColors.surface
internal fun localTime(value:String):String=try{DateTimeFormatter.ofPattern("dd MMM · HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.parse(value))}catch(_:Exception){"—"}
private fun amount(value:Double,resource:String):String=when(resource){"cpu"->String.format(java.util.Locale.US,"%.0fm",value*1000);"memory","ephemeral-storage"->if(value>=1073741824)String.format(java.util.Locale.US,"%.2f GiB",value/1073741824)else String.format(java.util.Locale.US,"%.0f MiB",value/1048576);else->String.format(java.util.Locale.US,"%.0f",value)}
private fun percentage(row:JSONObject,key:String)=if(row.isNull(key))""else" (${row.optDouble(key).toInt()}%)"
private fun JSONArray?.objects()=(0 until (this?.length()?:0)).map{this!!.getJSONObject(it)}

@Composable internal fun DetailTable(title:String,headers:List<String>,widths:List<Int>,rows:List<List<String>>){
 Text(title,color=DetailPaper,fontSize=15.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=8.dp,bottom=6.dp))
 if(rows.isEmpty()){Text("None",color=DetailMuted,fontSize=12.sp);return}
 BoxWithConstraints(Modifier.fillMaxWidth()){
 val widthFactor=((maxWidth.value-16)/widths.sum()).coerceAtLeast(1f)
 Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp,DeskColors.raised,RoundedCornerShape(16.dp)).horizontalScroll(rememberScrollState())){
  Row(Modifier.background(DeskColors.raised).padding(horizontal=8.dp)){
   headers.forEachIndexed{i,label->Text(label,color=DetailMuted,fontSize=11.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.width((widths[i]*widthFactor).dp).padding(horizontal=8.dp,vertical=6.dp))}
  }
  rows.forEachIndexed{index,row->
   Row(Modifier.background(if(index%2==0)DetailCard else DeskColors.raised.copy(alpha = .45f)).padding(horizontal=8.dp)){
    row.forEachIndexed{i,value->Text(value.ifBlank{"—"},color=when{title=="Conditions"&&i==1->if((row[0]=="Ready"&&value=="True")||(row[0]!="Ready"&&value=="False"))DeskColors.green else DeskColors.apricot;value in listOf("Ready","Healthy")->DeskColors.green;value in listOf("Warning","Not ready","Critical")->DeskColors.apricot;else->DetailPaper},fontSize=11.sp,lineHeight=15.sp,modifier=Modifier.width((widths[i]*widthFactor).dp).padding(horizontal=8.dp,vertical=6.dp))}
   }
   HorizontalDivider(color=DeskColors.raised,thickness=.5.dp)
  }
 }
 }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun NodeDetailScreen(name:String,open:(String)->Unit={}){
 val context=LocalContext.current
 val scope=rememberCoroutineScope()
 LaunchedEffect(name){Pairing.read(context)?.let{LiveRepository.loadNode(it,name)}}
 val metric=LiveRepository.nodes.find{it.name==name}
 var section by rememberSaveable(name){mutableStateOf("Overview")}
 @Composable fun sectionTabs() {
  CompactTabs(listOf("Overview","Workloads","Metrics","Events"),section,{section=it}){
   scope.launch{Pairing.read(context)?.let{LiveRepository.loadNode(it,name)}}
  }
 }
 sectionTabs()

 val details=LiveRepository.nodeDetails
 if (details == null) {
  Text(if (LiveRepository.nodeError) "Node details unavailable" else "Loading…",
   color = DetailMuted, modifier = Modifier.padding(20.dp))
  if (LiveRepository.nodeError) DeskAction("Retry") {
   scope.launch { Pairing.read(context)?.let { LiveRepository.loadNode(it, name) } }
  }
  return
 }
 val node=details.getJSONObject("node");val status=node.getJSONObject("Status");val spec=node.getJSONObject("Spec")
 when(section){
  "Overview"->{
   NodeOverview(details, metric, LiveRepository.state.startsWith("Live"), wideWindow(), { section = "Workloads" }) { namespace, pod -> open("pod:$namespace/$pod@$name") }
   val system = status.optJSONObject("NodeInfo") ?: JSONObject()
   DeskDisclosure("Advanced node details") {
    DeskDisclosure("Condition timestamps & messages"){
    DetailTable("Conditions",listOf("Type","Status","Last heartbeat","Last transition","Reason","Message"),listOf(170,75,165,165,230,330),status.optJSONArray("Conditions").objects().map{c->listOf(c.optString("type"),c.optString("status"),localTime(c.optString("lastHeartbeatTime")),localTime(c.optString("lastTransitionTime")),c.optString("reason"),c.optString("message"))})
    }
    val capacity=status.optJSONObject("Capacity")?:JSONObject();val allocatable=status.optJSONObject("Allocatable")?:JSONObject()
    DetailTable("Capacity & allocatable",listOf("Resource","Capacity","Allocatable"),listOf(185,210,210),capacity.keys().asSequence().sorted().map{key->listOf(key,capacity.optString(key),allocatable.optString(key))}.toList())
    Text("Requests and limits use allocatable resources. Limits can exceed 100%.", color = DetailMuted, fontSize = 12.sp)
    DetailTable("Allocated resources",listOf("Resource","Requests","Limits"),listOf(185,210,210),details.optJSONArray("allocations").objects().sortedBy{it.optString("resource")}.filter{it.optString("resource")!="pods"}.map{row->val key=row.optString("resource");listOf(key,amount(row.optDouble("requests"),key)+percentage(row,"requestPercent"),amount(row.optDouble("limits"),key)+percentage(row,"limitPercent"))})
    DetailTable("Addresses",listOf("Type","Address"),listOf(180,350),status.optJSONArray("Addresses").objects().map{listOf(it.optString("type"),it.optString("address"))})
    val names=linkedMapOf("osImage" to "OS image","kernelVersion" to "Kernel","operatingSystem" to "Operating system","architecture" to "Architecture","containerRuntimeVersion" to "Container runtime","kubeletVersion" to "Kubelet","kubeProxyVersion" to "Kube proxy")
    DetailTable("System",listOf("Field","Value"),listOf(210,420),names.map{(key,label)->listOf(label,system.optString(key))}+listOf(listOf("Pod CIDR",spec.optString("PodCIDR")),listOf("Scheduling",if(spec.optBoolean("Unschedulable"))"Cordoned"else"Enabled")))
   DeskDisclosure("Labels, taints & identifiers"){val labels=node.getJSONObject("Metadata").optJSONObject("Labels")?:JSONObject();DetailTable("Labels",listOf("Key","Value"),listOf(370,350),labels.keys().asSequence().sorted().map{listOf(it,labels.optString(it))}.toList());DetailTable("Taints",listOf("Key","Value","Effect"),listOf(290,200,200),spec.optJSONArray("Taints").objects().map{listOf(it.optString("key"),it.optString("value"),it.optString("effect"))});DetailTable("Identifiers",listOf("Field","Value"),listOf(180,450),listOf("machineID","systemUUID","bootID").map{listOf(it,system.optString(it))})}
   }
  }
  "Workloads"->{
   details.optJSONArray("workloads").objects().sortedBy{it.optString("name")}.forEach{pod->
    Row(Modifier.fillMaxWidth().clickable{open("pod:${pod.optString("namespace")}/${pod.optString("name")}@$name")}.padding(vertical=9.dp),horizontalArrangement=Arrangement.SpaceBetween){
     Column(Modifier.weight(1f)){Text(pod.optString("name"),color=DetailPaper,fontSize=13.sp);Text(pod.optString("namespace"),color=DetailMuted,fontSize=11.sp)}
     Text("${pod.optInt("ready")}/${pod.optInt("containers")} ready · ${pod.optInt("restarts")} restarts",color=DetailMuted,fontSize=11.sp)
    };HorizontalDivider(color=DeskColors.raised)
   }
   DeskDisclosure("Requests, limits & allocations"){

   DetailTable("Non-terminated pods",listOf("Namespace","Pod","Ready","CPU requests","CPU limits","Memory requests","Memory limits","Restarts","Age"),listOf(125,330,70,125,125,145,145,85,90),details.optJSONArray("workloads").objects().sortedWith(compareBy({it.optString("namespace")},{it.optString("name")})).map{p->val req=p.optJSONObject("requests")?:JSONObject();val lim=p.optJSONObject("limits")?:JSONObject();val age=try{val hours=java.time.Duration.between(Instant.parse(p.getString("createdAt")),Instant.now()).toHours();if(hours>=24)"${hours/24}d ${hours%24}h"else"${hours}h"}catch(_:Exception){"—"};listOf(p.optString("namespace"),p.optString("name"),"${p.optInt("ready")}/${p.optInt("containers")}",amount(req.optDouble("cpu",0.0),"cpu"),amount(lim.optDouble("cpu",0.0),"cpu"),amount(req.optDouble("memory",0.0),"memory"),amount(lim.optDouble("memory",0.0),"memory"),p.optInt("restarts").toString(),age)})
  }
   }
  "Metrics"->{
   val values=details.optJSONArray("cpuHistory")?.optJSONObject(0)?.optJSONArray("Values")
   Text("CPU · 15 minutes",color=DetailMuted,fontSize=12.sp,modifier=Modifier.padding(top=18.dp,bottom=10.dp));Spark(values?.objectsFromPairs()?:emptyList(),DeskColors.blue,true)
   val stats=details.optJSONObject("stats")?:JSONObject();fun value(key:String)=if(stats.isNull(key))"Unavailable"else String.format(java.util.Locale.US,"%.2f",stats.optDouble(key))
   DetailTable("Storage & network",listOf("Metric","Value"),listOf(260,240),listOf(listOf("Filesystem used",value("diskUsedPercent")+" %"),listOf("Network receive",value("receiveMiBs")+" MiB/s"),listOf("Network transmit",value("transmitMiBs")+" MiB/s")))
  }
  "Events"->DetailTable("Node events",listOf("Type","Reason","Last seen","Count","Message"),listOf(90,210,165,70,500),details.optJSONArray("events").objects().map{e->listOf(e.optString("Type"),e.optString("Reason"),localTime(e.optString("LastTimestamp").ifEmpty{e.optString("EventTime")}),e.optInt("Count").toString(),e.optString("Message"))})
 }
}
private fun JSONArray.objectsFromPairs()=(0 until length()).mapNotNull{optJSONArray(it)?.optString(1)?.toFloatOrNull()}

private data class NodeCondition(val label: String, val health: DomainHealth)

/** Conditions in plain words: "No disk pressure" rather than "DiskPressure off". */
internal fun conditionLabel(type: String, state: String): Pair<String, DomainHealth> {
 val words = if (type == "PIDPressure") "PID pressure" else type.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase()
 return when {
  state != "True" && state != "False" -> "${words.replaceFirstChar { it.uppercase() }} unknown" to DomainHealth.Unknown
  type == "Ready" -> if (state == "True") "Ready" to DomainHealth.Healthy else "Not ready" to DomainHealth.Critical
  state == "False" -> "No $words" to DomainHealth.Healthy
  else -> words.replaceFirstChar { it.uppercase() } to DomainHealth.Warning
 }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun NodeOverview(details: JSONObject, metric: NodeMetric?, live: Boolean, wide: Boolean, allWorkloads: () -> Unit, openPod: (String, String) -> Unit) {
 val status = details.getJSONObject("node").getJSONObject("Status")
 val system = status.optJSONObject("NodeInfo") ?: JSONObject()
 val conditions = status.optJSONArray("Conditions").objects().map { conditionLabel(it.optString("type"), it.optString("status")) }
  .map { (label, health) -> NodeCondition(label, if (live) health else DomainHealth.Unknown) }.sortedBy { listOf(DomainHealth.Critical, DomainHealth.Warning, DomainHealth.Unknown, DomainHealth.Healthy).indexOf(it.health) }
 val address = status.optJSONArray("Addresses").objects().firstOrNull { it.optString("type") == "InternalIP" }?.optString("address").orEmpty()
 val facts = listOf(metric?.role.orEmpty(), address, system.optString("kubeletVersion").takeIf(String::isNotBlank)?.let { "Kubernetes $it" }.orEmpty(), system.optString("osImage")).filter(String::isNotBlank)
 val allocations = details.optJSONArray("allocations").objects()
 val workloads = details.optJSONArray("workloads").objects()
 fun troubled(pod: JSONObject) = pod.optInt("ready") < pod.optInt("containers")
 val ordered = workloads.sortedWith(compareBy({ !troubled(it) }, { -it.optInt("restarts") }, { it.optString("name") }))

 Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
  Text(facts.joinToString(" · "), color = DetailMuted, fontSize = 14.sp, lineHeight = 19.sp)
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
   conditions.forEach { condition ->
    Row(Modifier.clip(RoundedCornerShape(8.dp)).background(DetailCard).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
     StateMark(condition.health, 11.dp)
     Text(condition.label, color = Glance.unknown, fontSize = 13.sp)
    }
   }
  }
  @Composable fun allocated(modifier: Modifier) = Column(modifier.clip(RoundedCornerShape(14.dp)).background(DetailCard).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
   SectionLabel("Allocated")
   @Composable fun line(label: String, value: String, share: Float?, warn: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
    Row { Text(label, Modifier.weight(1f), color = Glance.unknown, fontSize = 13.sp); Text(value, color = Glance.unknown, fontSize = 13.sp) }
    ClusterResourceBar(share, Modifier.fillMaxWidth(), warn)
   }
   fun share(row: JSONObject, key: String) = if (row.isNull(key)) null else row.optDouble(key).takeIf { it.isFinite() }?.toFloat()
   for ((resource, label) in listOf("cpu" to "CPU", "memory" to "Memory")) allocations.firstOrNull { it.optString("resource") == resource }?.let { row ->
    line("$label requests", amount(row.optDouble("requests"), resource) + percentage(row, "requestPercent"), share(row, "requestPercent"), true)
    line("$label limits", amount(row.optDouble("limits"), resource) + percentage(row, "limitPercent"), share(row, "limitPercent"), false) // limits may exceed what the node has
   }
   if (allocations.isEmpty()) Text("Allocations unavailable", color = DetailMuted, fontSize = 13.sp)
   metric?.takeIf { it.available }?.let { Text("${if (live) "In use now" else "Last reported"}: CPU ${clusterPercentage(it.cpuPercent)} · memory ${clusterPercentage(nodeMemory(it))}", color = DetailMuted, fontSize = 12.sp) }
  }
  @Composable fun pods(modifier: Modifier) = Column(modifier) {
   SectionLabel("Workloads · problems first", Modifier.padding(bottom = 4.dp))
   if (ordered.isEmpty()) Text("No pods reported", color = DetailMuted, fontSize = 13.sp)
   ordered.take(6).forEachIndexed { index, pod ->
    if (index > 0) HorizontalDivider(color = DeskColors.raised)
    val restarts = pod.optInt("restarts")
    Row(Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open pod") { openPod(pod.optString("namespace"), pod.optString("name")) }.heightIn(min = 44.dp).padding(vertical = 6.dp),
     verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
     StateMark(if (!live) DomainHealth.Unknown else if (troubled(pod)) DomainHealth.Warning else DomainHealth.Healthy)
     Text("${pod.optString("namespace")}/${pod.optString("name")}", Modifier.weight(1f), color = DetailPaper, fontSize = 13.sp, fontFamily = GeistMono, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
     Text(if (troubled(pod)) "${pod.optInt("ready")}/${pod.optInt("containers")} ready" else if (restarts > 0) "$restarts restart${if (restarts == 1) "" else "s"}" else "Ready",
      color = if (troubled(pod)) Glance.warnText else DetailMuted, fontSize = 13.sp, maxLines = 1)
    }
   }
   if (ordered.size > 6) DeskAction("All ${ordered.size} pods", modifier = Modifier.padding(top = 6.dp), click = allWorkloads)
  }
  if (wide) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) { allocated(Modifier.width(300.dp)); pods(Modifier.weight(1f)) }
  else { allocated(Modifier.fillMaxWidth()); pods(Modifier.fillMaxWidth()) }
 }
}
