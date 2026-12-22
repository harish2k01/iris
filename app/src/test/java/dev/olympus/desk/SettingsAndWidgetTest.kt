package dev.olympus.desk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SettingsAndWidgetTest {
    private val healthy = LabDomain.entries.associateWith { DomainHealth.Healthy }
    private val at = 1_797_000_000_000L

    @Test fun widgetStateSurvivesStorage() {
        val state = WidgetState(Verdict.Critical, listOf("jellyfin crash-looping", "Sonarr is down"), healthy + (LabDomain.Workloads to DomainHealth.Critical), "CPU 18%", at)
        assertEquals(state, WidgetState.decode(state.encode()))
        assertEquals(WidgetState.none, WidgetState.decode(null))
        assertEquals(WidgetState.none, WidgetState.decode("from an older version"))
    }

    @Test fun anOldWidgetStopsVouchingForTheCluster() {
        val calm = WidgetState(Verdict.Calm, emptyList(), healthy, "CPU 18%", at)
        assertEquals("All clear", calm.shownAt(at + WIDGET_FRESH_MS).headline)
        val old = calm.shownAt(at + WIDGET_FRESH_MS + 1)
        assertEquals("Unknown", old.headline)
        assertTrue(old.health.values.all { it == DomainHealth.Unknown })
        assertEquals("Unknown", WidgetState.none.shownAt(at).headline)
    }

    @Test fun widgetHeadlineCounts() {
        fun headline(vararg incidents: String) = WidgetState(Verdict.Attention, incidents.toList(), healthy, "", at).headline
        assertEquals("1 needs you", headline("a"))
        assertEquals("3 need you", headline("a", "b", "c"))
    }

    @Test fun widgetLayoutFollowsItsSize() {
        assertEquals(WidgetShape.Line, widgetShape(110, 60, false))
        assertEquals(WidgetShape.Square, widgetShape(150, 150, false))
        assertEquals(WidgetShape.Wide, widgetShape(320, 150, false))
        assertEquals(WidgetShape.Line, widgetShape(320, 150, true))
        assertEquals(WidgetShape.Line, widgetShape(0, 0, false))
    }

    @Test fun backendFactsReadPlainly() {
        assertEquals("6ed1269", shortVersion("6ed1269180c0c715d6d26961d15b5de5abd065b6"))
        assertEquals("dev", shortVersion("dev"))
        val now = Instant.parse("2026-12-22T16:00:00Z")
        assertEquals("30 min", spanLabel("2026-12-22T15:30:00Z", now))
        assertEquals("23 h", spanLabel("2026-12-21T17:00:00Z", now))
        assertEquals("3 days", spanLabel("2026-12-19T10:00:00Z", now))
        assertEquals("", spanLabel("", now))
    }
}
