package dev.olympus.desk

import dev.olympus.desk.data.StoragePool
import dev.olympus.desk.data.VolumeState
import org.junit.Assert.assertEquals
import org.junit.Test

class StorageScreenTest {
    private fun volume(robustness: String = "healthy", ratio: Double? = .5, churn: Boolean = false, fills: Boolean = false, state: String = "attached") =
        VolumeState("v", "n", "", state, robustness, 2, "", 1e9, null, ratio, null, null, fills, churn)

    @Test fun theWorstProblemIsTheOneNamed() {
        assertEquals("Faulted" to DomainHealth.Critical, volumeStatus(volume("faulted", .95, churn = true)))
        assertEquals("Replica missing" to DomainHealth.Warning, volumeStatus(volume("degraded", .95)))
        assertEquals("Heavy writes" to DomainHealth.Warning, volumeStatus(volume(ratio = .95, churn = true)))
        assertEquals("86% full" to DomainHealth.Warning, volumeStatus(volume(ratio = .86, fills = true)))
        assertEquals("Full in 30 days" to DomainHealth.Warning, volumeStatus(volume(fills = true)))
        assertEquals("Healthy" to DomainHealth.Healthy, volumeStatus(volume(ratio = null)))
    }

    @Test fun volumesNobodyUsesOrReportsAreNotCalledHealthy() {
        assertEquals("Not in use" to DomainHealth.Unknown, volumeStatus(volume("unknown", null, state = "detached")))
        assertEquals("Not reported" to DomainHealth.Unknown, volumeStatus(volume("unknown", null)))
    }

    @Test fun figuresReadNaturally() {
        assertEquals("4.1 MiB", sizeLabel(4.1 * 1048576))
        assertEquals("25 GiB", sizeLabel(25.0 * 1073741824))
        assertEquals("−20 MiB", sizeLabel(-20.0 * 1048576))
        assertEquals("38 GB", writtenLabel(38e9))
        assertEquals("6.0 GB", writtenLabel(5.97e9))
        assertEquals("310 MB", writtenLabel(310e6))
        assertEquals("67% of 592 GiB used", storageSubtitle(StoragePool(.67 * 592 * 1073741824.0, 592 * 1073741824.0)))
    }
}
