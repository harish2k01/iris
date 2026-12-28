package dev.olympus.desk

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.LabEvent
import dev.olympus.desk.data.Pairing
import kotlinx.coroutines.delay

private const val RETURN_TO_GLANCE_MS = 5 * 60_000L
private const val AWAKE_AT_NIGHT_MS = 60_000L

/**
 * Iris is the glance. A problem, the cluster and settings open on top of it, and Back (or five quiet
 * minutes) returns to it. A route is "problem:<id>", "cluster", "node:<name>" or "settings[/page]".
 */
@Composable
internal fun HomeApp(notificationId: String = "", notificationNonce: Long = 0) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("home-v3", 0) }
    var routes by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var selected by remember { mutableStateOf<LabEvent?>(null) }
    var connecting by rememberSaveable { mutableStateOf(Pairing.read(context) == null) }
    var lastTouch by remember { mutableLongStateOf(0L) }
    var touching by remember { mutableStateOf(false) }
    var awake by remember { mutableStateOf(false) }
    val memory = remember { GlanceMemory() }
    val route = routes.lastOrNull().orEmpty()
    // A screen that is still leaving can be tapped once more.
    fun open(next: String) { if (route != next) routes = routes + next }
    fun touched() { lastTouch = android.os.SystemClock.elapsedRealtime() }
    fun back() { routes = routes.dropLast(1); touched() }

    LaunchedEffect(notificationId, notificationNonce) {
        if (notificationId.isNotBlank()) routes = if (notificationId == "-inbox-") emptyList() else listOf("problem:$notificationId")
    }
    BackHandler(routes.isNotEmpty()) { back() }
    // Left alone, the phone goes back to being a display. Settings may be mid-edit, so it stays.
    LaunchedEffect(route, lastTouch, touching) {
        if (route.isNotEmpty() && !route.startsWith("settings") && !touching) { delay(RETURN_TO_GLANCE_MS); routes = emptyList() }
    }
    // A touch at night brings back the day view for a minute.
    LaunchedEffect(lastTouch, touching) {
        if (lastTouch == 0L) return@LaunchedEffect
        awake = true
        if (!touching) { delay(AWAKE_AT_NIGHT_MS); awake = false }
    }
    ScreenBrightness(prefs, glance = route.isEmpty() && !awake && !connecting)

    Box(Modifier.fillMaxSize().background(DeskColors.background).pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val pressed = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                if (pressed != touching) { touching = pressed; touched() }
            }
        }
    }) {
        val wide = wideWindow()
        RingScreens(route) { shown, ring, arrival -> when {
            shown.isEmpty() -> GlanceScreen(wide, awake, memory, ring, arrival, wake = ::touched,
                openProblem = { selected = it; open("problem:${it.id}") }, openCluster = { open("cluster") }, openSettings = { open("settings") })
            shown.startsWith("problem:") -> ProblemScreen(shown.substringAfter(':'), selected, ::back) { open("node:$it") }
            shown.startsWith("node:") -> NodeScreen(shown.substringAfter(':'), ::back)
            shown == "cluster" -> ClusterScreen(::back, ring, arrival) { open("node:$it") }
            else -> SettingsScreen(prefs, shown.substringAfter('/', ""), ::back) { open("settings/$it") }
        } }
    }
    if (connecting) ConnectScreen { connecting = false }
}

/** Every screen but the glance: Back, a title, and room for one thing on the right. */
@Composable
internal fun ScreenFrame(
    title: String, wide: Boolean, back: () -> Unit, mark: @Composable () -> Unit = {}, note: String = "",
    trailing: @Composable () -> Unit = {}, header: Modifier = Modifier, content: @Composable BoxScope.() -> Unit
) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = if (wide) 28.dp else 16.dp)) {
        Row(header.fillMaxWidth().padding(top = if (wide) 16.dp else 24.dp, bottom = 14.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(DeskColors.surface).semantics { contentDescription = "Back" }
                .clickable(role = Role.Button, onClick = back), contentAlignment = Alignment.Center) { LabGlyph("Back", Glance.unknown, 20.dp, decorative = true) }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                mark()
                Text(title, Modifier.weight(1f, fill = false).semantics { heading() }, color = DeskColors.text, fontSize = 25.sp, lineHeight = 30.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = if (wide) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (note.isNotBlank()) Text(note, color = DeskColors.muted, fontSize = 16.sp, maxLines = 1)
            }
            trailing()
        }
        Box(Modifier.weight(1f).fillMaxWidth(), content = content)
    }
}
