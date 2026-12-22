package dev.olympus.desk

import android.app.Activity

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.olympus.desk.data.*
import org.json.JSONObject
import java.time.Instant
import kotlin.math.roundToInt

internal val LocalShowTests = staticCompositionLocalOf { false }

/** The backend should write a few MB a day; past this something is rewriting history again. */
internal const val WRITES_WARNING_BYTES = 200e6

internal fun shortVersion(version: String) = if (version.matches(Regex("[0-9a-f]{40}"))) version.take(7) else version.ifBlank { "Not reported" }

/** "2 h", "3 days": how long something has been going on. */
internal fun spanLabel(from: String, now: Instant): String {
 val span = runCatching { java.time.Duration.between(Instant.parse(from), now) }.getOrNull()?.takeIf { !it.isNegative } ?: return ""
 return when {
  span.toMinutes() < 60 -> "${span.toMinutes()} min"
  span.toHours() < 48 -> "${span.toHours()} h"
  else -> "${span.toDays()} days"
 }
}

/** Shown until the phone has a backend. */
@Composable
internal fun ConnectScreen(done: () -> Unit) {
 Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
  ImmersiveDialogWindow()
  Surface(color = DeskColors.background, contentColor = DeskColors.text, modifier = Modifier.fillMaxSize()) {
   Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).imePadding()) { ConnectLayout(wideWindow()) { ConnectForm(null, done) } }
  }
 }
}

@Composable
internal fun ConnectLayout(wide: Boolean, form: @Composable () -> Unit) {
 @Composable fun intro() = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
   IrisMark(48.dp)
   Text("Iris", color = DeskColors.text, fontSize = 34.sp, fontWeight = FontWeight.Bold)
  }
  Text("Connect to your cluster's backend. You only do this once.", color = DeskColors.text, fontSize = 17.sp, lineHeight = 24.sp)
  Text("The token is API_TOKEN in the olympus-auth secret. It is stored encrypted on this phone.", color = DeskColors.muted, fontSize = 13.sp, lineHeight = 19.sp)
 }
 val scroll = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
 if (wide) Row(scroll.padding(horizontal = 40.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(44.dp)) {
  Box(Modifier.width(300.dp)) { intro() }
  Box(Modifier.weight(1f)) { form() }
 } else Column(scroll.padding(horizontal = 22.dp, vertical = 48.dp), verticalArrangement = Arrangement.spacedBy(32.dp)) { intro(); form() }
}

@Composable
private fun ConnectForm(pair: Pair<String, String>?, done: () -> Unit) {
 val context = LocalContext.current
 val scope = rememberCoroutineScope()
 var checking by remember { mutableStateOf(false) }
 var url by rememberSaveable { mutableStateOf(pair?.first.orEmpty()) }
 var token by remember { mutableStateOf("") }
 var error by remember { mutableStateOf("") }
 Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
  OutlinedTextField(value = url, onValueChange = { url = it; error = "" }, label = { Text("Backend address") }, placeholder = { Text("https://olympus.example.com") }, singleLine = true,
   keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
  OutlinedTextField(value = token, onValueChange = { token = it; error = "" }, label = { Text("Token") },
   supportingText = if (pair != null && ConnectionCheck.normalize(url) == pair.first) ({ Text("Leave blank to keep the current token") }) else null,
   visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
  if (error.isNotEmpty()) Text(error, color = Glance.warnText, fontSize = 14.sp)
  DeskAction(if (checking) "Connecting…" else "Connect", primary = true, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
   val address = ConnectionCheck.normalize(url)
   val secret = token.trim().ifBlank { if (pair != null && address == pair.first) pair.second else "" }
   when {
    address == null -> error = "Enter the HTTPS address of the backend, like https://olympus.example.com"
    secret.length < 32 -> error = "Enter the token. It is at least 32 characters."
    else -> {
     checking = true
     scope.launch {
      val result = withContext(Dispatchers.IO) { ConnectionCheck.run(address, secret) }
      checking = false
      when (result) {
       is ConnectionCheck.Reached -> { Pairing.save(context, address, secret); done(); (context as? Activity)?.recreate() }
       ConnectionCheck.Rejected -> error = "The backend rejected this token."
       ConnectionCheck.Unreachable -> error = "Couldn't reach the backend at this address."
       ConnectionCheck.BadAddress -> error = "Enter the HTTPS address of the backend."
      }
     }
    }
   }
  }
 }
}

/** The ring in brand violet, as on the launcher icon. */
@Composable
internal fun IrisMark(size: androidx.compose.ui.unit.Dp) {
 Canvas(Modifier.size(size)) {
  val stroke = this.size.minDimension * .1f
  val inset = stroke / 2
  val arc = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke)
  repeat(6) { drawArc(Glance.iris, -84f + it * 60, 48f, false, androidx.compose.ui.geometry.Offset(inset, inset), arc, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)) }
  drawCircle(Glance.iris, this.size.minDimension * .15f)
 }
}

@Composable
internal fun SettingsScreen(prefs: SharedPreferences, reduced: Boolean, awake: Boolean, tests: Boolean, setReduced: (Boolean) -> Unit, setAwake: (Boolean) -> Unit, setTests: (Boolean) -> Unit) {
 val context = LocalContext.current
 val pair = remember { Pairing.read(context) }
 var page by rememberSaveable { mutableStateOf("") }
 androidx.activity.compose.BackHandler(page.isNotEmpty()) { page = "" }
 if (page.isNotEmpty()) {
  Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
   Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(DeskColors.surface).clickable(role = Role.Button, onClickLabel = "Back to Settings") { page = "" }, contentAlignment = Alignment.Center) { LabGlyph("Back", DeskColors.text, 20.dp) }
   Text(if (page == "Notifications") "Notifications" else "Backend", color = DeskColors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
  }
 }
 when (page) {
  "Notifications" -> NotificationSettings(prefs, tests, setTests)
  "Backend" -> Box(Modifier.widthIn(max = 520.dp).imePadding()) { ConnectForm(pair) { page = "" } }
  else -> {
   var health by remember { mutableStateOf<BackendHealth?>(null) }
   var failed by remember { mutableStateOf(false) }
   LaunchedEffect(Unit) {
    while (true) {
     try {
      health = withContext(Dispatchers.IO) { parseBackendHealth(JSONObject(LiveRepository.request(pair ?: error("Not connected"), "/v1/self"))) }; failed = false
     } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { failed = true }
     kotlinx.coroutines.delay(60_000)
    }
   }
   SettingsOverview(prefs, wideWindow(), pair?.first.orEmpty(), LiveRepository.state, LiveRepository.actionsEnabled, health, failed, Instant.now(), reduced, awake,
    { prefs.edit().putBoolean("reducedMotion", it).apply(); setReduced(it) }, { prefs.edit().putBoolean("keepAwake", it).apply(); setAwake(it) }) { page = it }
  }
 }
}

@Composable
internal fun SettingsOverview(
 prefs: SharedPreferences, wide: Boolean, address: String, connection: String, actionsEnabled: Boolean, health: BackendHealth?, failed: Boolean, now: Instant,
 reduced: Boolean, awake: Boolean, setReduced: (Boolean) -> Unit, setAwake: (Boolean) -> Unit, open: (String) -> Unit
) {
 val context = LocalContext.current
 var message by remember { mutableStateOf("") }
 @Composable fun stored(key: String, label: String, subtitle: String = "") {
  var value by remember(key) { mutableStateOf(prefs.getBoolean(key, true)) }
  SettingsToggle(label, subtitle, value) { value = it; prefs.edit().putBoolean(key, it).apply() }
 }
 @Composable fun display() {
  SettingsGroup("Display") {
   var night by remember { mutableStateOf(prefs.getBoolean("nightMode", true)) }
   var start by remember { mutableIntStateOf(prefs.getInt("nightStart", 23)) }
   var end by remember { mutableIntStateOf(prefs.getInt("nightEnd", 7)) }
   SettingsToggle("Night view", if (night) "%02d:00 to %02d:00".format(start, end) else "Off", night) { night = it; prefs.edit().putBoolean("nightMode", it).apply() }
   if (night) {
    SettingsRange("Starts", "%02d:00".format(start), start.toFloat(), 18f..23f, 4) { start = it.roundToInt(); prefs.edit().putInt("nightStart", start).apply() }
    SettingsRange("Ends", "%02d:00".format(end), end.toFloat(), 4f..10f, 5) { end = it.roundToInt(); prefs.edit().putInt("nightEnd", end).apply() }
   }
   SettingsDivider(); stored("wakeOnCritical", "Wake on critical", "A critical incident ends the night view")
   SettingsDivider()
   var automatic by remember { mutableStateOf(prefs.getBoolean("followRoomLight", true)) }
   var level by remember { mutableIntStateOf(prefs.getInt("brightnessLevel", 0)) }
   SettingsToggle("Iris sets the brightness", if (automatic) "Follows the room, and brightens when something needs you" else "The phone decides, except in the night view", automatic) { automatic = it; prefs.edit().putBoolean("followRoomLight", it).apply() }
   if (automatic) Box(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp)) {
    val levels = listOf("Dimmer", "Normal", "Brighter")
    DeskSegments(levels, levels[level.coerceIn(-1, 1) + 1], { level = levels.indexOf(it) - 1; prefs.edit().putInt("brightnessLevel", level).apply() })
   }
   SettingsDivider(); stored("burnIn", "Shift pixels every minute", "Protects the screen from burn-in")
   SettingsDivider(); SettingsToggle("Keep screen awake", "", awake, setAwake)
   SettingsDivider(); SettingsToggle("Reduce motion", "", reduced, setReduced)
  }
 }
 @Composable fun device() {
  SettingsGroup("This phone") {
   if (actionsEnabled) { stored("allowActions", "Allow actions", "Restart, delete pod and sync. Each asks first."); SettingsDivider() }
   SettingsLink("Notifications", if (prefs.getBoolean("backgroundAlerts", false)) "Live alerts on" else "Live alerts off") { open("Notifications") }
   SettingsDivider()
   SettingsLink("Add a home-screen widget") {
    val manager = android.appwidget.AppWidgetManager.getInstance(context)
    val widget = android.content.ComponentName(context, OlympusExpandedStatusWidget::class.java)
    if (!manager.isRequestPinAppWidgetSupported || !manager.requestPinAppWidget(widget, null, null)) message = "Open your launcher's widget picker and choose Iris."
   }
   SettingsDivider()
   SettingsLink("Clear cached data") {
    LiveRepository.clearCachedFrame(context)
    context.cacheDir.listFiles()?.filter { it.name.startsWith("asset-") }?.forEach { it.delete() }
    message = "Cached data cleared"
   }
  }
  if (message.isNotEmpty()) Text(message, color = Glance.irisText, fontSize = 13.sp)
 }
 @Composable fun backend() {
  val heavy = (health?.writtenBytes ?: 0.0) > WRITES_WARNING_BYTES
  SettingsGroup("Backend") {
   SettingsValue("Address", address.removePrefix("https://"), mono = true)
   SettingsDivider(); SettingsValue("Connection", connection)
   if (health != null) {
    SettingsDivider(); SettingsValue("Version", shortVersion(health.version), mono = true)
    spanLabel(health.startedAt, now).takeIf(String::isNotBlank)?.let { SettingsDivider(); SettingsValue("Running for", it) }
    SettingsDivider(); SettingsValue("History", if (health.persistent) "${health.records} records · ${sizeLabel(health.diskBytes)}" else "Not kept across restarts")
    if (health.persistent) {
     SettingsDivider()
     SettingsValue("Written in ${spanLabel(health.since, now).ifBlank { "24 h" }}", "${writtenLabel(health.writtenBytes)} · ${health.writes} write${if (health.writes == 1) "" else "s"}", state = if (heavy) DomainHealth.Warning else DomainHealth.Healthy)
     if (health.lastSave.isNotBlank()) { SettingsDivider(); SettingsValue("Last save", localTime(health.lastSave)) }
    }
   }
  }
  if (health == null) Text(if (failed) "This backend doesn't report its health. It may be offline, or older than this app." else "Reading backend health…", color = DeskColors.muted, fontSize = 13.sp, lineHeight = 18.sp)
  else {
   if (failed) Text("Couldn't refresh the backend's health.", color = Glance.warnText, fontSize = 13.sp)
   if (health.persistent) Text(if (heavy) "That is far more than usual. Check Storage and the backend's log." else "History is kept for ${health.retentionDays} days, up to ${health.maxRecords} records. Writes turn amber above ${writtenLabel(WRITES_WARNING_BYTES)} a day.",
    color = if (heavy) Glance.warnText else DeskColors.muted, fontSize = 13.sp, lineHeight = 18.sp)
  }
  DeskAction("Change backend", modifier = Modifier.fillMaxWidth()) { open("Backend") }
 }
 val gap = Arrangement.spacedBy(12.dp)
 if (wide) Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
  Column(Modifier.weight(1f), verticalArrangement = gap) { display() }
  Column(Modifier.weight(1f), verticalArrangement = gap) { backend(); device() }
 } else Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = gap) { display(); device(); backend() }
}

@Composable
private fun NotificationSettings(prefs: SharedPreferences, tests: Boolean, setTests: (Boolean) -> Unit) {
 val context = LocalContext.current
 var watch by remember { mutableStateOf(prefs.getBoolean("backgroundAlerts", false)) }
 var error by remember { mutableStateOf("") }
 LaunchedEffect(Unit) { Pairing.read(context)?.let { LiveRepository.loadDeliveries(it) } }
 fun enable(on: Boolean) {
  watch = on; error = ""
  prefs.edit().putBoolean("backgroundAlerts", on).apply()
  val service = android.content.Intent(context, AlertWatchService::class.java)
  if (on) context.startForegroundService(service) else context.stopService(service)
 }
 val permission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { allowed ->
  if (allowed) enable(true) else error = "Android is blocking notifications for Iris. Allow them in the phone's settings."
 }
 Column(Modifier.widthIn(max = 640.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
  SettingsGroup("Live alerts") {
   SettingsToggle("Alert me in the background", "Keeps a connection notification visible. Battery limits or lost Wi-Fi can interrupt it.", watch) { on ->
    if (on && android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
     permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    else enable(on)
   }
  }
  if (error.isNotBlank()) Text(error, color = Glance.warnText, fontSize = 13.sp)
  SettingsGroup("What to alert on") {
   listOf(
    Triple("criticalNotifications", "Critical", "Sound, heads-up and lock screen"), Triple("warningNotifications", "Warning", "Silent, badge only"),
    Triple("appNotifications", "Notices", "Silent, no badge"), Triple("recoveryNotifications", "Resolved", "Silent")
   ).forEachIndexed { index, (key, label, detail) ->
    if (index > 0) SettingsDivider()
    var enabled by remember(key) { mutableStateOf(prefs.getBoolean(key, key != "recoveryNotifications")) }
    SettingsToggle(label, detail, enabled) { enabled = it; prefs.edit().putBoolean(key, it).apply() }
   }
  }
  SettingsGroup("Quiet hours") {
   var quiet by remember { mutableStateOf(prefs.getBoolean("quietHours", false)) }
   var start by remember { mutableIntStateOf(prefs.getInt("quietStart", 22)) }
   var end by remember { mutableIntStateOf(prefs.getInt("quietEnd", 7)) }
   SettingsToggle("Critical only at night", if (quiet) "%02d:00 to %02d:00".format(start, end) else "Off", quiet) { quiet = it; prefs.edit().putBoolean("quietHours", it).apply() }
   if (quiet) {
    SettingsRange("From", "%02d:00".format(start), start.toFloat(), 0f..23f, 22) { start = it.roundToInt(); prefs.edit().putInt("quietStart", start).apply() }
    SettingsRange("Until", "%02d:00".format(end), end.toFloat(), 0f..23f, 22) { end = it.roundToInt(); prefs.edit().putInt("quietEnd", end).apply() }
   }
  }
  DeskDisclosure("Sources") {
   val available = ((LiveRepository.active + LiveRepository.events).map { it.source } + LiveRepository.deliveries.map { it.name }).filter { it != "Test" }.distinct().sorted()
   var selected by remember { mutableStateOf(prefs.getStringSet("notificationSources", null)?.toSet()) }
   SettingsGroup {
    SettingsLink("Use every source", if (selected == null) "On" else "") { selected = null; prefs.edit().remove("notificationSources").apply() }
    available.forEach { source ->
     SettingsDivider()
     SettingsToggle(source, "", selected?.contains(source) ?: true) { on ->
      val current = selected ?: available.toSet()
      selected = if (on) current + source else current - source
      prefs.edit().putStringSet("notificationSources", selected).apply()
     }
    }
   }
  }
  DeskDisclosure("Received webhooks") {
   val received = LiveRepository.deliveries.filter { it.name !in listOf("Kubernetes", "Prometheus", "Argo CD", "Test") }
   if (received.isEmpty()) Text(if (LiveRepository.deliveryError) "Couldn't read the delivery history" else "None recorded", color = DeskColors.muted, fontSize = 13.sp)
   else SettingsGroup { received.forEachIndexed { index, delivery -> if (index > 0) SettingsDivider(); SettingsValue("${delivery.name} · ${delivery.count}", localTime(delivery.lastReceived)) } }
  }
  DeskDisclosure("Android sound and badge settings") {
   SettingsGroup {
    listOf("critical" to "Critical", "warning" to "Warning", "notices" to "Notices", "resolved" to "Resolved").forEachIndexed { index, (id, label) ->
     if (index > 0) SettingsDivider()
     SettingsLink(label) {
      ensureOlympusNotificationChannels(context)
      runCatching {
       context.startActivity(android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, id))
      }
     }
    }
   }
  }
  SettingsGroup { SettingsToggle("Show test notifications", "In Attention's history", tests) { prefs.edit().putBoolean("showTests", it).apply(); setTests(it) } }
 }
}

@Composable
private fun SettingsGroup(title: String = "", content: @Composable ColumnScope.() -> Unit) {
 Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
  if (title.isNotEmpty()) SectionLabel(title)
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface), content = content)
 }
}

@Composable private fun SettingsDivider() = HorizontalDivider(color = DeskColors.raised, modifier = Modifier.padding(horizontal = 14.dp))

@Composable
private fun SettingsToggle(label: String, subtitle: String, value: Boolean, change: (Boolean) -> Unit) {
 Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = value, role = Role.Switch, onValueChange = change).padding(horizontal = 14.dp, vertical = 6.dp),
  verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
  Column(Modifier.weight(1f)) {
   Text(label, color = DeskColors.text, fontSize = 15.sp, lineHeight = 20.sp)
   if (subtitle.isNotEmpty()) Text(subtitle, color = DeskColors.muted, fontSize = 13.sp, lineHeight = 18.sp)
  }
  Box(Modifier.size(46.dp, 28.dp).clip(RoundedCornerShape(14.dp)).background(if (value) DeskColors.blue else DeskColors.track).padding(4.dp), contentAlignment = if (value) Alignment.CenterEnd else Alignment.CenterStart) {
   Box(Modifier.size(20.dp).background(if (value) DeskColors.onPrimary else DeskColors.muted, RoundedCornerShape(10.dp)))
  }
 }
}

@Composable
private fun SettingsLink(label: String, value: String = "", click: () -> Unit) {
 Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = click).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
  Text(label, Modifier.weight(1f), color = DeskColors.text, fontSize = 15.sp)
  if (value.isNotEmpty()) Text(value, color = DeskColors.muted, fontSize = 14.sp)
  Text("›", color = DeskColors.muted, fontSize = 20.sp)
 }
}

@Composable
private fun SettingsValue(label: String, value: String, mono: Boolean = false, state: DomainHealth? = null) {
 Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
  Text(label, color = DeskColors.text, fontSize = 15.sp)
  Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.End)) {
   if (state != null) StateMark(state, 11.dp)
   Text(value, color = if (state == DomainHealth.Warning) Glance.warnText else DeskColors.muted, fontSize = if (mono) 13.sp else 14.sp, lineHeight = 19.sp, fontFamily = if (mono) GeistMono else Geist, textAlign = TextAlign.End)
  }
 }
}

@Composable
private fun SettingsRange(label: String, value: String, current: Float, range: ClosedFloatingPointRange<Float>, steps: Int, change: (Float) -> Unit) {
 val step = (range.endInclusive - range.start) / (steps + 1)
 Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
  Text(label, Modifier.weight(1f), color = Glance.unknown, fontSize = 14.sp)
  IconButton({ change((current - step).coerceIn(range)) }, Modifier.size(44.dp).semantics { contentDescription = "$label earlier" }) { Text("−", color = DeskColors.blue, fontSize = 20.sp) }
  Text(value, color = DeskColors.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
  IconButton({ change((current + step).coerceIn(range)) }, Modifier.size(44.dp).semantics { contentDescription = "$label later" }) { Text("+", color = DeskColors.blue, fontSize = 20.sp) }
 }
}

@Composable internal fun ImmersiveDialogWindow(){
 val view=LocalView.current
 DisposableEffect(view){val window=(view.parent as? DialogWindowProvider)?.window;if(window!=null){WindowCompat.setDecorFitsSystemWindows(window,false);window.attributes=window.attributes.apply{layoutInDisplayCutoutMode=android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES};WindowCompat.getInsetsController(window,view).apply{systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE;hide(WindowInsetsCompat.Type.systemBars())}};onDispose{}}
}
