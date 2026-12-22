package dev.olympus.desk

import androidx.compose.ui.unit.dp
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

/**
 * Six arcs round the clock. Healthy arcs are thin, problems are thick with a triangle (critical) or
 * square (warning), and unknown arcs are dashed, so state never rests on colour alone.
 */
@Composable
internal fun IrisRing(health: Map<LabDomain, DomainHealth>, night: Boolean, modifier: Modifier = Modifier) {
    val description = ringDescription(health)
    Canvas(modifier.semantics { contentDescription = description }) { drawIrisRing(health, night) }
}

/** [bold] is for small sizes, where the glance's proportions would be hairlines. */
internal fun DrawScope.drawIrisRing(health: Map<LabDomain, DomainHealth>, night: Boolean, bold: Boolean = false) {
        val quiet = !night && health.values.any { it == DomainHealth.Warning || it == DomainHealth.Critical }
        val side = size.minDimension
        val thin = side * if (night) .018f else if (bold) .07f else .034f
        val thick = side * if (night) .034f else if (bold) .12f else .07f
        val radius = (side - side * if (bold) .12f else .07f) / 2
        val origin = Offset(center.x - radius, center.y - radius)
        LabDomain.entries.forEachIndexed { index, domain ->
            val state = health[domain] ?: DomainHealth.Unknown
            val problem = state == DomainHealth.Warning || state == DomainHealth.Critical
            val width = if (problem) thick else thin
            val color = when (state) {
                DomainHealth.Healthy -> if (night) Color(0xFF1C3A2B) else if (quiet) Color(0xFF2C6B4C) else Glance.ok
                DomainHealth.Warning -> if (night) Color(0xFF5C4212) else Glance.warn
                DomainHealth.Critical -> if (night) Color(0xFF7A332C) else Glance.crit
                DomainHealth.Unknown -> if (night) Color(0xFF343A42) else Color(0xFF8A939E)
            }
            val dashed = state == DomainHealth.Unknown
            // Round caps reach past the arc's ends; shorten it so every gap looks the same.
            val cap = if (dashed) 0f else (width / 2 / radius * 180 / PI).toFloat()
            val start = -90f + index * 60f + GAP_DEGREES / 2 + cap
            val sweep = 60f - GAP_DEGREES - 2 * cap
            // An odd number of equal steps starts and ends each unknown arc on a full dash.
            val dash = (sweep * PI / 180 * radius / 13).toFloat()
            drawArc(
                color, start, sweep, useCenter = false, topLeft = origin, size = Size(radius * 2, radius * 2),
                style = Stroke(width, cap = if (dashed) StrokeCap.Butt else StrokeCap.Round,
                    pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(dash, dash)) else null)
            )
            if (problem && !night && !bold) {
                val angle = (-60 + index * 60) * PI / 180
                val at = Offset(center.x + radius * cos(angle).toFloat(), center.y + radius * sin(angle).toFloat())
                val half = side * .02f
                if (state == DomainHealth.Critical) drawPath(Path().apply {
                    moveTo(at.x, at.y - half * 1.15f); lineTo(at.x + half * 1.2f, at.y + half); lineTo(at.x - half * 1.2f, at.y + half); close()
                }, Color(0xFF2A0C09))
                else drawRect(Color(0xFF2A1C05), Offset(at.x - half, at.y - half), Size(half * 2, half * 2))
            }
        }
}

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
