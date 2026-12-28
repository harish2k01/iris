package dev.olympus.desk

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.indication
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ripple
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlinx.coroutines.delay
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Glance palette: always dark, tuned for an always-on panel read from a distance. */
internal object Glance {
    val ground = Color(0xFF0B0D10)
    val surface = Color(0xFF14181D)
    val line = Color(0xFF20262E)
    val text = Color(0xFFECEEF1)
    val muted = Color(0xFF9BA3AE)
    val faint = Color(0xFF6E7783)
    val ok = Color(0xFF3DD68C)
    val warn = Color(0xFFF5A524)
    val warnText = Color(0xFFF5C26B)
    val warnSurface = Color(0xFF2A2010)
    val crit = Color(0xFFFF6B5E)
    val info = Color(0xFF6FA8FF)
    val critText = Color(0xFFFF8A7E)
    val critSurface = Color(0xFF2A1412)
    val unknown = Color(0xFFC4CAD1)
    val night = Color(0xFF6A717B)
    val iris = Color(0xFF9D8CFF)
    val irisSurface = Color(0xFF262046)
    val irisText = Color(0xFFE4DEFF)
}

/** Night window: the glance drops to a dim clock between these hours. */
internal fun isNightHour(hour: Int, start: Int = 23, end: Int = 7): Boolean =
    if (start <= end) hour in start until end else hour >= start || hour < end

internal fun glanceHeadline(state: VerdictState): String = when (state.verdict) {
    Verdict.Calm -> "Healthy"
    Verdict.Unknown -> "Unknown"
    else -> if (state.incidents.size == 1) "1 needs you" else "${state.incidents.size} need you"
}

internal fun glanceAccent(verdict: Verdict) = when (verdict) {
    Verdict.Calm -> Glance.ok
    Verdict.Attention -> Glance.warnText
    Verdict.Critical -> Glance.critText
    Verdict.Unknown -> Glance.unknown
}

internal fun eventAge(event: LabEvent, now: java.time.Instant): String {
    val seconds = observationAgeSeconds(event.time.ifBlank { event.received }, now) ?: return ""
    return when {
        seconds < 60 -> "now"
        seconds < 3600 -> "${seconds / 60} min"
        seconds < 86_400 -> "${seconds / 3600} h"
        else -> "${seconds / 86_400} d"
    }
}

/** A green heart, or a dashed ring when nobody can say. [beat] is the heart's size, read while drawing. */
@Composable
private fun GlanceMark(verdict: Verdict, size: Dp, beat: () -> Float) {
    if (verdict == Verdict.Calm) Canvas(Modifier.size(size).graphicsLayer { scaleX = beat(); scaleY = beat() }) { drawPath(heartPath(this.size.minDimension), Glance.ok) }
    else Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        drawCircle(Glance.muted, radius = s * .44f, style = Stroke(width = s * .06f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(s * .12f, s * .1f))))
    }
}

private val podSuffix = Regex("-[a-z0-9]{6,10}-[a-z0-9]{5}$")

/** The incident in as few words as possible: pod hashes and alert names don't read from across a room. */
internal fun glanceTitle(event: LabEvent): String = when {
    event.title.startsWith("CrashLoopBackOff · ") -> event.title.substringAfter(" · ").replace(podSuffix, "") + " crash-looping"
    event.title == "KubePersistentVolumeFillingUp" -> "Volume filling up"
    event.id.startsWith("app:") && event.title.contains(" · ") -> argoTitle(event.title)
    else -> plainAlertName(incidentTitle(event))
}

/** "firefly-mcp · Healthy / OutOfSync" says "firefly-mcp out of sync"; health matters more than sync. */
private fun argoTitle(title: String): String {
    val app = title.substringBefore(" · ")
    val (health, sync) = title.substringAfter(" · ").split(" / ").let { it.first() to it.getOrElse(1) { "" } }
    return when {
        health.isNotBlank() && health != "Healthy" -> "$app ${health.lowercase()}"
        sync == "OutOfSync" -> "$app out of sync"
        else -> "$app needs a look"
    }
}

private val alertName = Regex("[A-Z][A-Za-z0-9]+")
private val alertWord = Regex("[A-Z0-9]+(?![a-z])|[A-Z][a-z0-9]+")

/** Alert names are one CamelCase word: "ArgoCDAppOutOfSync" reads "Argo CD app out of sync". */
internal fun plainAlertName(title: String): String {
    if (!alertName.matches(title)) return title
    val words = alertWord.findAll(title.removePrefix("Kube").ifEmpty { title }).map { it.value }.toList()
    if (words.size < 2) return title
    return words.mapIndexed { index, word -> if (index == 0 || word.length > 1 && word.all { it.isUpperCase() || it.isDigit() }) word else word.lowercase() }.joinToString(" ")
}

/** Severity mark: triangle for critical, square for warning, matching the ring. */
@Composable
internal fun SeverityDot(critical: Boolean, side: Dp = 14.dp) {
    Canvas(Modifier.size(side)) {
        if (critical) drawPath(Path().apply { moveTo(size.width / 2, 0f); lineTo(size.width, size.height * .92f); lineTo(0f, size.height * .92f); close() }, Glance.crit)
        else drawRoundRect(Glance.warn, Offset(size.width * .07f, size.height * .07f),
            androidx.compose.ui.geometry.Size(size.width * .86f, size.height * .86f), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
    }
}

/** Everything the glance draws, so the layouts can be rendered without a backend. */
internal data class GlanceModel(
    val clock: String, val date: String, val state: VerdictState, val health: Map<LabDomain, DomainHealth>,
    val ages: Map<String, String>, val later: List<String>, val stale: String,
    /** A firing problem is hidden by a snooze, so a calm verdict is not a fix. */
    val snoozed: Boolean = false
)

/** "firefly · on zeus": enough to know where to look. */
internal fun glancePlace(event: LabEvent): String {
    val node = event.node.takeIf { it.isNotBlank() && domainOf(event) in setOf(LabDomain.Nodes, LabDomain.Workloads, LabDomain.Storage) }
    return listOfNotNull(event.namespace.ifBlank { event.source }.takeIf(String::isNotBlank), node?.let { "on $it" }).joinToString(" · ")
}

@Composable
private fun ProblemRow(event: LabEvent, age: String, open: () -> Unit) {
    val critical = event.kind.equals("critical", ignoreCase = true)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (critical) Glance.critSurface else Glance.warnSurface)
            .clickable(role = Role.Button, onClickLabel = "Open problem", onClick = open).heightIn(min = 68.dp).padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SeverityDot(critical)
        Column(Modifier.weight(1f)) {
            Text(glanceTitle(event), color = Glance.text, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(glancePlace(event), color = if (critical) Color(0xFFE6B3AD) else Color(0xFFE3C79A), fontSize = 14.sp, lineHeight = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (age.isNotBlank()) Text(age, color = if (critical) Color(0xFFFFB3AB) else Glance.warnText, fontSize = 17.sp, maxLines = 1)
    }
}

/** The ring and the clock in it. Text scales with the ring, not with the system font size, so it always fits. [night] runs from day (0) to night (1). */
@Composable
private fun RingClock(clock: String, date: String, headline: String, health: Map<LabDomain, DomainHealth>, night: () -> Float, asleep: Boolean, side: Dp,
    glow: () -> Float, sweep: () -> Float, modifier: Modifier, open: () -> Unit) {
    val density = LocalDensity.current
    fun scaled(fraction: Float) = with(density) { (side * fraction).toSp() }
    val source = remember { MutableInteractionSource() }
    val dusk by remember(night) { derivedStateOf { night() > 0f } }
    val small = LocalTextStyle.current.copy(fontSize = scaled(.055f), lineHeight = scaled(.07f))
    Box(modifier.size(side).clickable(source, null, role = Role.Button, onClickLabel = "Open cluster", onClick = open), contentAlignment = Alignment.Center) {
        // The glow reaches past the circle, so only the touch is clipped to it.
        Box(Modifier.fillMaxSize().clip(CircleShape).indication(source, ripple()))
        IrisRing(health, Modifier.fillMaxSize(), night = night, glow = glow, sweep = sweep)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            RollingClock(clock, moving = !asleep, TextStyle(fontSize = scaled(.27f), lineHeight = scaled(.29f), letterSpacing = (-.02).em, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TabularNumbers)) {
                lerp(Glance.text, Glance.night, night())
            }
            // The date makes way for the verdict, which has nowhere else to be at night.
            Box(contentAlignment = Alignment.Center) {
                if (!asleep) BasicText(date, Modifier.graphicsLayer { alpha = (1 - night() * 2).coerceIn(0f, 1f) }, style = small, color = { Glance.muted }, maxLines = 1)
                if (dusk) BasicText(headline, Modifier.graphicsLayer { alpha = (night() * 2 - 1).coerceIn(0f, 1f) }, style = small, color = { Glance.night }, maxLines = 1)
            }
        }
    }
}

/** What the glance's ring becomes on the cluster screen. */
@Composable
internal fun MiniRing(clock: String, health: Map<LabDomain, DomainHealth>, modifier: Modifier) {
    val size = with(LocalDensity.current) { 13.dp.toSp() }
    Box(modifier.size(48.dp), contentAlignment = Alignment.Center) {
        IrisRing(health, Modifier.fillMaxSize(), bold = true)
        Text(clock, color = Glance.text, fontSize = size, lineHeight = size, letterSpacing = (-.02).em, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
            style = LocalTextStyle.current.copy(fontFeatureSettings = TabularNumbers))
    }
}

@Composable
private fun Headline(state: VerdictState, size: TextUnit, mark: Boolean, beat: () -> Float) = Row(
    Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
) {
    if (mark) GlanceMark(state.verdict, 52.dp, beat)
    Text(glanceHeadline(state), color = glanceAccent(state.verdict), fontSize = size, lineHeight = size * 1.1f, letterSpacing = (-.015).em, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
}

/** What can wait, in one line, or why the verdict can't be trusted. */
@Composable
private fun QuietLine(model: GlanceModel, align: TextAlign = TextAlign.Start) {
    if (model.stale.isBlank() && model.later.isEmpty()) return
    Text(if (model.stale.isNotBlank()) AnnotatedString(model.stale) else buildAnnotatedString {
        withStyle(SpanStyle(color = Glance.unknown, fontWeight = FontWeight.Medium)) { append("${model.later.size} can wait") }
        append(" · " + model.later.joinToString(", "))
    }, color = Glance.muted, fontSize = 16.sp, lineHeight = 23.sp, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** What the glance last said, kept while another screen is open, so a fix made there still gets its sweep. */
internal class GlanceMemory { var verdict: Verdict? = null }

/** How the glance is moving; the defaults are a still day. */
internal class GlanceMotion(val night: () -> Float = { 0f }, val dark: Boolean = false, val memory: GlanceMemory = GlanceMemory(), val ring: Modifier = Modifier, val arrival: () -> Float = { 1f }, val wake: () -> Unit = {})

/**
 * The glance. Landscape puts the ring beside the verdict; portrait stacks them. At night only the ring
 * stays, dim and in the middle, and a touch anywhere brings back the day.
 */
@Composable
internal fun GlanceContent(model: GlanceModel, wide: Boolean, shift: Dp, openProblem: (LabEvent) -> Unit, openCluster: () -> Unit, openSettings: () -> Unit, motion: GlanceMotion = GlanceMotion()) {
    // The glance is already sized for a distance; very large system text would only push the verdict off it.
    val density = LocalDensity.current
    val night = motion.night
    val asleep by remember(night) { derivedStateOf { night() >= 1f } }
    val verdict = model.state.verdict
    val pulse = rememberPulse(alive = verdict == Verdict.Calm && !motion.dark)
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(verdict) {
        val fixed = wasFixed(motion.memory.verdict, verdict, model.snoozed) && !motion.dark
        motion.memory.verdict = verdict
        sweep.snapTo(0f)
        if (fixed) sweep.animateTo(1f, tween(1200, 500))
    }
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f))) {
        val cutout = WindowInsets.displayCutout
        val direction = LocalLayoutDirection.current
        // A static picture burns into the panel, so all of it moves a little every minute.
        BoxWithConstraints(Modifier.fillMaxSize().drawBehind { if (night() > 0f) drawRect(lerp(Glance.ground, Color.Black, night())) }.windowInsetsPadding(cutout).offset(x = shift, y = -shift)) {
            val screen = maxWidth
            val ring = if (wide) minOf(maxHeight * .86f, maxWidth * .4f, 460.dp) else minOf(maxWidth * .8f, maxHeight * .4f, 420.dp)
            val left = if (wide) 32.dp else (maxWidth - ring) / 2
            val top = if (wide) (maxHeight - ring) / 2 else 72.dp
            val day = Modifier.graphicsLayer {
                alpha = (1 - night() * 1.6f).coerceIn(0f, 1f) * (motion.arrival() * 2 - 1).coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            if (!asleep) {
                if (wide) Verdicts(model, screen - ring, pulse, openProblem, wide = true, day.fillMaxSize().padding(start = 32.dp + ring + 36.dp, end = 28.dp, top = 22.dp, bottom = 22.dp))
                else Verdicts(model, screen, pulse, openProblem, wide = false, day.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 72.dp + ring + 28.dp, bottom = 24.dp))
                Box(day.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp).size(48.dp).clip(CircleShape).semantics { contentDescription = "Settings" }
                    .clickable(role = Role.Button, onClick = openSettings), contentAlignment = Alignment.Center) { LabGlyph("Sliders", Glance.faint, 22.dp, decorative = true) }
            }
            val nightSide = minOf(maxWidth, maxHeight, 460.dp) * .86f
            RingClock(model.clock, model.date, glanceHeadline(model.state), model.health, night, asleep, ring, { pulse.glow }, { sweep.value },
                Modifier.offset(left, top).graphicsLayer {
                    // Once the verdict is gone, to the middle of the whole screen, past the cutout that the day view avoids.
                    val part = FastOutSlowInEasing.transform(((night() - .6f) / .4f).coerceIn(0f, 1f))
                    translationX = part * ((screen / 2 - left - ring / 2).toPx() + (cutout.getRight(this, direction) - cutout.getLeft(this, direction)) / 2f)
                    translationY = part * ((this@BoxWithConstraints.maxHeight / 2 - top - ring / 2).toPx() + (cutout.getBottom(this) - cutout.getTop(this)) / 2f)
                    val scale = 1 + part * (nightSide / ring - 1)
                    scaleX = scale; scaleY = scale
                }.then(motion.ring), openCluster)
        }
        if (motion.dark) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Show the day view", role = Role.Button, onClick = motion.wake))
    }
}

/** The headline with the problems, or with what can wait. One gives way to the other; the numbers in them just change. */
@Composable
private fun Verdicts(model: GlanceModel, room: Dp, pulse: Pulse, openProblem: (LabEvent) -> Unit, wide: Boolean, modifier: Modifier) {
    var settled by remember { mutableStateOf(false) }
    val listed = remember { mutableSetOf<String>() }
    AnimatedContent(model, modifier, contentKey = { it.state.incidents.isEmpty() }, contentAlignment = if (wide) Alignment.CenterStart else Alignment.TopCenter, transitionSpec = {
        if (targetState.state.incidents.isEmpty()) fadeIn(tween(500, 700)) togetherWith (fadeOut(tween(350)) + slideOutHorizontally(tween(350)) { it / 4 })
        else fadeIn(tween(300, 550)) togetherWith fadeOut(tween(300))
    }, label = "verdict") { shown ->
        val problems = shown.state.incidents
        val arriving = transition.currentState != EnterExitState.Visible
        @Composable fun list(modifier: Modifier) = Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            problems.forEach { event ->
                key(event.id) {
                    val away = remember { Animatable(if (settled && event.id !in listed) 1f else 0f) }
                    // The first problem lets the ring and the headline go first.
                    LaunchedEffect(Unit) { if (away.value > 0f) away.animateTo(0f, tween(550, if (arriving) 800 else 550, FastOutSlowInEasing)) }
                    Box(Modifier.graphicsLayer { alpha = 1 - away.value; translationX = away.value * 90.dp.toPx() }) {
                        ProblemRow(event, shown.ages[event.id].orEmpty()) { openProblem(event) }
                    }
                }
            }
        }
        if (wide) Column(Modifier.padding(start = if (problems.isEmpty()) 12.dp else 0.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
            // Sized to the space so the verdict never runs under the settings button or off a narrow phone.
            Headline(shown.state, if (problems.isEmpty()) minOf(60f, (room.value - 170) / 6.4f).sp else 44.sp, mark = problems.isEmpty()) { pulse.beat.value }
            if (problems.isEmpty()) QuietLine(shown) else list(Modifier.weight(1f, fill = false))
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp)) {
            Headline(shown.state, 46.sp, mark = problems.isEmpty()) { pulse.beat.value }
            if (problems.isEmpty()) Spacer(Modifier.weight(1f)) else list(Modifier.fillMaxWidth().weight(1f))
            QuietLine(shown, TextAlign.Center)
        }
    }
    SideEffect { listed.clear(); listed.addAll(model.state.incidents.map { it.id }); settled = true }
}

internal fun currentHealth(now: java.time.Instant): Map<LabDomain, DomainHealth> {
    val confirmed = LabDomain.entries.filter { domain ->
        val signal = domain.signal ?: return@filter LiveRepository.certificates != null
        val age = LiveRepository.observedAt[signal]?.let { observationAgeSeconds(it, now) }
        LiveRepository.signals[signal] == true && classifyFreshness(age) != Freshness.Stale
    }.toSet()
    val active = LiveRepository.active.filterNot { Snoozes.isSnoozed(it) || isSettling(it, now) }
    return domainHealth(LiveRepository.state.startsWith("Live"), confirmed,
        active.filter { it.state == "Firing" && !isInformational(it.kind) }, active.filter { it.state == "Unknown" })
}

/** The time, updated as each minute starts. */
@Composable
internal fun rememberMinute(): ZonedDateTime {
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { now = ZonedDateTime.now(); delay(1000L * (60 - now.second).coerceIn(1, 60)) } }
    return now
}

internal fun clockText(time: ZonedDateTime): String = time.format(DateTimeFormatter.ofPattern("HH:mm"))

/** The always-on glance. The ring opens the cluster and a problem opens itself; there is nothing else to press but settings. */
@Composable
internal fun GlanceScreen(wide: Boolean, awake: Boolean, memory: GlanceMemory, ring: Modifier, arrival: () -> Float, wake: () -> Unit, openProblem: (LabEvent) -> Unit, openCluster: () -> Unit, openSettings: () -> Unit) {
    val now = rememberMinute()
    val state = currentVerdict()
    val prefs = LocalContext.current.getSharedPreferences("home-v3", 0)
    val instant = now.toInstant()
    val byClock = isNightByClock(prefs, now.hour)
    val dark = !awake && isNightNow(prefs, now.hour, state.verdict)
    val night = remember { Animatable(if (dark) 1f else 0f) }
    val lastByClock = remember { booleanArrayOf(byClock) }
    LaunchedEffect(dark, byClock) {
        val turned = lastByClock[0] != byClock
        lastByClock[0] = byClock
        val time = nightFadeMs(dark, turned, urgent = awake || state.verdict == Verdict.Critical)
        night.animateTo(if (dark) 1f else 0f, tween(time.toInt(), easing = LinearEasing))
    }
    val stale = when {
        state.verdict != Verdict.Unknown -> ""
        LiveRepository.state.startsWith("Live") -> "Some sources haven't reported"
        else -> observationAgeSeconds(LiveRepository.time, instant)?.let { "No data for ${formatObservationAge(it)}" } ?: "Can't reach the backend"
    }
    GlanceContent(
        GlanceModel(clockText(now), now.format(DateTimeFormatter.ofPattern("EEE d MMM")), state, currentHealth(instant), state.incidents.associate { it.id to eventAge(it, instant) },
            LiveRepository.later.map { it.title }, stale, snoozed = LiveRepository.active.any { it.state == "Firing" && !isInformational(it.kind) && Snoozes.isSnoozed(it) }),
        wide, ((now.minute % 5) - 2).dp, openProblem, openCluster, openSettings, GlanceMotion({ night.value }, dark, memory, ring, arrival, wake)
    )
}
