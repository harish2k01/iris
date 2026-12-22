package dev.olympus.desk

import dev.olympus.desk.data.ClusterChange
import dev.olympus.desk.data.LabEvent
import dev.olympus.desk.data.leadUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ChangesTest {
    private fun change(time: String, kind: String = "sync", app: String = "jellyfin", namespace: String = "media") =
        ClusterChange("$time$kind$app", Instant.parse("2026-12-22T${time}Z"), kind, app, namespace, app, "chart 1 → 2", "")
    private val event = LabEvent("Kubernetes", "t", "", "critical", id = "crashloop:x", time = "2026-12-22T15:14:00Z", state = "Firing", namespace = "media", pod = "jellyfin-7c9d4b8f6-xk2lp")

    @Test fun leadUpKeepsOnlyTheTwoHoursBefore() {
        val lead = leadUp(event, "jellyfin", listOf(change("15:12:00"), change("15:15:00"), change("13:00:00"), change("14:00:00")))!!
        assertEquals(listOf("15:12", "14:00"), lead.near.map { it.time.toString().substring(11, 16) })
    }

    @Test fun leadUpSeparatesNearFromElsewhereAndSkipsItsOwnRestarts() {
        val lead = leadUp(event, "jellyfin", listOf(
            change("15:10:00", "restart"), change("15:09:00", "restart", "sonarr"), change("15:08:00", app = "headlamp", namespace = "headlamp")))!!
        assertEquals(listOf("sonarr"), lead.near.map { it.app })
        assertEquals(1, lead.elsewhere)
    }

    @Test fun anIncidentWithoutATimeHasNoLeadUp() {
        assertNull(leadUp(event.copy(time = ""), "jellyfin", listOf(change("15:12:00"))))
    }

    @Test fun filtersByKindAndText() {
        val all = listOf(change("15:00:00"), change("14:00:00", "restart", "sonarr"))
        assertEquals(1, filterChanges(all, "restart", "").size)
        assertEquals(1, filterChanges(all, "", " SONARR ").size)
        assertEquals(2, filterChanges(all, "", "media").size)
    }

    @Test fun daysReadNaturally() {
        val today = LocalDate.of(2026, 12, 23)
        assertEquals("Today", dayLabel(today, today))
        assertEquals("Yesterday", dayLabel(today.minusDays(1), today))
        assertEquals("20", dayLabel(LocalDate.of(2026, 12, 20), today).split(' ')[1])
    }
}
