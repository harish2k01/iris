package dev.olympus.desk

import android.app.Activity
import android.content.Intent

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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.olympus.desk.data.*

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
  Text("The token is API_TOKEN in the iris-auth secret. It is stored encrypted on this phone.", color = DeskColors.muted, fontSize = 13.sp, lineHeight = 19.sp)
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
 fun connect() {
  if (checking) return
  val address = ConnectionCheck.normalize(url)
  val secret = token.trim().ifBlank { if (pair != null && address == pair.first) pair.second else "" }
  when {
   address == null -> error = "Enter the HTTPS address of the backend, like https://iris.example.com"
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
 Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
  OutlinedTextField(value = url, onValueChange = { url = it; error = "" }, label = { Text("Backend address") }, placeholder = { Text("https://iris.example.com") }, singleLine = true,
   keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
  OutlinedTextField(value = token, onValueChange = { token = it; error = "" }, label = { Text("Token") },
   supportingText = if (pair != null && ConnectionCheck.normalize(url) == pair.first) ({ Text("Leave blank to keep the current token") }) else null,
   visualTransformation = PasswordVisualTransformation(), singleLine = true,
   keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { connect() }), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
  if (error.isNotEmpty()) Text(error, color = Glance.warnText, fontSize = 14.sp)
  DeskAction(if (checking) "Connecting…" else "Connect", primary = true, enabled = !checking, modifier = Modifier.fillMaxWidth()) { connect() }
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

/** Everything there is to set: the backend, alerts, the night view and the brightness. */
@Composable
internal fun SettingsScreen(prefs: SharedPreferences, page: String, back: () -> Unit, open: (String) -> Unit) {
 val context = LocalContext.current
 val pair = remember { Pairing.read(context) }
 val wide = wideWindow()
 if (page == "backend") ScreenFrame("Backend", wide, back) {
  Box(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { Box(Modifier.widthIn(max = 520.dp)) { ConnectForm(pair, back) } }
 } else {
  // The alert service can be stopped from its own notification, so the switch follows the stored value.
  var watch by remember { mutableStateOf(prefs.getBoolean("backgroundAlerts", false)) }
  DisposableEffect(prefs) {
   val listener = SharedPreferences.OnSharedPreferenceChangeListener { changed, key -> if (key == "backgroundAlerts") watch = changed.getBoolean(key, false) }
   prefs.registerOnSharedPreferenceChangeListener(listener)
   onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
  }
  fun setWatch(on: Boolean) {
   prefs.edit().putBoolean("backgroundAlerts", on).apply()
   val service = Intent(context, AlertWatchService::class.java)
   if (on) context.startForegroundService(service) else context.stopService(service)
  }
  fun openNotificationSettings() {
   ensureOlympusNotificationChannels(context)
   runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)) }
  }
  val permission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { allowed ->
   if (allowed) setWatch(true) else openNotificationSettings()
  }
  SettingsContent(prefs, wide, pair?.first.orEmpty(), LiveRepository.state, watch, back, { open("backend") }, ::openNotificationSettings) { on ->
   if (on && android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
    permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
   else setWatch(on)
  }
 }
}

@Composable
internal fun SettingsContent(
 prefs: SharedPreferences, wide: Boolean, address: String, connection: String, watch: Boolean,
 back: () -> Unit, changeBackend: () -> Unit, openNotificationSettings: () -> Unit, setWatch: (Boolean) -> Unit
) = ScreenFrame("Settings", wide, back) {
 val action = Modifier.fillMaxWidth().heightIn(min = 52.dp)
 @Composable fun connection() {
  SettingsGroup {
   SettingsValue("Backend") { Text(address.removePrefix("https://"), color = DeskColors.muted, fontSize = 13.sp, fontFamily = GeistMono, textAlign = TextAlign.End) }
   SettingsDivider()
   SettingsValue("Status") {
    StateMark(if (connection.startsWith("Live")) DomainHealth.Healthy else DomainHealth.Unknown, 11.dp)
    Text(connection, color = DeskColors.muted, fontSize = 15.sp)
   }
   SettingsDivider()
   SettingsToggle("Alerts in the background", "", watch, setWatch)
  }
  DeskAction("Change backend", modifier = action, click = changeBackend)
  DeskAction("Android notifications ↗", modifier = action, click = openNotificationSettings)
 }
 @Composable fun display() = SettingsGroup {
  var start by remember { mutableIntStateOf(prefs.getInt("nightStart", 23)) }
  var end by remember { mutableIntStateOf(prefs.getInt("nightEnd", 7)) }
  SettingsHour("Night starts", start) { start = it; prefs.edit().putInt("nightStart", it).apply() }
  SettingsDivider()
  SettingsHour("Night ends", end) { end = it; prefs.edit().putInt("nightEnd", it).apply() }
  SettingsDivider()
  var wake by remember { mutableStateOf(prefs.getBoolean("wakeOnCritical", true)) }
  SettingsToggle("Wake for critical problems", "", wake) { wake = it; prefs.edit().putBoolean("wakeOnCritical", it).apply() }
  SettingsDivider()
  var automatic by remember { mutableStateOf(prefs.getBoolean("followRoomLight", true)) }
  SettingsToggle("Iris sets the brightness", "", automatic) { automatic = it; prefs.edit().putBoolean("followRoomLight", it).apply() }
  if (automatic) Box(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
   var level by remember { mutableIntStateOf(prefs.getInt("brightnessLevel", 0)) }
   val levels = listOf("Dimmer", "Normal", "Brighter")
   DeskSegments(levels, levels[level.coerceIn(-1, 1) + 1], { level = levels.indexOf(it) - 1; prefs.edit().putInt("brightnessLevel", level).apply() })
  }
 }
 val gap = Arrangement.spacedBy(12.dp)
 Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
  if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
   Column(Modifier.weight(1f), verticalArrangement = gap) { connection() }
   Column(Modifier.weight(1f), verticalArrangement = gap) { display() }
  } else Column(Modifier.fillMaxWidth(), verticalArrangement = gap) { connection(); display() }
 }
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(DeskColors.surface), content = content)

@Composable private fun SettingsDivider() = HorizontalDivider(color = Glance.line, modifier = Modifier.padding(horizontal = 14.dp))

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
private fun SettingsValue(label: String, value: @Composable RowScope.() -> Unit) {
 Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
  Text(label, color = DeskColors.text, fontSize = 15.sp)
  Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.End), content = value)
 }
}

/** An hour of the day. Equal hours mean no night view. */
@Composable
private fun SettingsHour(label: String, hour: Int, change: (Int) -> Unit) {
 Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
  Text(label, Modifier.weight(1f), color = DeskColors.text, fontSize = 15.sp)
  IconButton({ change((hour + 23) % 24) }, Modifier.size(48.dp).semantics { contentDescription = "$label earlier" }) { Text("−", color = DeskColors.blue, fontSize = 22.sp) }
  Text("%02d:00".format(hour), color = DeskColors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
  IconButton({ change((hour + 1) % 24) }, Modifier.size(48.dp).semantics { contentDescription = "$label later" }) { Text("+", color = DeskColors.blue, fontSize = 22.sp) }
 }
}

@Composable internal fun ImmersiveDialogWindow(){
 val view=LocalView.current
 DisposableEffect(view){val window=(view.parent as? DialogWindowProvider)?.window;if(window!=null){WindowCompat.setDecorFitsSystemWindows(window,false);window.attributes=window.attributes.apply{layoutInDisplayCutoutMode=android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES};WindowCompat.getInsetsController(window,view).apply{systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE;hide(WindowInsetsCompat.Type.systemBars())}};onDispose{}}
}
