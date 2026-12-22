package dev.olympus.desk

import dev.olympus.desk.data.LabEvent
import dev.olympus.desk.data.MonitorState
import dev.olympus.desk.data.NodeMetric
import dev.olympus.desk.data.ServiceWidgetState
import org.junit.Assert.assertEquals
import org.junit.Test

class LookAroundTest {
    private fun node(name: String = "zeus", cpu: Float = 20f, memory: Float = 5f, ready: Boolean = true) =
        NodeMetric(name, "worker", 5, cpu, memory, 10f, ready = ready)
    private fun incident(id: String, node: String = "", kind: String = "warning", title: String = "t") = LabEvent("Prometheus", title, "", kind, id = id, state = "Firing", node = node)

    @Test fun nodeHealthFollowsIncidentsReadinessAndLoad() {
        assertEquals(DomainHealth.Healthy, nodeHealth(node(), listOf(incident("alert:x", "apollo")), true))
        assertEquals(DomainHealth.Warning, nodeHealth(node(), listOf(incident("alert:x", "zeus")), true))
        assertEquals(DomainHealth.Critical, nodeHealth(node(), listOf(incident("alert:x", "zeus", "critical")), true))
        assertEquals(DomainHealth.Warning, nodeHealth(node(), listOf(incident("node:zeus:DiskPressure")), true))
        assertEquals(DomainHealth.Healthy, nodeHealth(node("zeus"), listOf(incident("node:zeus2")), true))
        assertEquals(DomainHealth.Warning, nodeHealth(node(memory = 9f), emptyList(), true))
        assertEquals(DomainHealth.Critical, nodeHealth(node(ready = false), emptyList(), true))
        assertEquals(DomainHealth.Unknown, nodeHealth(node(), emptyList(), false))
    }

    @Test fun aNodeIsNotBlamedForAlertsItOnlyReported() {
        val argo = incident("alert:x", "zeus", title = "ArgoCDAppOutOfSync")
        assertEquals(DomainHealth.Healthy, nodeHealth(node(), listOf(argo), true))
        assertEquals(1, nodeIncidents("zeus", listOf(argo, incident("alert:y", "zeus", title = "LonghornDiskFilling"))).size)
    }

    @Test fun chartNotesCountWhatIsMarked() {
        assertEquals("Dashed: 3 syncs, 1 restart", markerNote(3, 1))
        assertEquals("Dashed: 1 sync", markerNote(1, 0))
    }

    @Test fun conditionsReadAsPlainWords() {
        assertEquals("Ready" to DomainHealth.Healthy, conditionLabel("Ready", "True"))
        assertEquals("Not ready" to DomainHealth.Critical, conditionLabel("Ready", "False"))
        assertEquals("No disk pressure" to DomainHealth.Healthy, conditionLabel("DiskPressure", "False"))
        assertEquals("PID pressure" to DomainHealth.Warning, conditionLabel("PIDPressure", "True"))
        assertEquals("Memory pressure unknown" to DomainHealth.Unknown, conditionLabel("MemoryPressure", "Unknown"))
    }

    @Test fun slowMonitorsWarnAndUnreportedOnesAreUnknown() {
        fun monitor(status: String, ms: Float?) = MonitorState("1", "m", "http", status, ms)
        assertEquals(DomainHealth.Healthy, monitorHealth(monitor("Up", 180f)))
        assertEquals(DomainHealth.Warning, monitorHealth(monitor("Up", 2400f)))
        assertEquals(DomainHealth.Critical, monitorHealth(monitor("Down", null)))
        assertEquals(DomainHealth.Unknown, monitorHealth(monitor("Pending", null)))
        assertEquals("2.4 s", responseLabel(2400f))
        assertEquals("180 ms", responseLabel(180f))
    }

    @Test fun integrationCountersSkipWhatIsMissing() {
        fun line(kind: String, vararg fields: Pair<String, Float?>) = integrationLine(ServiceWidgetState(kind, kind, mapOf(*fields), "", ""))
        assertEquals("Queue 2 · Wanted 5", line("sonarr", "Queued" to 2f, "Wanted" to 5f, "Series" to null))
        assertEquals("Indexers 6 · 1 issue", line("prowlarr", "Indexers" to 6f, "Health issues" to 1f))
        assertEquals("No counters reported", line("radarr"))
    }

    @Test fun degradedPartsAreCriticalAndSyncedOnesFine() {
        assertEquals(DomainHealth.Critical, partHealth("Degraded", "Synced"))
        assertEquals(DomainHealth.Warning, partHealth("Healthy", "OutOfSync"))
        assertEquals(DomainHealth.Healthy, partHealth("", "Synced"))
        assertEquals(DomainHealth.Unknown, partHealth("", ""))
    }
}
