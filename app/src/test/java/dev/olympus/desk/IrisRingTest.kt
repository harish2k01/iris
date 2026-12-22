package dev.olympus.desk

import dev.olympus.desk.data.LabEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class IrisRingTest {
    private val all = LabDomain.entries.toSet()
    private fun event(id: String, title: String = "", kind: String = "Warning") = LabEvent("Prometheus", title, "", kind, id = id, state = "Firing")

    @Test fun incidentsLandInTheDomainTheirIdNames() {
        assertEquals(LabDomain.Nodes, domainOf(event("node:zeus:DiskPressure")))
        assertEquals(LabDomain.Apps, domainOf(event("app:jellyfin")))
        assertEquals(LabDomain.Services, domainOf(event("monitor:12")))
        assertEquals(LabDomain.Workloads, domainOf(event("crashloop:media/jellyfin")))
    }

    @Test fun alertsArePlacedByName() {
        fun alert(name: String) = domainOf(event("alert:{}", name))
        assertEquals(LabDomain.Storage, alert("KubePersistentVolumeFillingUp"))
        assertEquals(LabDomain.Storage, alert("LonghornNodeDown"))
        assertEquals(LabDomain.Certificates, alert("KubeletClientCertificateExpiration"))
        assertEquals(LabDomain.Nodes, alert("NodeSystemSaturation"))
        assertEquals(LabDomain.Nodes, alert("KubeNodeNotReady"))
        assertEquals(LabDomain.Workloads, alert("CPUThrottlingHigh"))
    }

    @Test fun criticalOutranksWarningInTheSameDomain() {
        val health = domainHealth(true, all, listOf(event("crashloop:a"), event("crashloop:b", kind = "critical")), emptyList())
        assertEquals(DomainHealth.Critical, health[LabDomain.Workloads])
        assertEquals(5, health.values.count { it == DomainHealth.Healthy })
    }

    @Test fun missingOrDoubtfulSourcesAreNeverHealthy() {
        val health = domainHealth(true, all - LabDomain.Certificates, emptyList(), listOf(event("monitor:3")))
        assertEquals(DomainHealth.Unknown, health[LabDomain.Certificates])
        assertEquals(DomainHealth.Unknown, health[LabDomain.Services])
        assertEquals(DomainHealth.Healthy, health[LabDomain.Nodes])
    }

    @Test fun nothingIsConfirmedWhileOffline() {
        assertTrue(domainHealth(false, all, listOf(event("app:x")), emptyList()).values.all { it == DomainHealth.Unknown })
    }

    @Test fun ringIsDescribedInWords() {
        assertEquals("All areas healthy", ringDescription(domainHealth(true, all, emptyList(), emptyList())))
        assertEquals("Apps warning", ringDescription(domainHealth(true, all, listOf(event("app:x")), emptyList())))
    }

    @Test fun certificateDaysAndClusterName() {
        val now = Instant.parse("2026-12-22T00:00:00Z")
        assertEquals(41L, daysUntil("2027-02-01T12:00:00Z", now))
        assertEquals(0L, daysUntil("2026-12-01T00:00:00Z", now))
        assertNull(daysUntil("", now))
        assertEquals("olympus", clusterName("https://olympus.k8s.example.com"))
        assertEquals("", clusterName("https://192.168.1.20:8443"))
        assertEquals("", clusterName(null))
    }
}
