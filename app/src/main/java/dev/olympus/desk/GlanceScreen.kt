package dev.olympus.desk

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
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

private fun isCritical(event: LabEvent) = event.kind.equals("critical", ignoreCase = true)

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
    else -> incidentTitle(event)
}

/** How many incident cards fit under the verdict in [height] dp; the rest are counted in "+N more". */
internal fun incidentCardLimit(height: Float, fontScale: Float): Int =
    ((height - 12 - 84 * fontScale) / (24 + 48.5f * fontScale)).toInt().coerceIn(1, 3)

/** Severity mark: triangle for critical, square for warning, matching the ring. */
@Composable
internal fun SeverityDot(critical: Boolean, side: Dp = 14.dp) {
    Canvas(Modifier.size(side)) {
        if (critical) drawPath(Path().apply { moveTo(size.width / 2, 0f); lineTo(size.width, size.height * .92f); lineTo(0f, size.height * .92f); close() }, Glance.crit)
        else drawRoundRect(Glance.warn, Offset(size.width * .07f, size.height * .07f),
            androidx.compose.ui.geometry.Size(size.width * .86f, size.height * .86f), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
    }
}

/** One domain's headline figure; [value] is null when it hasn't been reported. */
internal data class DomainFigure(val domain: LabDomain, val value: String?, val suffix: String = "")

/** Everything the glance draws, so the layouts can be rendered without a backend. */
internal data class GlanceModel(
    val clock: String,
    val date: String,
    val cluster: String,
    val state: VerdictState,
    val sub: String,
    val health: Map<LabDomain, DomainHealth>,
    val figures: List<DomainFigure>,
    val ages: Map<String, String>,
    val later: List<String>,
    val live: Boolean,
    val liveText: String,
    val cpu: String,
    val memory: String
)

@Composable
private fun DomainTile(figure: DomainFigure, health: DomainHealth, modifier: Modifier) {
    val shape = RoundedCornerShape(14.dp)
    val unknown = health == DomainHealth.Unknown
    val value = figure.value ?: "—"
    Column(
        modifier.clip(shape)
            .then(if (unknown) Modifier.drawBehind {
                drawRoundRect(Color(0xFF4A535E), cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()),
                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
            } else Modifier.background(Glance.surface))
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .clearAndSetSemantics { contentDescription = "${figure.domain.label}: $value${figure.suffix}${if (unknown) ", unconfirmed" else ""}" },
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(figure.domain.label.uppercase(), color = Glance.muted, fontSize = 12.sp, letterSpacing = .5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
        Text(buildAnnotatedString {
            append(value)
            if (figure.value != null && figure.suffix.isNotEmpty()) {
                if (figure.suffix.startsWith("/")) withStyle(SpanStyle(color = Glance.faint)) { append(figure.suffix) }
                else withStyle(SpanStyle(color = Glance.muted, fontSize = 14.sp, fontWeight = FontWeight.Medium)) { append(figure.suffix) }
            }
        }, color = if (unknown) Glance.muted else Glance.text, fontSize = 30.sp, lineHeight = 34.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, style = LocalTextStyle.current.copy(fontFeatureSettings = TabularNumbers))
    }
}

@Composable
private fun DomainTiles(model: GlanceModel, columns: Int, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        model.figures.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { DomainTile(it, model.health[it.domain] ?: DomainHealth.Unknown, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun IncidentCard(event: LabEvent, age: String, large: Boolean, open: () -> Unit) {
    val critical = isCritical(event)
    val where = listOf(event.node, event.kind.lowercase()).filter(String::isNotBlank).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (critical) Glance.critSurface else Glance.warnSurface)
            .clickable(role = Role.Button, onClickLabel = "Open incident", onClick = open)
            .padding(horizontal = 18.dp, vertical = if (large) 14.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SeverityDot(critical)
        Column(Modifier.weight(1f)) {
            Text(glanceTitle(event), color = Glance.text, fontSize = if (large) 22.sp else 19.sp, lineHeight = if (large) 28.sp else 24.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (event.namespace.isNotBlank() || where.isNotBlank()) Text(buildAnnotatedString {
                if (event.namespace.isNotBlank()) {
                    withStyle(SpanStyle(fontFamily = GeistMono, fontSize = 13.sp)) { append(event.namespace) }
                    if (where.isNotBlank()) append(" · ")
                }
                append(where)
            }, color = if (critical) Color(0xFFE6B3AD) else Color(0xFFE3C79A), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (age.isNotBlank()) Text(age, color = if (critical) Color(0xFFFFB3AB) else Glance.warnText, fontSize = 20.sp, maxLines = 1)
    }
}

/** The clock inside the ring. Text scales with the ring, not with the system font size, so it always fits. */
@Composable
private fun RingClock(model: GlanceModel, side: Dp) {
    val density = LocalDensity.current
    fun scaled(fraction: Float) = with(density) { (side * fraction).toSp() }
    val affected = model.health.filterValues { it == DomainHealth.Warning || it == DomainHealth.Critical }.keys.map { it.label }
    val below = when {
        affected.isEmpty() -> model.date
        affected.size <= 2 -> affected.joinToString(" · ")
        else -> "${affected.first()} +${affected.size - 1}"
    }
    Box(Modifier.size(side), contentAlignment = Alignment.Center) {
        IrisRing(model.health, night = false, Modifier.fillMaxSize())
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (model.cluster.isNotBlank()) Text(model.cluster, color = Glance.iris, fontSize = scaled(.047f), lineHeight = scaled(.06f), fontWeight = FontWeight.Medium, maxLines = 1)
            Text(model.clock, color = Glance.text, fontSize = scaled(.27f), lineHeight = scaled(.29f), letterSpacing = (-.02).em, fontWeight = FontWeight.SemiBold,
                maxLines = 1, softWrap = false, style = LocalTextStyle.current.copy(fontFeatureSettings = TabularNumbers))
            Text(below, color = Glance.muted, fontSize = scaled(.055f), lineHeight = scaled(.07f), maxLines = 1)
        }
    }
}

@Composable
private fun VerdictLine(model: GlanceModel, headSize: TextUnit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        GlanceMark(model.state.verdict, 44.dp)
        Column {
            Text(glanceHeadline(model.state), color = glanceAccent(model.state.verdict), fontSize = headSize, fontWeight = FontWeight.Bold,
                lineHeight = headSize * 1.1f, maxLines = 1, softWrap = false)
            Text(model.sub, color = Glance.muted, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Incidents(model: GlanceModel, max: Int, open: (LabEvent) -> Unit) {
    val incidents = model.state.incidents
    Column(verticalArrangement = Arrangement.spacedBy(if (incidents.size <= 2) 12.dp else 8.dp)) {
        incidents.take(max).forEach { IncidentCard(it, model.ages[it.id].orEmpty(), incidents.size <= 2) { open(it) } }
        val more = (incidents.size - max).takeIf { it > 0 }?.let { "+$it more" }
        if (more != null || model.later.isNotEmpty()) Text(buildAnnotatedString {
            if (more != null) withStyle(SpanStyle(color = Glance.unknown, fontWeight = FontWeight.SemiBold)) { append(more) }
            if (more != null && model.later.isNotEmpty()) append("   ")
            if (model.later.isNotEmpty()) {
                withStyle(SpanStyle(color = Glance.unknown, fontWeight = FontWeight.SemiBold)) { append("Later") }
                append(" · " + model.later.take(2).joinToString(" · "))
            }
        }, color = Glance.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun LiveStrip(model: GlanceModel, wide: Boolean) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Glance.line))
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp))
                .then(if (model.live) Modifier.background(Glance.ok) else Modifier.border(1.5.dp, Glance.muted, RoundedCornerShape(4.dp))))
            Text(model.liveText, color = Glance.muted, fontSize = 14.sp, maxLines = 1)
        }
        if (wide && model.live) {
            if (model.state.incidents.isEmpty()) {
                StripFigure("CPU", model.cpu)
                StripFigure("Memory", model.memory)
            } else model.figures.filter { it.suffix.startsWith("/") && it.value != null }.forEach { StripFigure(it.domain.label, it.value + it.suffix) }
        }
        if (model.later.isNotEmpty()) Text("${model.later.size} for later", color = Glance.muted, fontSize = 14.sp, maxLines = 1)
        Spacer(Modifier.weight(1f))
        Text("iris", color = Glance.iris, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .5.sp)
    }
}

@Composable
private fun StripFigure(label: String, value: String) {
    Text(buildAnnotatedString {
        append("$label ")
        withStyle(SpanStyle(color = Glance.text, fontWeight = FontWeight.SemiBold)) { append(value) }
    }, color = Glance.muted, fontSize = 14.sp, maxLines = 1)
}

/** The day glance. Landscape puts the ring beside the verdict; portrait stacks them. */
@Composable
internal fun GlanceContent(model: GlanceModel, wide: Boolean, shift: Dp, openIncident: (LabEvent) -> Unit, openAttention: () -> Unit) {
    // The glance is already sized for a distance; very large system text would only push figures off it.
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f))) {
        GlanceLayout(model, wide, shift, openIncident, openAttention)
    }
}

@Composable
private fun GlanceLayout(model: GlanceModel, wide: Boolean, shift: Dp, openIncident: (LabEvent) -> Unit, openAttention: () -> Unit) {
    val calm = model.state.incidents.isEmpty()
    Column(
        Modifier.fillMaxSize().background(Glance.ground)
            .clickable(role = Role.Button, onClickLabel = "Open attention list", onClick = openAttention)
            .windowInsetsPadding(WindowInsets.displayCutout)
            .offset(x = shift, y = -shift)
            .padding(start = if (wide) 28.dp else 22.dp, end = if (wide) 28.dp else 22.dp, top = if (wide) 20.dp else 36.dp, bottom = 14.dp)
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (wide) {
                val ring = minOf(maxHeight - 12.dp, maxWidth * .4f, 420.dp)
                val available = maxHeight.value
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                    RingClock(model, ring)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (calm) 20.dp else 12.dp)) {
                        VerdictLine(model, if (calm) 46.sp else if (model.state.incidents.size <= 2) 42.sp else 36.sp)
                        if (calm) DomainTiles(model, 3) else Incidents(model, incidentCardLimit(available, LocalDensity.current.fontScale), openIncident)
                    }
                }
            } else {
                val ring = minOf(maxWidth, maxHeight * if (calm) .4f else .36f, 420.dp)
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    RingClock(model, ring)
                    VerdictLine(model, 42.sp)
                    if (calm) DomainTiles(model, 2) else Incidents(model, 3, openIncident)
                }
            }
        }
        LiveStrip(model, wide)
    }
}

/** The night view: black, a faint ring and a dim clock, at the lowest backlight. */
@Composable
internal fun NightGlance(clock: String, state: VerdictState, health: Map<LabDomain, DomainHealth>, modifier: Modifier, wake: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).clickable(role = Role.Button, onClickLabel = "Open attention list", onClick = wake),
        contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight, 460.dp) * .86f
        val density = LocalDensity.current
        Box(modifier.size(side), contentAlignment = Alignment.Center) {
            IrisRing(health, night = true, Modifier.fillMaxSize())
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(side * .02f)) {
                Text(clock, color = Glance.night, fontSize = with(density) { (side * .29f).toSp() }, lineHeight = with(density) { (side * .3f).toSp() },
                    letterSpacing = (-.02).em, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = TabularNumbers))
                Text(glanceHeadline(state), color = Glance.night, fontSize = with(density) { (side * .055f).toSp() })
            }
        }
    }
}

private fun domainFigures(now: java.time.Instant): List<DomainFigure> {
    val nodes = LiveRepository.nodes
    val apps = LiveRepository.services
    val volumes = LiveRepository.backupVolumes
    val pool = LiveRepository.storagePool
    val filling = LiveRepository.later.count { it.kind == "volume" }
    val days = LiveRepository.certificates?.let { daysUntil(it.nextExpiry, now) }
    return listOf(
        DomainFigure(LabDomain.Nodes, nodes.takeIf { it.isNotEmpty() }?.count { it.ready }?.toString(), "/${nodes.size}"),
        DomainFigure(LabDomain.Apps, apps.takeIf { it.isNotEmpty() }?.count { it.health == "Healthy" && it.sync == "Synced" }?.toString(), "/${apps.size}"),
        DomainFigure(LabDomain.Workloads, LiveRepository.restarts24h?.toString(), if (LiveRepository.restarts24h == 1) " restart" else " restarts"),
        DomainFigure(LabDomain.Services, LiveRepository.monitorsUp?.toString(), "/${LiveRepository.monitorsTotal ?: "—"}"),
        if (filling > 0) DomainFigure(LabDomain.Storage, filling.toString(), " filling")
        else if (pool != null) DomainFigure(LabDomain.Storage, pool.percent.toString(), "% used")
        else DomainFigure(LabDomain.Storage, volumes?.toString(), if (volumes == 1) " volume" else " volumes"),
        DomainFigure(LabDomain.Certificates, days?.toString(), if (days == 1L) " day" else " days")
    )
}

/** Whole days until an RFC 3339 time, or null when it can't be read. */
internal fun daysUntil(timestamp: String, now: java.time.Instant): Long? =
    runCatching { java.time.Duration.between(now, java.time.Instant.parse(timestamp)).toDays().coerceAtLeast(0) }.getOrNull()

/** "olympus" from https://olympus.example.com; blank for an IP address. */
internal fun clusterName(address: String?): String {
    val host = address?.let { runCatching { java.net.URI(it).host }.getOrNull() } ?: return ""
    return if (host.contains(':') || host.all { it.isDigit() || it == '.' }) "" else host.substringBefore('.')
}

internal fun currentHealth(now: java.time.Instant): Map<LabDomain, DomainHealth> {
    val confirmed = LabDomain.entries.filter { domain ->
        val signal = domain.signal ?: return@filter LiveRepository.certificates != null
        val age = LiveRepository.observedAt[signal]?.let { observationAgeSeconds(it, now) }
        LiveRepository.signals[signal] == true && classifyFreshness(age) != Freshness.Stale
    }.toSet()
    val active = LiveRepository.active.filterNot { Snoozes.isSnoozed(it) }
    return domainHealth(LiveRepository.state.startsWith("Live"), confirmed,
        active.filter { it.state == "Firing" && !isInformational(it.kind) }, active.filter { it.state == "Unknown" })
}

/**
 * The always-on glance. Landscape is the primary layout (Redmi Note 7 on its side, ~851×393 dp).
 * Tapping an incident opens it; tapping elsewhere opens Attention.
 */
@Composable
internal fun GlanceScreen(wide: Boolean, nightEnabled: Boolean, openIncident: (LabEvent) -> Unit, openAttention: () -> Unit) {
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { now = ZonedDateTime.now(); delay(1000L * (60 - now.second).coerceIn(1, 60)) } }
    val state = currentVerdict()
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("home-v3", 0)
    val shift = if (prefs.getBoolean("burnIn", true)) ((now.minute % 5) - 2).dp else 0.dp
    val wakeOnCritical = prefs.getBoolean("wakeOnCritical", true)
    val night = nightEnabled && isNightHour(now.hour, prefs.getInt("nightStart", 23), prefs.getInt("nightEnd", 7)) && !(wakeOnCritical && state.verdict == Verdict.Critical)
    val instant = now.toInstant()
    val activity = androidx.activity.compose.LocalActivity.current
    // At night the panel drops to near-minimum backlight; a critical incident ends night mode and restores it.
    val roomLux = if (prefs.getBoolean("followRoomLight", true) && !night) rememberRoomLux() else null
    val brightness = if (night) 0.01f else roomLux?.let(::brightnessForLux) ?: -1f
    DisposableEffect(brightness, activity) {
        val window = activity?.window
        window?.attributes = window?.attributes?.apply { screenBrightness = brightness }
        onDispose { window?.attributes = window?.attributes?.apply { screenBrightness = -1f } }
    }
    val clock = now.format(DateTimeFormatter.ofPattern("HH:mm"))
    val health = currentHealth(instant)
    if (night) {
        NightGlance(clock, state, health, Modifier.offset(x = shift, y = -shift), openAttention)
        return
    }
    val live = LiveRepository.state.startsWith("Live")
    val dataAge = observationAgeSeconds(LiveRepository.time, instant)
    val sub = when (state.verdict) {
        Verdict.Calm -> "Nothing needs you"
        Verdict.Unknown -> if (live) "Some sources unconfirmed" else dataAge?.let { "No data for ${formatObservationAge(it)}" } ?: "Can't reach the backend"
        else -> {
            val crit = state.incidents.count(::isCritical)
            listOfNotNull(crit.takeIf { it > 0 }?.let { "$it critical" },
                (state.incidents.size - crit).takeIf { it > 0 }?.let { "$it warning" }).joinToString(" · ")
        }
    }
    fun percent(value: Float?) = value?.let { "${it.toInt()}%" } ?: "—"
    val cluster = remember { clusterName(context.getSharedPreferences("pairing", 0).getString("url", null)) }
    GlanceContent(
        GlanceModel(
            clock = clock, date = now.format(DateTimeFormatter.ofPattern("EEE d MMM")), cluster = cluster, state = state, sub = sub, health = health,
            figures = domainFigures(instant), ages = state.incidents.associate { it.id to eventAge(it, instant) },
            later = LiveRepository.later.map { it.title }, live = live,
            liveText = if (live) "Live" else if (dataAge != null) "Offline · last known figures" else LiveRepository.state,
            cpu = percent(LiveRepository.cpuPercent), memory = percent(LiveRepository.memoryPercent)
        ),
        wide, shift, openIncident, openAttention
    )
}

/** Backlight for the room: dim in a dark room, system auto in a bright one. */
internal fun brightnessForLux(lux: Float): Float = when {
    lux < 5f -> 0.04f
    lux < 50f -> 0.15f
    lux < 300f -> 0.4f
    else -> -1f
}

/** Ambient light in lux from the phone's light sensor, smoothed; null when the phone has none. */
@Composable
private fun rememberRoomLux(): Float? {
    val context = androidx.compose.ui.platform.LocalContext.current
    var lux by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(context) {
        val manager = context.getSystemService(android.content.Context.SENSOR_SERVICE) as android.hardware.SensorManager
        val sensor = manager.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT)
        val listener = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(event: android.hardware.SensorEvent) {
                val reading = event.values[0]
                lux = lux?.let { it * 0.8f + reading * 0.2f } ?: reading
            }
            override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) {}
        }
        if (sensor != null) manager.registerListener(listener, sensor, android.hardware.SensorManager.SENSOR_DELAY_NORMAL)
        onDispose { manager.unregisterListener(listener) }
    }
    return lux
}
