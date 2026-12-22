package dev.olympus.desk

import dev.olympus.desk.data.CertificateSummary
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class ClusterAndLightTest {
    @Test fun certificateLineCountsDaysToNextRenewal() {
        val now = Instant.parse("2026-11-19T00:00:00Z")
        assertEquals("12 certificates · next renews in 9 days (wildcard-lab)",
            certificateLine(CertificateSummary(12, "2026-11-28T06:00:00Z", "wildcard-lab"), now))
        assertEquals("3 certificates · old has expired", certificateLine(CertificateSummary(3, "2026-11-01T00:00:00Z", "old"), now))
        assertEquals("1 certificate", certificateLine(CertificateSummary(1, "", ""), now))
    }
}
