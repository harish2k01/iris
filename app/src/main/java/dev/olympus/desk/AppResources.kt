package dev.olympus.desk

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlinx.coroutines.launch
import org.json.JSONObject

private val TreePaper: Color @Composable get() = DeskColors.text
private val TreeMuted: Color @Composable get() = DeskColors.muted
private val TreeBlue: Color @Composable get() = DeskColors.blue
private val TreeGreen: Color @Composable get() = DeskColors.green
private val TreeWarm: Color @Composable get() = DeskColors.apricot
private data class ResourceNode(val id:String,val kind:String,val name:String,val namespace:String,val health:String,val sync:String,val parents:List<String>)
private fun shortKind(kind:String)=when(kind){"Application"->"APP";"Deployment"->"DEP";"ReplicaSet"->"RS";"StatefulSet"->"STS";"DaemonSet"->"DS";"Service"->"SVC";"PersistentVolumeClaim"->"PVC";"HTTPRoute"->"HTTP";"ConfigMap"->"CM";"Pod"->"POD";"ClusterRole"->"CR";"ClusterRoleBinding"->"CRB";"ServiceAccount"->"SA";"Secret"->"SEC";else->kind.take(4).uppercase()}

@Composable internal fun ResourceMiniMap(kinds:List<String>,pods:Int){
 val counts=kinds.groupingBy{it}.eachCount().toMutableMap();if(pods>0)counts["Pod"]=pods
 val priority=listOf("Deployment","StatefulSet","DaemonSet","Pod","Service","PersistentVolumeClaim","HTTPRoute","Job","CronJob")
 val grouped=counts.entries.sortedWith(compareBy({priority.indexOf(it.key).let{p->if(p<0)99 else p}},{it.key})).take(3)
 if(grouped.isEmpty()){Text("Resource map unavailable",color=TreeMuted,fontSize=11.sp);return}
 Row(Modifier.fillMaxWidth().padding(top=2.dp).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
  Text("APP",color=TreeBlue,fontSize=9.sp,fontWeight=FontWeight.SemiBold)
  Text("→",color=TreeMuted,fontSize=14.sp)
  grouped.forEach{(kind,count)->Column(Modifier.clip(RoundedCornerShape(9.dp)).background(DeskColors.raised).padding(horizontal=6.dp,vertical=4.dp),horizontalAlignment=Alignment.CenterHorizontally){Text(shortKind(kind),color=TreePaper,fontSize=9.sp,fontWeight=FontWeight.SemiBold);Text("$count",color=TreeMuted,fontSize=10.sp)}}
 }
}

internal data class AppPart(val kind: String, val name: String, val namespace: String, val health: String, val sync: String, val depth: Int)

internal fun partHealth(health: String, sync: String): DomainHealth = when {
 health == "Degraded" || health == "Missing" -> DomainHealth.Critical
 health == "Progressing" || health == "Suspended" || sync == "OutOfSync" -> DomainHealth.Warning
 health == "Healthy" || sync == "Synced" -> DomainHealth.Healthy
 else -> DomainHealth.Unknown
}

private val partKinds = listOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job", "CronJob", "Pod", "Service", "PersistentVolumeClaim", "HTTPRoute", "Ingress")

/** The parts worth seeing, each under its owner, workloads before networking and storage. */
internal fun appParts(details: JSONObject): List<AppPart> {
 val rows = details.optJSONArray("nodes")
 val nodes = List(rows?.length() ?: 0) { rows!!.getJSONObject(it) }.filter { it.optString("kind") in partKinds }
 val ids = nodes.map { it.optString("id") }.toSet()
 fun parents(node: JSONObject) = node.optJSONArray("parents").let { list -> List(list?.length() ?: 0) { list!!.optString(it) } }.filter { it in ids }
 val order = compareBy<JSONObject>({ partKinds.indexOf(it.optString("kind")) }, { it.optString("name") })
 val seen = mutableSetOf<String>()
 val result = mutableListOf<AppPart>()
 fun add(node: JSONObject, depth: Int) {
  if (!seen.add(node.optString("id"))) return
  result += AppPart(node.optString("kind"), node.optString("name"), node.optString("namespace"), node.optString("health"), node.optString("sync"), depth)
  nodes.filter { node.optString("id") in parents(it) }.sortedWith(order).forEach { add(it, depth + 1) }
 }
 nodes.filter { parents(it).isEmpty() }.sortedWith(order).forEach { add(it, 0) }
 nodes.sortedWith(order).forEach { add(it, 0) }
 return result
}

@Composable internal fun ApplicationScreen(name: String, open: (String) -> Unit) {
 val context = LocalContext.current
 val app = LiveRepository.services.find { it.name == name }
 LaunchedEffect(name) { Pairing.read(context)?.let { LiveRepository.loadApp(it, name) } }
 if (app == null) { DeskEmpty("Application unavailable", "Argo CD isn't reporting an app with this name."); return }
 val details = LiveRepository.appDetails
 val parts = remember(details) { details?.let(::appParts) }
 val pods = parts.orEmpty().filter { it.kind == "Pod" }
 var chosen by rememberSaveable(name) { mutableStateOf("") }
 val pod = pods.firstOrNull { it.name == chosen } ?: pods.minByOrNull { listOf(DomainHealth.Critical, DomainHealth.Warning, DomainHealth.Unknown, DomainHealth.Healthy).indexOf(partHealth(it.health, it.sync)) }
 ApplicationContent(app, parts, details?.optBoolean("partial") == true, LiveRepository.appError, wideWindow(), pod?.name.orEmpty(), { chosen = it.name }) {
  if (pod == null) Text(if (parts == null) "Loading…" else "No pods, so no logs.", color = TreeMuted, fontSize = 13.sp)
  else {
   PodLogs(pod.namespace, pod.name, startWithPrevious = partHealth(pod.health, pod.sync) == DomainHealth.Critical)
   DeskAction("Open pod") { open("pod:${pod.namespace}/${pod.name}@") }
  }
 }
 if (details != null) DeskDisclosure("Full resource map") { ResourceTree(details, open) }
 val events = LiveRepository.events.filter { it.source.contains(name, true) || it.detail.contains(name, true) }
 if (events.isNotEmpty()) DeskDisclosure("Related events") { events.forEach { event -> EventRow(event) { open("event:${event.id}") } } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ApplicationContent(app: ServiceState, parts: List<AppPart>?, partial: Boolean, failed: Boolean, wide: Boolean, selectedPod: String, choose: (AppPart) -> Unit, logs: @Composable ColumnScope.() -> Unit) {
 Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
   @Composable fun fact(text: String, health: DomainHealth?) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    if (health != null) StateMark(health, 11.dp)
    Text(text, color = if (health == null) TreeMuted else TreePaper, fontSize = 14.sp)
   }
   fact(app.health.ifBlank { "Health unknown" }, partHealth(app.health, ""))
   fact(app.sync.ifBlank { "Sync unknown" }, partHealth("", app.sync))
   if (app.lastSync.isNotBlank()) fact("Last sync ${localTime(app.lastSync)}", null)
   listOfNotNull(app.cpu?.let { "CPU ${(it * 1000).toInt()} m" }, app.memory?.let { "memory ${it.toInt()} MiB" }).takeIf { it.isNotEmpty() }?.let { fact(it.joinToString(" · "), null) }
  }
  @Composable fun tree(modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
   SectionLabel("Resources")
   if (parts == null) Text(if (failed) "Resources unavailable" else "Loading resources…", color = TreeMuted, fontSize = 13.sp)
   else if (parts.isEmpty()) Text("No workloads reported", color = TreeMuted, fontSize = 13.sp)
   if (partial) Text("Some resource data is unavailable", color = TreeWarm, fontSize = 12.sp)
   parts.orEmpty().take(30).forEach { part ->
    val isPod = part.kind == "Pod"
    val on = isPod && part.name == selectedPod
    Row(Modifier.fillMaxWidth().padding(start = (part.depth.coerceAtMost(3) * 14).dp).clip(RoundedCornerShape(9.dp)).background(if (on) Glance.irisSurface else DeskColors.surface)
     .then(if (isPod) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Show logs") { choose(part) }.heightIn(min = 44.dp) else Modifier.heightIn(min = 36.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
     verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
     StateMark(partHealth(part.health, part.sync), 11.dp)
     Column(Modifier.weight(1f)) {
      Text(if (part.kind == "PersistentVolumeClaim") "Volume claim" else part.kind, color = TreeMuted, fontSize = 11.sp, lineHeight = 14.sp)
      Text(part.name, color = TreePaper, fontSize = 13.sp, lineHeight = 17.sp, fontFamily = GeistMono, maxLines = 1, overflow = TextOverflow.Ellipsis)
     }
    }
   }
   if ((parts?.size ?: 0) > 30) Text("+${parts!!.size - 30} more in the full map", color = TreeMuted, fontSize = 12.sp)
  }
  @Composable fun panel(modifier: Modifier) = Column(modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF07090B)).border(1.dp, Color(0xFF1C2229), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
   Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    SectionLabel("Logs")
    Text(selectedPod, Modifier.weight(1f), color = TreeMuted, fontSize = 12.sp, fontFamily = GeistMono, maxLines = 1, overflow = TextOverflow.Ellipsis)
   }
   logs()
  }
  if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { tree(Modifier.width(290.dp)); panel(Modifier.weight(1f)) }
  else { tree(Modifier.fillMaxWidth()); panel(Modifier.fillMaxWidth()) }
 }
}

@Composable private fun ResourceTree(details:JSONObject,open:(String)->Unit){
 val values=details.optJSONArray("nodes")?:return
 val nodes=(0 until values.length()).map{val item=values.getJSONObject(it);val parents=item.optJSONArray("parents");ResourceNode(item.getString("id"),item.getString("kind"),item.getString("name"),item.optString("namespace"),item.optString("health"),item.optString("sync"),(0 until (parents?.length()?:0)).map{parents!!.getString(it)})}
 val wide=wideWindow()
 var presentation by rememberSaveable(wide){mutableStateOf(if(wide)"Fit"else"List")}
 CompactTabs(listOf("Fit","Map","List"),presentation,{presentation=it})
 if(presentation=="List"){
  nodes.sortedWith(compareBy({it.kind},{it.name})).forEach{node->Column(Modifier.fillMaxWidth().clickable{if(node.kind=="Pod")open("pod:${node.namespace}/${node.name}@")}.padding(vertical=8.dp)){
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(node.kind,color=TreeBlue,fontSize=12.sp);Text(node.health.ifBlank{node.sync},color=if(node.health=="Healthy")TreeGreen else TreeMuted,fontSize=12.sp)}
   Text(node.name,color=TreePaper,fontSize=14.sp)
   if(node.namespace.isNotBlank())Text(node.namespace,color=TreeMuted,fontSize=11.sp)
   HorizontalDivider(color=DeskColors.raised,modifier=Modifier.padding(top=10.dp))
  }}
  return
 }
 val known=nodes.map{it.id}.toSet();val levels=mutableMapOf<String,Int>();nodes.filter{it.parents.none{p->p in known}}.forEach{levels[it.id]=0}
 repeat(nodes.size.coerceAtMost(20)){nodes.forEach{node->if(node.id !in levels&&node.parents.any{it in levels})levels[node.id]=(node.parents.mapNotNull{levels[it]}.maxOrNull()?:0)+1}}
 val layers=nodes.groupBy{levels[it.id]?:0}.toSortedMap().mapValues{(_,list)->list.sortedWith(compareBy({it.kind},{it.name}))}
 val maxRows=layers.values.maxOfOrNull{it.size}?:1
 val points=mutableMapOf<String,Pair<Int,Int>>();layers.forEach{(level,list)->list.forEachIndexed{index,node->points[node.id]=level*174 to (index*(if(presentation=="Fit")38 else 66)+if(level==0)(maxRows-1)*(if(presentation=="Fit")19 else 33) else 0)}}
 var selected by remember{mutableStateOf<ResourceNode?>(null)}
 val width=((layers.keys.maxOrNull()?:0)+1)*174+16;val nodeHeight=if(presentation=="Fit")34 else 50
 val height=maxRows*(if(presentation=="Fit")38 else 66)+16
 @Composable fun graph(){Box(Modifier.requiredSize(width.dp,height.dp).padding(12.dp)){
    Canvas(Modifier.matchParentSize()){
     nodes.forEach{node->val end=points[node.id]?:return@forEach;node.parents.forEach{parent->val start=points[parent]?:return@forEach;val a=Offset((start.first+146).dp.toPx(),(start.second+nodeHeight/2).dp.toPx());val b=Offset(end.first.dp.toPx(),(end.second+nodeHeight/2).dp.toPx());val path=Path().apply{moveTo(a.x,a.y);cubicTo(a.x+18.dp.toPx(),a.y,b.x-18.dp.toPx(),b.y,b.x,b.y)};drawPath(path,Color(0xFF66758D),style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))}}
    }
    nodes.forEach{node->val point=points[node.id]!!;Column(Modifier.offset(point.first.dp,point.second.dp).size(146.dp,nodeHeight.dp).clip(RoundedCornerShape(12.dp)).background(DeskColors.raised).border(1.dp,if(node.health=="Healthy")TreeGreen.copy(alpha=.5f)else Color(0xFF52607A),RoundedCornerShape(12.dp)).clickable{selected=node}.padding(if(presentation=="Fit")5.dp else 9.dp)){
     Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(shortKind(node.kind),color=TreeBlue,fontSize=9.sp,lineHeight=10.sp,fontWeight=FontWeight.Bold);Text(node.health.ifBlank{node.sync},color=if(node.health=="Healthy")TreeGreen else TreeMuted,fontSize=9.sp,lineHeight=10.sp,maxLines=1)}
     Text(node.name,color=TreePaper,fontSize=10.sp,lineHeight=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=if(presentation=="Fit")2.dp else 5.dp))
    }}
   }}
 if(presentation=="Fit"){
  androidx.compose.ui.layout.Layout(content={graph()},modifier=Modifier.fillMaxWidth().height(if(wide)190.dp else 300.dp).clip(RoundedCornerShape(16.dp)).background(DeskColors.surface)) { children,constraints->
   val rawWidth=width.dp.roundToPx();val rawHeight=height.dp.roundToPx()
   val item=children.single().measure(androidx.compose.ui.unit.Constraints.fixed(rawWidth,rawHeight))
   val scale=minOf(constraints.maxWidth.toFloat()/rawWidth,constraints.maxHeight.toFloat()/rawHeight,1f)
   layout(constraints.maxWidth,constraints.maxHeight){item.placeWithLayer(0,0){scaleX=scale;scaleY=scale;transformOrigin=androidx.compose.ui.graphics.TransformOrigin(0f,0f)}}
  }
 }else Box(Modifier.fillMaxWidth().height(if(wide)210.dp else 330.dp).clip(RoundedCornerShape(16.dp)).background(DeskColors.surface).horizontalScroll(rememberScrollState()).verticalScroll(rememberScrollState())){graph()}
 selected?.let{node->DeskModal(node.name,{selected=null}){
  StatusPill(node.health.ifBlank{node.sync}.ifBlank{"Status not reported"},if(node.health=="Healthy")TreeGreen else TreeMuted)
  Text(listOf(node.kind,node.namespace).filter{it.isNotBlank()}.joinToString(" · "),color=TreeMuted,fontSize=12.sp)
  Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){if(node.kind=="Pod")DeskAction("Inspect container & logs",true){selected=null;open("pod:${node.namespace}/${node.name}@")};DeskAction("Close"){selected=null}}
 }}
}
