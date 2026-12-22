package dev.olympus.desk

import dev.olympus.desk.data.isInformational
import dev.olympus.desk.data.*

internal enum class Verdict { Calm, Attention, Critical, Unknown }

internal data class VerdictState(val verdict: Verdict, val incidents: List<LabEvent>)

internal fun resolveVerdict(
    connection: String,
    sources: Collection<Boolean>,
    events: List<LabEvent>
): VerdictState {
    if (!connection.startsWith("Live")) return VerdictState(Verdict.Unknown, emptyList())
    val firing = events.filter { it.state == "Firing" && !isInformational(it.kind) }
        .sortedByDescending { it.kind.equals("critical", ignoreCase = true) }
        .distinctBy { it.id.ifBlank { "${it.source}/${it.resource}/${it.title}" } }
    val verdict = when {
        firing.firstOrNull()?.kind.equals("critical", ignoreCase = true) -> Verdict.Critical
        firing.isNotEmpty() -> Verdict.Attention
        connection == "Live" && sources.isNotEmpty() && sources.all { it } &&
            events.none { it.state == "Unknown" } -> Verdict.Calm
        else -> Verdict.Unknown
    }
    return VerdictState(verdict, firing)
}

/**
 * Prometheus and Argo CD both report an application that is out of sync. The application's own incident says
 * more, so the alert about it is left out, also while that incident is snoozed.
 */
internal fun withoutRepeats(events: List<LabEvent>): List<LabEvent> {
    val apps = events.filter { it.id.startsWith("app:") && it.state == "Firing" }.map { it.id.removePrefix("app:") }.toSet()
    return events.filterNot { it.id.startsWith("alert:") && domainOf(it) == LabDomain.Apps && it.labels["name"] in apps }
}

internal fun currentVerdict(): VerdictState {
    val now = java.time.Instant.now()
    val verifiedSources = LiveRepository.signals.map { (name, available) ->
        val age = LiveRepository.observedAt[name]?.let { observationAgeSeconds(it, now) }
        available && classifyFreshness(age) != Freshness.Stale
    }
    return resolveVerdict(LiveRepository.state, verifiedSources, withoutRepeats(LiveRepository.active).filterNot { Snoozes.isSnoozed(it) || isSettling(it, now) })
}

private const val SETTLING_SECONDS = 5 * 60L

/** An application that is out of sync or progressing for a few minutes is an ordinary deploy. One that is degraded is not. */
internal fun isSettling(event: LabEvent, now: java.time.Instant): Boolean {
    if (event.state != "Firing" || !event.id.startsWith("app:")) return false
    val health = event.title.substringAfter(" · ", "").substringBefore(" / ")
    return health in setOf("Healthy", "Progressing") && (observationAgeSeconds(event.time, now) ?: Long.MAX_VALUE) < SETTLING_SECONDS
}
