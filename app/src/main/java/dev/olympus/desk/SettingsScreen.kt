package dev.olympus.desk

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.google.zxing.BarcodeFormat
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.olympus.desk.data.*

internal val LocalShowTests=staticCompositionLocalOf{false}

@Composable internal fun SettingsScreen(prefs:SharedPreferences,reduced:Boolean,awake:Boolean,tests:Boolean,setReduced:(Boolean)->Unit,setAwake:(Boolean)->Unit,setTests:(Boolean)->Unit,monitors:()->Unit,close:()->Unit){

 var cacheCleared by remember{mutableStateOf(false)}
 val context=LocalContext.current
 var watch by remember{mutableStateOf(prefs.getBoolean("backgroundAlerts",false))}
 var notificationError by remember{mutableStateOf("")}
 fun watchEnabled(enabled:Boolean){watch=enabled;prefs.edit().putBoolean("backgroundAlerts",enabled).apply();if(enabled)context.startForegroundService(android.content.Intent(context,AlertWatchService::class.java))else context.stopService(android.content.Intent(context,AlertWatchService::class.java))}
 val permission=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()){allowed->if(allowed)watchEnabled(true)else notificationError="Notification permission is required."}
 val pair=remember{Pairing.read(context)}
 var section by rememberSaveable{mutableStateOf(if (pair == null) "Connection" else "Overview")}
 LaunchedEffect(section){if(section=="Events")pair?.let{LiveRepository.loadDeliveries(it)}}
 val scope = rememberCoroutineScope()
 var scanned by remember { mutableStateOf<PairingCode?>(null) }
 var pairingInProgress by remember { mutableStateOf(false) }
 var scanMessage by remember { mutableStateOf("") }
 var scanning by remember { mutableStateOf(false) }
 var manual by rememberSaveable { mutableStateOf(pair != null) }
 val camera = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
  scanning = granted
  if (!granted) {
   manual = true
   scanMessage = "Camera access was denied. You can enter the address and token below."
  }
 }
 var url by remember{mutableStateOf(pair?.first?:"")};var token by remember{mutableStateOf("")};var error by remember{mutableStateOf("")}
 fun bool(key:String,value:Boolean,change:(Boolean)->Unit){prefs.edit().putBoolean(key,value).apply();change(value)}
 Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
  ImmersiveDialogWindow()
  Surface(color=DeskColors.background,contentColor=DeskColors.text,modifier=Modifier.fillMaxSize()){
   Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
    Column(Modifier.widthIn(max=640.dp).fillMaxWidth().fillMaxHeight().windowInsetsPadding(WindowInsets.displayCutout).imePadding().padding(horizontal=16.dp)){
     Row(Modifier.fillMaxWidth().height(52.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
      if (pair != null) IconButton(onClick={ if (section != "Overview") section = "Overview" else close() }, modifier = Modifier.size(44.dp).background(DeskColors.surface, RoundedCornerShape(22.dp)).semantics { contentDescription = "Back" }){LabGlyph("Back",DeskColors.text,23.dp)}
      Text(if (pair == null) "Connect to your cluster" else if (section == "Events") "Notification channels" else "Settings",fontSize=22.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))

     }

     key(section){
      Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top=8.dp,bottom=20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
       when(section){
        "Overview" -> {
         CompanionPanel("Connection") {
          SettingsValue("Backend", pair?.first ?: "Unpaired")
          SettingsDivider()
          SettingsValue("Status", LiveRepository.state)
          SettingsDivider()
          Box(Modifier.clickable { section = "Connection" }) { SettingsValue("Authentication", "Token") }
         }
         CompanionPanel("Glance") {
          var night by remember { mutableStateOf(prefs.getBoolean("nightMode", true)) }
          var nightStart by remember { mutableIntStateOf(prefs.getInt("nightStart", 23)) }
          var nightEnd by remember { mutableIntStateOf(prefs.getInt("nightEnd", 7)) }
          SettingSwitch("Night mode %02d:00–%02d:00".format(nightStart, nightEnd), night) { night = it; prefs.edit().putBoolean("nightMode", it).apply() }
          if (night) {
           SettingsRange("Night starts", "%02d:00".format(nightStart), nightStart.toFloat(), 18f..23f, 4) { nightStart = it.toInt(); prefs.edit().putInt("nightStart", nightStart).apply() }
           SettingsRange("Night ends", "%02d:00".format(nightEnd), nightEnd.toFloat(), 4f..10f, 5) { nightEnd = it.toInt(); prefs.edit().putInt("nightEnd", nightEnd).apply() }
          }
          SettingsDivider()
          var roomLight by remember { mutableStateOf(prefs.getBoolean("followRoomLight", true)) }
          SettingSwitch("Brightness follows room light", roomLight) { roomLight = it; prefs.edit().putBoolean("followRoomLight", it).apply() }
          SettingsDivider()
          var burnIn by remember { mutableStateOf(prefs.getBoolean("burnIn", true)) }
          SettingSwitch("Burn-in protection", burnIn) { burnIn = it; prefs.edit().putBoolean("burnIn", it).apply() }
          SettingsDivider()
          var wake by remember { mutableStateOf(prefs.getBoolean("wakeOnCritical", true)) }
          SettingSwitch("Wake bright on critical", wake) { wake = it; prefs.edit().putBoolean("wakeOnCritical", it).apply() }
          if (LiveRepository.actionsEnabled) {
           SettingsDivider()
           var allow by remember { mutableStateOf(prefs.getBoolean("allowActions", true)) }
           SettingSwitch("Allow actions from this screen", allow) { allow = it; prefs.edit().putBoolean("allowActions", it).apply() }
          }
          SettingsDivider()
          SettingsAction("Android Home screen widget") { section = "Home" }
         }
         CompanionPanel("Display") {
          SettingSwitch("Reduced motion", reduced) { bool("reducedMotion", it, setReduced) }
          SettingsDivider()
          Box(Modifier.clickable { section = "Events" }) { SettingsValue("Event display", "Group by source") }
         }
         CompanionPanel("Desk") {
          SettingSwitch("Keep screen awake", awake) { bool("keepAwake", it, setAwake) }
         }
         CompanionPanel("Integrations") {
          val sources = LiveRepository.signals.entries.map { it.key to it.value } +
           LiveRepository.integrations.map { it.name to it.error.isBlank() }
          sources.chunked(if (wideWindow()) 4 else 2).forEach { row ->
           Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (name, available) ->
             Box(Modifier.weight(1f)) { StatusPill(name, if (available) DeskColors.blue else DeskColors.muted) }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
           }
          }
         }
        }
        "Display"->{
         @Composable fun screen(){Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
          SettingsHeading("Screen")
          SettingsGroup{
           SettingSwitch("Keep screen awake",awake){bool("keepAwake",it,setAwake)}
           SettingsDivider();SettingSwitch("Reduce motion",reduced){bool("reducedMotion",it,setReduced)}
          }
         }}
         screen()
        }
        "Home"->{
         SettingsHeading("Android Home screen")
         var widgetMessage by remember { mutableStateOf("") }
         SettingsGroup {
          SettingsAction("Add Iris status widget") {
           val manager = android.appwidget.AppWidgetManager.getInstance(context)
           val component = android.content.ComponentName(context, OlympusStatusWidget::class.java)
           if (!manager.isRequestPinAppWidgetSupported || !manager.requestPinAppWidget(component, null, null)) {
            widgetMessage = "Open your launcher’s widget picker and choose Iris status."
           }
          }
         }
         if (widgetMessage.isNotEmpty()) Text(widgetMessage, color = DeskColors.muted, fontSize = 12.sp)
        }
        "Events"->{
         CompanionPanel("") {
          listOf(
           Triple("criticalNotifications", "Critical", "Sound, heads-up, lock screen"),
           Triple("warningNotifications", "Warning", "Silent, badge only"),
           Triple("appNotifications", "Notices", "Silent, no badge"),
           Triple("recoveryNotifications", "Resolved", "Off by default")
          ).forEachIndexed { index, (key, label, detail) ->
           if (index > 0) HorizontalDivider(color = DeskColors.raised)
           var enabled by remember(key) { mutableStateOf(prefs.getBoolean(key, key != "recoveryNotifications")) }
           SettingsToggle(label, detail, enabled) {
            enabled = it
            prefs.edit().putBoolean(key, it).apply()
           }
          }
         }
         CompanionPanel("Quiet hours") {
          var quiet by remember { mutableStateOf(prefs.getBoolean("quietHours", false)) }
          var start by remember { mutableIntStateOf(prefs.getInt("quietStart", 22)) }
          var end by remember { mutableIntStateOf(prefs.getInt("quietEnd", 7)) }
          var editingQuiet by rememberSaveable { mutableStateOf(false) }
          SettingsAction("%02d:00 – %02d:00".format(start, end)) { editingQuiet = !editingQuiet }
          Text(if (quiet) "Critical only" else "Off", color = DeskColors.muted, fontSize = 12.sp)
          if (editingQuiet) {
           SettingSwitch("Quiet hours", quiet) { quiet = it; prefs.edit().putBoolean("quietHours", it).apply() }
           SettingsRange("From", "%02d:00".format(start), start.toFloat(), 0f..23f, 22) {
            start = it.toInt()
            prefs.edit().putInt("quietStart", start).apply()
           }
           SettingsRange("Until", "%02d:00".format(end), end.toFloat(), 0f..23f, 22) {
            end = it.toInt()
            prefs.edit().putInt("quietEnd", end).apply()
           }
          }
         }
         DeskDisclosure("Live alerts") {
          SettingSwitch("Background live alerts",watch){enabled->if(enabled&&android.os.Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)else watchEnabled(enabled)}
          Text("Keeps a visible connection notification. Battery restrictions or lost Wi-Fi can interrupt delivery.",color=DeskColors.muted,fontSize=12.sp)
         }
         DeskDisclosure("Notification sources"){
          val available=((LiveRepository.active+LiveRepository.events).map{it.source}+LiveRepository.deliveries.map{it.name}).filter{it!="Test"}.distinct().sorted()
          var selectedSources by remember{mutableStateOf(prefs.getStringSet("notificationSources",null)?.toSet())}
          SettingsAction("All sources"){selectedSources=null;prefs.edit().remove("notificationSources").apply()}
          available.forEach{source->SettingSwitch(source,selectedSources==null||source in selectedSources.orEmpty()){enabled->val current=selectedSources?:available.toSet();selectedSources=if(enabled)current+source else current-source;prefs.edit().putStringSet("notificationSources",selectedSources).apply()}}
         }
         if(notificationError.isNotBlank())Text(notificationError,color=DeskColors.apricot,fontSize=12.sp)
         SettingsHeading("Notifications")
         SettingsGroup{SettingSwitch("Show test notifications",tests){bool("showTests",it,setTests)};SettingsDivider();SettingsAction("Monitors"){monitors()}}
         DeskDisclosure("Recent webhook activity") {
          val received=LiveRepository.deliveries.filter{it.name !in listOf("Kubernetes","Prometheus","Argo CD","Test")}
          if(received.isEmpty())Text(if(LiveRepository.deliveryError)"Delivery history unavailable"else"No deliveries recorded",color=DeskColors.muted,fontSize=12.sp,modifier=Modifier.padding(12.dp))
          received.forEachIndexed{i,delivery->if(i>0)SettingsDivider();SettingsValue("${delivery.name} · ${delivery.count}",localTime(delivery.lastReceived))}
         }
         DeskDisclosure("Android channel settings") {
          listOf(
           Triple("critical", "Critical", "Sound and heads-up"),
           Triple("warning", "Warning", "Silent · badge"),
           Triple("notices", "Notices", "Silent · no badge"),
           Triple("resolved", "Resolved", "Silent · off by default in Iris")
          ).forEachIndexed { index, (id, label, detail) ->
           if (index > 0) SettingsDivider()
           Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable {
             ensureOlympusNotificationChannels(context)
             runCatching {
              context.startActivity(android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
               .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
               .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, id))
             }
            }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
           ) {
            Column(Modifier.weight(1f)) {
             Text(label, color = DeskColors.text, fontSize = 13.sp)
             Text(detail, color = DeskColors.muted, fontSize = 11.sp)
            }
            Text("›", color = DeskColors.muted, fontSize = 21.sp)
           }
          }
         }
         SettingsHeading("Storage & privacy")
         SettingsGroup{
          val retention = LiveRepository.historyPolicy
          SettingsValue("History retention", when {
           retention == null -> "Unavailable"
           !retention.persistent -> "Persistence disabled"
           else -> "${retention.days} days · ${retention.maxRecords} records maximum"
          })
          Text("Active incidents remain until recovery is confirmed. Live alerts can be enabled above.",fontSize=12.sp,lineHeight=18.sp,color=DeskColors.muted,modifier=Modifier.padding(12.dp))
          SettingsDivider();SettingsAction("Clear device cache"){
           LiveRepository.clearCachedFrame(context);context.cacheDir.listFiles()?.filter{it.name.startsWith("asset-")}?.forEach{it.delete()};cacheCleared=true
          }
         }
         if(cacheCleared)Text("Device cache cleared",color=DeskColors.green,fontSize=12.sp)
        }
        "Connection"->{
         if (pair == null) Text(
          "Open the pairing screen on your Iris backend and scan the code. This sets the address and token for you.",
          color = DeskColors.muted, fontSize = 14.sp
         ) else SettingsGroup { SettingsValue("Connection", LiveRepository.state) }
         if (scanning) {
          PairingCamera { content ->
           scanning = false
           scanned = runCatching { PairingCode.parse(content) }.getOrNull()
           scanMessage = if (scanned == null) "This QR code is not an Iris pairing code." else ""
          }
          Text("Waiting for a code…", color = DeskColors.muted, fontSize = 12.sp)
         } else if (scanned == null) {
          if (pair == null && !manual) PairingViewfinder(onActivate = { camera.launch(android.Manifest.permission.CAMERA) })
          else DeskAction("Scan pairing QR", primary = true, enabled = !pairingInProgress) {
           scanMessage = ""
           camera.launch(android.Manifest.permission.CAMERA)
          }
         }
         if (pair == null && !manual && !scanning && scanned == null) Text("Tap the scanner to begin", color = DeskColors.muted, fontSize = 12.sp)
         scanned?.let { code ->
          Text("Connect to ${code.address}", color = DeskColors.text, fontSize = 14.sp)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
           DeskAction("Pair", primary = true, enabled = !pairingInProgress) {
            pairingInProgress = true
            scope.launch {
             try {
              val credential = withContext(Dispatchers.IO) { code.exchange() }
              Pairing.save(context, code.address, credential)
              close()
              (context as? Activity)?.recreate()
             } catch (cancelled: kotlinx.coroutines.CancellationException) {
              throw cancelled
             } catch (_: Exception) {
              scanned = null
              scanMessage = "Pairing failed. Check the connection and scan a new code."
             } finally {
              pairingInProgress = false
             }
            }
           }
           DeskAction("Cancel", enabled = !pairingInProgress) { scanned = null }
          }
         }
         if (scanMessage.isNotBlank()) Text(scanMessage, color = DeskColors.apricot, fontSize = 12.sp)
         if (!manual) Button(onClick = { scanning = false; manual = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp), shape = RoundedCornerShape(24.dp)) { Text("Enter address manually", fontWeight = FontWeight.Bold) }
         if (manual) {
         SettingsHeading("Manual pairing")
         OutlinedTextField(value=url,onValueChange={url=it;error=""},label={Text("HTTPS address")},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp))
         OutlinedTextField(value=token,onValueChange={token=it;error=""},label={Text("Pairing token")},supportingText={Text(if (url.trim().trimEnd('/') == pair?.first) "Leave blank to keep the existing token" else "Enter the token for this backend")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp))
         if(error.isNotEmpty())Text(error,color=DeskColors.apricot,fontSize=12.sp)
         DeskAction("Save & reconnect",true){
          try{val uri=java.net.URI(url.trim());require(uri.scheme=="https"&&!uri.host.isNullOrBlank()&&uri.userInfo==null&&uri.query==null&&uri.fragment==null)
           val secret = token.trim().ifBlank { if (url.trim().trimEnd('/') == pair?.first) pair.second else "" };require(secret.length>=32);Pairing.save(context,url.trim(),secret);(context as? Activity)?.recreate();close()
          }catch(_:Exception){error="Enter a valid HTTPS address and pairing token"}
         }
         }
        }
       }
      }
     }
    }
   }
  }
 }
}
@Composable private fun SettingsHeading(text:String){Text(text,color=DeskColors.muted,fontSize=11.sp,fontWeight=FontWeight.Medium,modifier=Modifier.padding(top=4.dp,start=2.dp))}
@Composable private fun SettingsGroup(content:@Composable ColumnScope.()->Unit){Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface),content=content)}
@Composable private fun SettingsDivider(){HorizontalDivider(color=DeskColors.muted.copy(alpha=.1f),modifier=Modifier.padding(horizontal=12.dp))}
@Composable private fun SettingSwitch(label: String, value: Boolean, change: (Boolean) -> Unit) =
 SettingsToggle(label, "", value, change)

@Composable private fun SettingsToggle(label: String, subtitle: String, value: Boolean, change: (Boolean) -> Unit) {
 Row(
  Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(value = value, role = Role.Switch, onValueChange = change),
  verticalAlignment = Alignment.CenterVertically,
  horizontalArrangement = Arrangement.spacedBy(12.dp)
 ) {
  Column(Modifier.weight(1f)) {
   Text(label, color = DeskColors.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
   if (subtitle.isNotEmpty()) Text(subtitle, color = DeskColors.muted, fontSize = 12.sp)
  }
  Box(
   Modifier.size(52.dp, 32.dp).clip(RoundedCornerShape(16.dp))
    .background(if (value) DeskColors.blue else DeskColors.raised).padding(4.dp),
   contentAlignment = if (value) Alignment.CenterEnd else Alignment.CenterStart
  ) {
   Box(Modifier.size(24.dp).background(if (value) MaterialTheme.colorScheme.onPrimary else DeskColors.muted, RoundedCornerShape(12.dp)))
  }
 }
}
@Composable private fun SettingsAction(label:String,warning:Boolean=false,click:()->Unit){
 Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(onClick=click).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){Text(label,color=if(warning)DeskColors.apricot else DeskColors.text,fontSize=14.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f));Text("›",color=DeskColors.muted,fontSize=21.sp)}
}
@Composable private fun SettingsValue(label:String,value:String){Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){Text(label,color=DeskColors.text,fontSize=14.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f));Text(value,color=DeskColors.muted,fontSize=12.sp,modifier=Modifier.weight(1f),textAlign=TextAlign.End)}}
@Composable private fun SettingsRange(label:String,value:String,current:Float,range:ClosedFloatingPointRange<Float>,steps:Int=0,change:(Float)->Unit){
 Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp)){
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(label,color=DeskColors.text,fontSize=13.sp,modifier=Modifier.weight(1f));Text(value,color=DeskColors.blue,fontSize=12.sp,fontWeight=FontWeight.SemiBold)}
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   IconButton(onClick={change((current-(range.endInclusive-range.start)/(if(steps>0)steps+1 else 20)).coerceIn(range))},modifier=Modifier.size(40.dp).semantics{contentDescription="Decrease $label"}){Text("−",color=DeskColors.blue,fontSize=20.sp)}
   LinearProgressIndicator(progress={((current-range.start)/(range.endInclusive-range.start)).coerceIn(0f,1f)},modifier=Modifier.weight(1f).height(4.dp),color=DeskColors.cobalt,trackColor=DeskColors.raised,drawStopIndicator={})
   IconButton(onClick={change((current+(range.endInclusive-range.start)/(if(steps>0)steps+1 else 20)).coerceIn(range))},modifier=Modifier.size(40.dp).semantics{contentDescription="Increase $label"}){Text("+",color=DeskColors.blue,fontSize=20.sp)}
  }

 }
}

@Composable
internal fun ServicesTabs(selected: String, select: (String) -> Unit) {
 Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
  listOf("Monitors", "Integrations").forEach { label ->
   val active = label == selected
   Box(
    Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(16.dp))
     .background(if (active) DeskColors.blue.copy(alpha = .18f) else DeskColors.raised)
     .selectable(selected = active, role = Role.Tab, onClick = { select(label) }).padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center
   ) {
    Text(label, color = if (active) DeskColors.blue else DeskColors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
   }
  }
 }
}

@Composable internal fun MonitorScreen(open: (String) -> Unit = {}) {
 var search by rememberSaveable { mutableStateOf("") }
 var status by rememberSaveable { mutableStateOf("All") }
 val monitors = LiveRepository.monitors
 if (monitors.isEmpty()) {
  DeskEmpty("Monitor readings unavailable")
  return
 }
 CompanionPanel("") {
  Row(Modifier.fillMaxWidth()) {
   listOf("Up", "Down", "Unknown").forEach { state ->
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
     Text(monitors.count { it.status == state }.toString(),
      color = if (state == "Down") DeskColors.apricot else DeskColors.text,
      fontSize = 32.sp, fontWeight = FontWeight.Bold)
     Text(state, color = DeskColors.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
   }
  }
  val other = monitors.groupingBy { it.status }.eachCount().filterKeys { it !in listOf("Up", "Down", "Unknown") }
  if (other.isNotEmpty()) Text(other.entries.joinToString(" · ") { "${it.value} ${it.key.lowercase()}" },
   color = DeskColors.muted, fontSize = 12.sp)
 }

  DeskSearch(search, { search = it }, "Search monitors")
  DeskSegments(listOf("All", "Up", "Down", "Unknown", "Pending", "Maintenance"), status, { status = it })
 CompanionPanel("Uptime Kuma") {
  val matches = monitors.filter { it.name.contains(search, true) && (status == "All" || it.status == status) }
  // Problems first, then slowest first, so the screen answers "what is struggling?"
  val rows = monitorOrder(matches)
  if (rows.isEmpty()) Text("No matching monitors", color = DeskColors.muted, fontSize = 13.sp)
  rows.forEachIndexed { index, monitor ->
   if (index > 0) HorizontalDivider(color = DeskColors.raised)
   Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { open(monitor.id) }.padding(vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    VerdictMark(when (monitor.status) { "Up" -> Verdict.Calm; "Down" -> Verdict.Attention; else -> Verdict.Unknown })
    Column(Modifier.weight(1f)) {
     Text(monitor.name, color = DeskColors.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
     val uptime = monitor.uptime24h?.let { String.format(java.util.Locale.US, "24 h %.1f%%", it * 100) }
     Text(listOfNotNull(monitor.status, uptime).joinToString(" · "), color = DeskColors.muted, fontSize = 12.sp)
    }
    Text(if (monitor.status == "Down") "Down" else monitor.responseMs?.let { "${it.toInt()} ms" } ?: "—",
     color = if (monitor.status == "Down") DeskColors.apricot else DeskColors.text,
     fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
   }
  }
 }
}

@Composable internal fun ImmersiveDialogWindow(){
 val view=LocalView.current
 DisposableEffect(view){val window=(view.parent as? DialogWindowProvider)?.window;if(window!=null){WindowCompat.setDecorFitsSystemWindows(window,false);window.attributes=window.attributes.apply{layoutInDisplayCutoutMode=android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES};WindowCompat.getInsetsController(window,view).apply{systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE;hide(WindowInsetsCompat.Type.systemBars())}};onDispose{}}
}

@Composable
private fun PairingCamera(onCode: (String) -> Unit) {
 val context = LocalContext.current
 val lifecycle = LocalLifecycleOwner.current.lifecycle
 val onRead by rememberUpdatedState(onCode)
 val barcode = remember(context) {
  BarcodeView(context).apply {
   decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
   decodeSingle { result -> result?.text?.let(onRead) }
  }
 }
 DisposableEffect(barcode, lifecycle) {
  val observer = LifecycleEventObserver { _, event ->
   when (event) {
    Lifecycle.Event.ON_RESUME -> barcode.resume()
    Lifecycle.Event.ON_PAUSE -> barcode.pause()
    else -> Unit
   }
  }
  lifecycle.addObserver(observer)
  onDispose {
   lifecycle.removeObserver(observer)
   barcode.pause()
  }
 }
 PairingViewfinder {
  AndroidView(factory = { barcode }, modifier = Modifier.fillMaxSize())
 }
}

@Composable
private fun PairingViewfinder(onActivate: (() -> Unit)? = null, preview: (@Composable () -> Unit)? = null) {
 val color = DeskColors.blue
 val square = DeskColors.raised
 val action = if (onActivate == null) Modifier else Modifier.clickable(onClickLabel = "Scan pairing QR", onClick = onActivate)
 Box(Modifier.fillMaxWidth().height(if (wideWindow()) 168.dp else 300.dp)
  .clip(RoundedCornerShape(24.dp)).background(DeskColors.surface).then(action)
  .semantics { if (onActivate != null) contentDescription = "Scan pairing QR" }) {
  preview?.invoke()
  Canvas(Modifier.fillMaxSize()) {
   if (preview == null) {
    val step = 12.dp.toPx()
    val columns = minOf(17, (size.width / step).toInt())
    val rows = if (size.height < 240.dp.toPx()) 6 else 12
    val left = (size.width - columns * step) / 2
    val top = (size.height - rows * step) / 2
    for (row in 0 until rows) for (column in 0 until columns) {
     if ((row + column) % 2 == 0) drawRect(
      square, androidx.compose.ui.geometry.Offset(left + column * step, top + row * step),
      androidx.compose.ui.geometry.Size(step, step)
     )
    }
   }
   val inset = 28.dp.toPx()
   val length = 32.dp.toPx()
   for (left in listOf(true, false)) for (top in listOf(true, false)) {
    drawRoundRect(
     color = color,
     topLeft = androidx.compose.ui.geometry.Offset(
      if (left) inset else size.width - inset - length,
      if (top) inset else size.height - inset - length
     ),
     size = androidx.compose.ui.geometry.Size(length, length),
     cornerRadius = androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()),
     style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx())
    )
   }
  }
 }
}