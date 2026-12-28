package dev.olympus.desk

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.olympus.desk.data.LabEvent
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The areas the glance reports on, in ring order: clockwise from the top. */
internal enum class LabDomain(val label: String, val signal: String?) {
    Nodes("Nodes", "Nodes"),
    Apps("Apps", "Argo CD"),
    Workloads("Workloads", "Workloads"),
    Services("Services", "Uptime Kuma"),
    Storage("Storage", "Prometheus"),
    Certificates("Certificates", null)
}

internal enum class DomainHealth { Healthy, Warning, Critical, Unknown }

/** Backend incident IDs carry their origin; alerts are placed by name. */
internal fun domainOf(event: LabEvent): LabDomain {
    when (event.id.substringBefore(':')) {
        "node" -> return LabDomain.Nodes
        "app" -> return LabDomain.Apps
        "monitor" -> return LabDomain.Services
        "crashloop" -> return LabDomain.Workloads
    }
    val name = event.labels["alertname"] ?: event.title
    fun has(vararg words: String) = words.any { name.contains(it, ignoreCase = true) }
    return when {
        has("certificate", "certmanager") -> LabDomain.Certificates
        has("persistentvolume", "longhorn", "volume") -> LabDomain.Storage
        has("argo") -> LabDomain.Apps
        name.startsWith("Node") || name.startsWith("KubeNode") || name.startsWith("Kubelet") -> LabDomain.Nodes
        else -> LabDomain.Workloads
    }
}

/**
 * Health per domain. A firing incident always shows. Otherwise a domain is healthy only when its
 * source is confirmed and nothing in it is unconfirmed.
 */
internal fun domainHealth(
    live: Boolean,
    confirmed: Set<LabDomain>,
    firing: List<LabEvent>,
    unconfirmed: List<LabEvent>
): Map<LabDomain, DomainHealth> {
    val problems = firing.groupBy(::domainOf)
    val doubtful = unconfirmed.map(::domainOf).toSet()
    return LabDomain.entries.associateWith { domain ->
        val incidents = problems[domain].orEmpty()
        when {
            !live -> DomainHealth.Unknown
            incidents.any { it.kind.equals("critical", ignoreCase = true) } -> DomainHealth.Critical
            incidents.isNotEmpty() -> DomainHealth.Warning
            domain !in confirmed || domain in doubtful -> DomainHealth.Unknown
            else -> DomainHealth.Healthy
        }
    }
}

internal fun ringDescription(health: Map<LabDomain, DomainHealth>): String {
    val notable = health.filterValues { it != DomainHealth.Healthy }
    return if (notable.isEmpty()) "All areas healthy"
    else notable.entries.joinToString(", ") { "${it.key.label} ${it.value.name.lowercase()}" }
}

/** One arc as it is drawn now: [swell] runs from thin (0) to a problem's width (1); [mark] is the problem whose shape it carries. */
internal class ArcLook(val state: DomainHealth, val swell: Float, val color: Color, val mark: DomainHealth)

private fun isProblem(state: DomainHealth) = state == DomainHealth.Warning || state == DomainHealth.Critical

private fun dayColor(state: DomainHealth, quiet: Boolean) = when (state) {
    DomainHealth.Healthy -> if (quiet) Color(0xFF2C6B4C) else Glance.ok
    DomainHealth.Warning -> Glance.warn
    DomainHealth.Critical -> Glance.crit
    DomainHealth.Unknown -> Color(0xFF8A939E)
}

private fun nightColor(state: DomainHealth) = when (state) {
    DomainHealth.Healthy -> Color(0xFF1C3A2B)
    DomainHealth.Warning -> Color(0xFF5C4212)
    DomainHealth.Critical -> Color(0xFF7A332C)
    DomainHealth.Unknown -> Color(0xFF343A42)
}

/** A problem's arc swells a touch past its size before it settles. */
private val swellEasing = CubicBezierEasing(.3f, 1.5f, .6f, 1f)

/**
 * Six arcs round the clock. Healthy arcs are thin, problems are thick with a triangle (critical) or
 * square (warning), and unknown arcs are dashed, so state never rests on colour alone.
 * [night], [glow] and [sweep] are read while drawing, so they can change without recomposing.
 */
@Composable
internal fun IrisRing(health: Map<LabDomain, DomainHealth>, modifier: Modifier = Modifier, bold: Boolean = false,
    night: () -> Float = { 0f }, glow: () -> Float = { 0f }, sweep: () -> Float = { 0f }) {
    val description = ringDescription(health)
    val quiet = health.values.any(::isProblem)
    val arcs = LabDomain.entries.map { domain ->
        val state = health[domain] ?: DomainHealth.Unknown
        val swell = animateFloatAsState(if (isProblem(state)) 1f else 0f, tween(550, easing = swellEasing), label = "swell")
        val color = animateColorAsState(dayColor(state, quiet), tween(450), label = "arc")
        // An arc that heals keeps its mark while it shrinks.
        val mark = remember { arrayOf(state) }
        if (isProblem(state)) mark[0] = state
        Triple(state, swell to color, mark)
    }
    Canvas(modifier.semantics { contentDescription = description }) {
        val dark = night()
        drawGlow(glow() * (1 - dark))
        drawIrisRing(arcs.map { (state, look, mark) -> ArcLook(state, look.first.value, look.second.value, mark[0]) }, dark, bold)
        drawSweep(sweep())
    }
}

/** The ring as it stands, for pictures that don't move. [bold] is for small sizes, where the glance's proportions would be hairlines. */
internal fun DrawScope.drawIrisRing(health: Map<LabDomain, DomainHealth>, bold: Boolean = false) {
    val quiet = health.values.any(::isProblem)
    drawIrisRing(LabDomain.entries.map { val state = health[it] ?: DomainHealth.Unknown; ArcLook(state, if (isProblem(state)) 1f else 0f, dayColor(state, quiet), state) }, 0f, bold)
}

private fun DrawScope.drawIrisRing(arcs: List<ArcLook>, night: Float, bold: Boolean) {
    val side = size.minDimension
    val thin = side * lerp(if (bold) .07f else .034f, .018f, night)
    val thick = side * lerp(if (bold) .12f else .07f, .034f, night)
    val radius = (side - side * if (bold) .12f else .07f) / 2
    val origin = Offset(center.x - radius, center.y - radius)
    arcs.forEachIndexed { index, arc ->
        val dashed = arc.state == DomainHealth.Unknown
        val width = lerp(thin, thick, arc.swell)
        // Round caps reach past the arc's ends; shorten it so every gap looks the same.
        val cap = if (dashed) 0f else (width / 2 / radius * 180 / PI).toFloat()
        val start = -90f + index * 60f + GAP_DEGREES / 2 + cap
        val sweep = 60f - GAP_DEGREES - 2 * cap
        // An odd number of equal steps starts and ends each unknown arc on a full dash.
        val dash = (sweep * PI / 180 * radius / 13).toFloat()
        drawArc(
            lerp(arc.color, nightColor(arc.state), night), start, sweep, useCenter = false, topLeft = origin, size = Size(radius * 2, radius * 2),
            style = Stroke(width, cap = if (dashed) StrokeCap.Butt else StrokeCap.Round,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(dash, dash)) else null)
        )
        val shown = (arc.swell * 2 - 1).coerceIn(0f, 1f) * (1 - night)
        if (shown > 0 && !bold) {
            val angle = (-60 + index * 60) * PI / 180
            val at = Offset(center.x + radius * cos(angle).toFloat(), center.y + radius * sin(angle).toFloat())
            val half = side * .02f
            if (arc.mark == DomainHealth.Critical) drawPath(Path().apply {
                moveTo(at.x, at.y - half * 1.15f); lineTo(at.x + half * 1.2f, at.y + half); lineTo(at.x - half * 1.2f, at.y + half); close()
            }, Color(0xFF2A0C09), alpha = shown)
            else drawRect(Color(0xFF2A1C05), Offset(at.x - half, at.y - half), Size(half * 2, half * 2), alpha = shown)
        }
    }
}

/** A soft halo round a healthy ring: thin layers rather than a blur, which is expensive on an old phone. */
private fun DrawScope.drawGlow(strength: Float) {
    if (strength <= .01f) return
    val side = size.minDimension
    // Each layer is too faint to show an edge of its own.
    for (layer in 1..GLOW_LAYERS) drawCircle(Glance.ok, side * .465f, style = Stroke(side * (.03f + .08f * layer / GLOW_LAYERS)), alpha = .035f * strength)
}

/** One turn of light, for a problem that was fixed. */
private fun DrawScope.drawSweep(progress: Float) {
    if (progress <= 0f || progress >= 1f) return
    val radius = size.minDimension * .465f
    val fade = minOf(1f, progress * 6, (1 - progress) * 6)
    val head = -90f + progress * 360f
    for (step in 0..4) drawArc(lerp(Glance.ok, Color.White, step / 4f), head - 62f + step * 13f, 62f - step * 13f, useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius), size = Size(radius * 2, radius * 2), alpha = (.3f + step * .15f) * fade,
        style = Stroke(size.minDimension * .036f, cap = StrokeCap.Round))
}

private const val GLOW_LAYERS = 14
private const val GAP_DEGREES = 5f

/** The ring's shapes at row size: circle healthy, square warning, triangle critical, dashed ring unknown. */
@Composable
internal fun StateMark(state: DomainHealth, side: androidx.compose.ui.unit.Dp = 12.dp) {
    if (state == DomainHealth.Warning || state == DomainHealth.Critical) { SeverityDot(state == DomainHealth.Critical, side); return }
    Canvas(Modifier.size(side)) {
        if (state == DomainHealth.Healthy) drawCircle(Glance.ok, size.minDimension * .42f)
        else drawCircle(Color(0xFF8A939E), size.minDimension * .4f, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.5.dp.toPx(), 2.dp.toPx()))))
    }
}
