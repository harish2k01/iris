package dev.olympus.desk

import dev.olympus.desk.data.LabEvent
import dev.olympus.desk.data.RestartTarget
import dev.olympus.desk.data.ServiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncidentScreenTest {
    private fun event(id: String, pod: String = "", time: String = "2026-12-22T15:14:00Z") =
        LabEvent("Kubernetes", "t", "", "Warning", id = id, time = time, state = "Firing", namespace = "media", pod = pod)
    private fun app(name: String, lastSync: String = "") = ServiceState(name, "media", "Healthy", "Synced", lastSync = lastSync)

    @Test fun anArgoIncidentNamesItsApplication() {
        assertEquals("ghost", appFor(event("app:ghost"), listOf(app("jellyfin"), app("ghost")))?.name)
    }

    @Test fun aPodBelongsToTheLongestMatchingApplication() {
        val apps = listOf(app("sonarr"), app("sonarr-anime"))
        assertEquals("sonarr-anime", appFor(event("crashloop:x", "sonarr-anime-7c9d4b8f6-xk2lp"), apps)?.name)
        assertEquals("sonarr", appFor(event("crashloop:x", "sonarr-7c9d4b8f6-xk2lp"), apps)?.name)
        assertNull(appFor(event("monitor:1"), apps))
    }

    @Test fun onlyASyncShortlyBeforeTheIncidentCounts() {
        fun after(sync: String) = minutesAfterSync(event("app:a"), app("a", sync))
        assertEquals(2L, after("2026-12-22T15:12:00Z"))
        assertEquals(0L, after("2026-12-22T15:13:30Z"))
        assertNull(after("2026-12-22T15:14:30Z"))
        assertNull(after("2026-12-22T12:00:00Z"))
        assertNull(after(""))
        assertNull(minutesAfterSync(event("app:a"), null))
    }

    @Test fun incidentsGroupByAreaWithTheMostSevereFirst() {
        val groups = incidentsByDomain(listOf(event("monitor:1"), event("node:zeus"), event("monitor:2")))
        assertEquals(listOf(LabDomain.Services, LabDomain.Nodes), groups.map { it.first })
        assertEquals(2, groups.first().second.size)
    }

    @Test fun confirmationNamesTheExactTarget() {
        assertEquals("media/jellyfin", restartAction(RestartTarget("media", "deployment", "jellyfin")).target)
        assertTrue(deletePodAction("media", "jellyfin-0").destructive)
    }
}
