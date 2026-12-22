package dev.olympus.desk

import dev.olympus.desk.data.LabEvent
import dev.olympus.desk.data.MonitorState
import dev.olympus.desk.data.NodeMetric
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ClusterScreenTest {
    private fun node(name: String = "zeus", cpu: Float = 20f, memory: Float = 5f, ready: Boolean = true) =
        NodeMetric(name, "worker", 5, cpu, memory, 10f, ready = ready)
    private fun incident(id: String, node: String = "", kind: String = "warning", title: String = "t") = LabEvent("Prometheus", title, "", kind, id = id, state = "Firing", node = node)
    private fun monitor(status: String, ms: Float?, name: String = "m") = MonitorState(name, name, "http", status, ms)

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

    @Test fun slowMonitorsWarnAndUnreportedOnesAreUnknown() {
        assertEquals(DomainHealth.Healthy, monitorHealth(monitor("Up", 180f)))
        assertEquals(DomainHealth.Warning, monitorHealth(monitor("Up", 2400f)))
        assertEquals(DomainHealth.Critical, monitorHealth(monitor("Down", null)))
        assertEquals(DomainHealth.Unknown, monitorHealth(monitor("Pending", null)))
        assertEquals("2.4 s", responseLabel(2400f))
        assertEquals("180 ms", responseLabel(180f))
    }

    @Test fun servicesListProblemsThenTheSlowest() {
        val list = monitorOrder(listOf(monitor("Up", 20f, "fast"), monitor("Up", 900f, "slow"), monitor("Down", null, "down")))
        assertEquals(listOf("down", "slow", "fast"), list.map { it.name })
    }

    @Test fun nodeHistoryKeepsGaps() {
        val history = parseNodeHistory(JSONObject("""{"start":0,"end":60,"step":30,"series":[{"name":"CPU","unit":"%","points":[{"time":0,"value":12.5},{"time":30,"value":null}]}]}"""))
        assertEquals(listOf(12.5f, null), history.series.getValue("CPU").map { it.value })
        assertNull(history.series["Memory"])
    }

    @Test fun missingFiguresAreNotZero() {
        assertEquals("—", percentage(null))
        assertEquals("60%", percentage(59.6f))
        assertEquals("—", networkLabel(1f, null))
        assertEquals("↓ 1.2  ↑ 0.4 MiB/s", networkLabel(1.2f, .4f))
    }
}
