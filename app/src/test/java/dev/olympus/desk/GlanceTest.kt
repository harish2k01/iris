package dev.olympus.desk

import dev.olympus.desk.data.LabEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlanceTest {
    private fun firing(kind: String, id: String) = LabEvent("Prometheus", "Pod crash", "", kind, id = id, state = "Firing")

    @Test fun nightWindowWrapsMidnight() {
        assertTrue(isNightHour(23)); assertTrue(isNightHour(2)); assertTrue(isNightHour(6))
        assertFalse(isNightHour(7)); assertFalse(isNightHour(14)); assertFalse(isNightHour(22))
    }

    @Test fun nightWindowWithinOneDay() {
        assertTrue(isNightHour(13, start = 12, end = 14)); assertFalse(isNightHour(14, start = 12, end = 14))
    }

    @Test fun headlineCountsIncidents() {
        assertEquals("All clear", glanceHeadline(VerdictState(Verdict.Calm, emptyList())))
        assertEquals("Unknown", glanceHeadline(VerdictState(Verdict.Unknown, emptyList())))
        assertEquals("1 needs you", glanceHeadline(VerdictState(Verdict.Attention, listOf(firing("warning", "a")))))
        assertEquals("2 need you", glanceHeadline(VerdictState(Verdict.Critical, listOf(firing("critical", "a"), firing("warning", "b")))))
    }

    @Test fun titlesReadFromAcrossTheRoom() {
        fun title(text: String) = glanceTitle(LabEvent("Kubernetes", text, "", "Warning", state = "Firing"))
        assertEquals("jellyfin crash-looping", title("CrashLoopBackOff · jellyfin-7c9d4b8f6-xk2lp"))
        assertEquals("media-postgres-1 crash-looping", title("CrashLoopBackOff · media-postgres-1"))
        assertEquals("Volume filling up", title("KubePersistentVolumeFillingUp"))
        assertEquals("Sonarr is down", title("Sonarr is down"))
    }

    @Test fun alertNamesBecomeWords() {
        assertEquals("Argo CD app out of sync", plainAlertName("ArgoCDAppOutOfSync"))
        assertEquals("Longhorn disk filling", plainAlertName("LonghornDiskFilling"))
        assertEquals("Pod crash looping", plainAlertName("KubePodCrashLooping"))
        assertEquals("API down", plainAlertName("KubeAPIDown"))
        assertEquals("Watchdog", plainAlertName("Watchdog"))
        assertEquals("Sonarr is down", plainAlertName("Sonarr is down"))
    }

    @Test fun argoIncidentsSayWhatIsWrong() {
        fun title(text: String) = glanceTitle(LabEvent("Argo CD", text, "", "Warning", id = "app:x", state = "Firing"))
        assertEquals("firefly-mcp out of sync", title("firefly-mcp · Healthy / OutOfSync"))
        assertEquals("ghost degraded", title("ghost · Degraded / OutOfSync"))
    }

    @Test fun aProblemSaysWhereItIs() {
        val pod = LabEvent("Kubernetes", "t", "", "critical", id = "crashloop:x", state = "Firing", namespace = "media", node = "zeus")
        assertEquals("media · on zeus", glancePlace(pod))
        assertEquals("firefly", glancePlace(pod.copy(id = "app:firefly", namespace = "firefly")))
        assertEquals("Uptime Kuma", glancePlace(LabEvent("Uptime Kuma", "t", "", "critical", id = "monitor:4", state = "Firing")))
    }
}
