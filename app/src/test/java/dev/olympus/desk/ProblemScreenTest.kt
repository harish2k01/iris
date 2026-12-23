package dev.olympus.desk

import dev.olympus.desk.data.LabEvent
import dev.olympus.desk.data.ServiceState
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneOffset

class ProblemScreenTest {
    private val links = mapOf("grafana" to "https://grafana.example.com/", "argo" to "https://argo.example.com")
    private fun event(id: String, pod: String = "", title: String = "t", node: String = "", detail: String = "") =
        LabEvent("Prometheus", title, detail, "Warning", id = id, time = "2026-12-22T15:14:00Z", state = "Firing", namespace = "media", pod = pod, node = node)
    private fun app(name: String) = ServiceState(name, "media", "Healthy", "Synced")
    private val crash = event("crashloop:x", "jellyfin-7c9d4b8f6-xk2lp", node = "zeus")

    @Test fun anArgoIncidentNamesItsApplication() {
        assertEquals("ghost", appFor(event("app:ghost"), listOf(app("jellyfin"), app("ghost")))?.name)
    }

    @Test fun aPodBelongsToTheLongestMatchingApplication() {
        val apps = listOf(app("sonarr"), app("sonarr-anime"))
        assertEquals("sonarr-anime", appFor(event("crashloop:x", "sonarr-anime-7c9d4b8f6-xk2lp"), apps)?.name)
        assertEquals("sonarr", appFor(event("crashloop:x", "sonarr-7c9d4b8f6-xk2lp"), apps)?.name)
        assertNull(appFor(event("monitor:1"), apps))
    }

    @Test fun aFailingPodLeadsToItsLogs() {
        val stop = nextStop(crash, links) as NextStop.Link
        assertEquals("Logs in Grafana ↗", stop.label)
        assertTrue(stop.url.startsWith("https://grafana.example.com/explore?schemaVersion=1"))
        val panes = org.json.JSONObject(URLDecoder.decode(stop.url.substringAfter("panes="), "UTF-8"))
        val query = panes.getJSONObject("iris").getJSONArray("queries").getJSONObject(0)
        assertEquals("""{namespace="media",pod="jellyfin-7c9d4b8f6-xk2lp"}""", query.getString("expr"))
    }

    @Test fun anApplicationLeadsToArgoAndADiskToItsNode() {
        assertEquals("https://argo.example.com/applications/ghost", (nextStop(event("app:ghost"), links) as NextStop.Link).url)
        assertEquals(NextStop.Node("athena"), nextStop(event("alert:x", title = "LonghornDiskFilling", node = "athena", pod = "longhorn-manager-abcde"), links))
        assertNull(nextStop(event("monitor:4"), links))
        assertNull(nextStop(event("app:ghost"), emptyMap()))
    }

    @Test fun thePodThatReportedAnAlertIsNeverRestarted() {
        assertEquals("jellyfin", suggestedAction(crash)?.target)
        assertEquals("Sync", suggestedAction(event("app:ghost"))?.verb)
        assertNull(suggestedAction(event("alert:x", "argocd-application-controller-0", "ArgoCDAppOutOfSync")))
        assertNull(suggestedAction(event("alert:x", "kube-prometheus-stack-7c9d4b8f6-xk2lp", "LonghornDiskFilling")))
    }

    @Test fun aProblemIsOnePlainSentence() {
        assertEquals("The cluster doesn't match what is in Git.", problemMessage(event("app:x", title = "firefly-mcp · Healthy / OutOfSync")))
        assertEquals("Disk is 81% full", problemMessage(event("alert:x", detail = """{"description":"Disk is 81% full"}""")))
        assertEquals("media/jellyfin-7c9d4b8f6-xk2lp · on zeus", problemPlace(crash))
    }

    @Test fun alertTextLosesItsMarkdownAndItsLinkBecomesTheButton() {
        val alert = event("alert:x", title = "AlloyDroppingLogs", node = "hermes", detail = "Alloy is dropping logs.\n**What to do:** Check `alloy`.\n[Open dashboard](https://grafana.example.com/d/health)")
        assertEquals("Alloy is dropping logs.\nWhat to do: Check alloy.", problemMessage(alert))
        assertEquals(NextStop.Link("Open dashboard ↗", "https://grafana.example.com/d/health"), nextStop(alert, links))
        assertEquals(NextStop.Node("hermes"), nextStop(alert.copy(detail = "[Open dashboard](https://elsewhere.example.org/x)"), links))
        assertEquals("See the runbook first", plainText("See [the runbook](https://a.example.com) first"))
    }

    @Test fun timesSayHowLongItHasBeen() {
        assertEquals("since 15:14 · 14 min", problemTime(crash, Instant.parse("2026-12-22T15:28:00Z"), ZoneOffset.UTC))
        assertEquals("resolved 15:20", problemTime(crash.copy(state = "Resolved", resolvedAt = "2026-12-22T15:20:00Z"), Instant.parse("2026-12-22T16:00:00Z"), ZoneOffset.UTC))
        assertEquals("just before", beforeLabel(0))
        assertEquals("2 min before", beforeLabel(2))
        assertEquals("1 h 5 min before", beforeLabel(65))
    }
}
