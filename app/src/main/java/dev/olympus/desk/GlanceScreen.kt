package dev.olympus.desk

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
    Verdict.Calm -> "All clear"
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

@Composable
private fun GlanceMark(verdict: Verdict, size: Dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        when (verdict) {
            Verdict.Calm -> {
                drawCircle(Color(0xFF123526))
                drawPath(Path().apply {
                    moveTo(s * .29f, s * .52f); lineTo(s * .42f, s * .65f); lineTo(s * .71f, s * .35f)
                }, Glance.ok, style = Stroke(width = s * .09f))
            }
            Verdict.Unknown -> drawCircle(Glance.muted, radius = s * .44f,
                style = Stroke(width = s * .06f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(s * .12f, s * .1f))))
            else -> {
                val color = if (verdict == Verdict.Critical) Glance.crit else Glance.warn
                drawPath(Path().apply { moveTo(s / 2, s * .1f); lineTo(s * .94f, s * .88f); lineTo(s * .06f, s * .88f); close() }, color)
                drawLine(Glance.ground, Offset(s / 2, s * .38f), Offset(s / 2, s * .6f), strokeWidth = s * .08f)
                drawCircle(Glance.ground, radius = s * .055f, center = Offset(s / 2, s * .73f))
            }
        }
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
    val ages: Map<String, String>, val later: List<String>, val stale: String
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

/** The ring and the clock in it. Text scales with the ring, not with the system font size, so it always fits. */
@Composable
private fun RingClock(clock: String, below: String, health: Map<LabDomain, DomainHealth>, night: Boolean, side: Dp, modifier: Modifier = Modifier, open: (() -> Unit)? = null) {
    val density = LocalDensity.current
    fun scaled(fraction: Float) = with(density) { (side * fraction).toSp() }
    Box(modifier.size(side).clip(CircleShape).then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Open cluster", onClick = open)), contentAlignment = Alignment.Center) {
        IrisRing(health, night, Modifier.fillMaxSize())
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(clock, color = if (night) Glance.night else Glance.text, fontSize = scaled(.27f), lineHeight = scaled(.29f), letterSpacing = (-.02).em,
                fontWeight = if (night) FontWeight.Medium else FontWeight.SemiBold, maxLines = 1, softWrap = false, style = LocalTextStyle.current.copy(fontFeatureSettings = TabularNumbers))
            Text(below, color = if (night) Glance.night else Glance.muted, fontSize = scaled(.055f), lineHeight = scaled(.07f), maxLines = 1)
        }
    }
}

@Composable
private fun Headline(state: VerdictState, size: TextUnit, mark: Boolean) = Row(
    Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
) {
    if (mark) GlanceMark(state.verdict, 52.dp)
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

/** The day glance. Landscape puts the ring beside the verdict; portrait stacks them. */
@Composable
internal fun GlanceContent(model: GlanceModel, wide: Boolean, shift: Dp, openProblem: (LabEvent) -> Unit, openCluster: () -> Unit, openSettings: () -> Unit) {
    // The glance is already sized for a distance; very large system text would only push the verdict off it.
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f))) {
        val problems = model.state.incidents
        BoxWithConstraints(Modifier.fillMaxSize().background(Glance.ground).windowInsetsPadding(WindowInsets.displayCutout).offset(x = shift, y = -shift)) {
            val screen = maxWidth
            val ring = if (wide) minOf(maxHeight * .86f, maxWidth * .4f, 460.dp) else minOf(maxWidth * .8f, maxHeight * .4f, 420.dp)
            @Composable fun list(modifier: Modifier) = Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                problems.forEach { ProblemRow(it, model.ages[it.id].orEmpty()) { openProblem(it) } }
            }
            if (wide) Row(Modifier.fillMaxSize().padding(start = 32.dp, end = 28.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (problems.isEmpty()) 48.dp else 36.dp)) {
                RingClock(model.clock, model.date, model.health, night = false, ring, open = openCluster)
                Column(Modifier.weight(1f).padding(vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    // Sized to the space so "All clear" never runs under the settings button or off a narrow phone.
                    Headline(model.state, if (problems.isEmpty()) minOf(60f, (screen.value - ring.value - 170) / 6.4f).sp else 44.sp, mark = problems.isEmpty())
                    if (problems.isEmpty()) QuietLine(model) else list(Modifier.weight(1f, fill = false))
                }
            } else Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 72.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp)) {
                RingClock(model.clock, model.date, model.health, night = false, ring, open = openCluster)
                Headline(model.state, 46.sp, mark = problems.isEmpty())
                if (problems.isEmpty()) Spacer(Modifier.weight(1f)) else list(Modifier.fillMaxWidth().weight(1f))
                QuietLine(model, TextAlign.Center)
            }
            Box(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp).size(48.dp).clip(CircleShape).semantics { contentDescription = "Settings" }
                .clickable(role = Role.Button, onClick = openSettings), contentAlignment = Alignment.Center) { LabGlyph("Sliders", Glance.faint, 22.dp, decorative = true) }
        }
    }
}

/** The night view: black, a faint ring and a dim clock, at the lowest backlight. A touch brings back the day view. */
@Composable
internal fun NightGlance(clock: String, state: VerdictState, health: Map<LabDomain, DomainHealth>, modifier: Modifier, wake: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Show the day view", role = Role.Button, onClick = wake),
        contentAlignment = Alignment.Center) {
        RingClock(clock, glanceHeadline(state), health, night = true, minOf(maxWidth, maxHeight, 460.dp) * .86f, modifier)
    }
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

/** The always-on glance. The ring opens the cluster and a problem opens itself; there is nothing else to press but settings. */
@Composable
internal fun GlanceScreen(wide: Boolean, awake: Boolean, wake: () -> Unit, openProblem: (LabEvent) -> Unit, openCluster: () -> Unit, openSettings: () -> Unit) {
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { now = ZonedDateTime.now(); delay(1000L * (60 - now.second).coerceIn(1, 60)) } }
    val state = currentVerdict()
    val prefs = LocalContext.current.getSharedPreferences("home-v3", 0)
    // A static picture burns into the panel, so it moves a little every minute.
    val shift = ((now.minute % 5) - 2).dp
    val instant = now.toInstant()
    val clock = now.format(DateTimeFormatter.ofPattern("HH:mm"))
    val health = currentHealth(instant)
    if (!awake && isNightNow(prefs, now.hour, state.verdict)) {
        NightGlance(clock, state, health, Modifier.offset(x = shift, y = -shift), wake)
        return
    }
    val stale = when {
        state.verdict != Verdict.Unknown -> ""
        LiveRepository.state.startsWith("Live") -> "Some sources haven't reported"
        else -> observationAgeSeconds(LiveRepository.time, instant)?.let { "No data for ${formatObservationAge(it)}" } ?: "Can't reach the backend"
    }
    GlanceContent(
        GlanceModel(clock, now.format(DateTimeFormatter.ofPattern("EEE d MMM")), state, health, state.incidents.associate { it.id to eventAge(it, instant) }, LiveRepository.later.map { it.title }, stale),
        wide, shift, openProblem, openCluster, openSettings
    )
}
