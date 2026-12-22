package dev.olympus.desk

import dev.olympus.desk.data.LabEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class DeskVerdictTest {
    private fun event(state: String, kind: String = "warning") =
        LabEvent("Prometheus", "Memory pressure", "", kind, state = state)

    @Test fun calmRequiresVerifiedSourcesAndNoFiringIncidents() {
        val history = listOf(event("Resolved", "critical"), event("Pending"), event("Firing", "info"))
        assertEquals(Verdict.Calm, resolveVerdict("Live", listOf(true), history).verdict)
        assertEquals(Verdict.Unknown, resolveVerdict("Live", listOf(false), history).verdict)
        assertEquals(Verdict.Unknown, resolveVerdict("Live", emptyList(), history).verdict)
    }

    @Test fun disconnectedDataCannotConfirmAnActiveIncident() {
        assertEquals(Verdict.Unknown,
            resolveVerdict("Offline", listOf(true), listOf(event("Firing"))).verdict)
    }

    @Test fun criticalIncidentWinsEvenWithPartialCoverage() {
        val warning = event("Firing").copy(id = "warning")
        val critical = event("Firing", "critical").copy(id = "critical")
        val verdict = resolveVerdict("Live · Partial", listOf(false), listOf(warning, critical, critical))
        assertEquals(Verdict.Critical, verdict.verdict)
        assertEquals(listOf(critical, warning), verdict.incidents)
    }

    @Test fun anAppGetsAFewMinutesToSettleUnlessItIsDegraded() {
        val now = java.time.Instant.parse("2026-12-23T00:10:00Z")
        fun app(title: String, time: String, id: String = "app:loki") = isSettling(LabEvent("Argo CD", title, "", "Warning", id = id, time = time, state = "Firing"), now)
        assertEquals(true, app("loki · Progressing / Synced", "2026-12-23T00:08:00Z"))
        assertEquals(true, app("loki · Healthy / OutOfSync", "2026-12-23T00:06:00Z"))
        assertEquals(false, app("loki · Healthy / OutOfSync", "2026-12-23T00:04:00Z"))
        assertEquals(false, app("loki · Degraded / Synced", "2026-12-23T00:09:00Z"))
        assertEquals(false, app("loki · Progressing / Synced", ""))
        assertEquals(false, app("Sonarr is down", "2026-12-23T00:09:00Z", "monitor:1"))
    }

    @Test fun anApplicationReportedTwiceCountsOnce() {
        val app = LabEvent("Argo CD", "firefly-mcp · Healthy / OutOfSync", "", "Warning", id = "app:firefly-mcp", state = "Firing")
        val alert = LabEvent("Prometheus", "ArgoCDAppOutOfSync", "", "warning", id = "alert:1", state = "Firing", labels = mapOf("alertname" to "ArgoCDAppOutOfSync", "name" to "firefly-mcp"))
        val other = alert.copy(id = "alert:2", labels = alert.labels + ("name" to "ghost"))
        assertEquals(listOf("app:firefly-mcp", "alert:2"), withoutRepeats(listOf(app, alert, other)).map { it.id })
        assertEquals(1, withoutRepeats(listOf(alert)).size)
    }
}
