package dev.olympus.desk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs

/** "3.4 GiB" for sizes, which Kubernetes counts in powers of two. */
internal fun sizeLabel(bytes: Double): String {
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var value = abs(bytes); var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    val digits = if (value >= 10 || value == Math.floor(value)) 0 else 1
    return (if (bytes < 0) "−" else "") + String.format(java.util.Locale.US, "%.${digits}f %s", value, units[unit])
}

/** "38 GB" for data written, which drives are rated in. */
internal fun writtenLabel(bytes: Double): String = when {
    bytes >= 1e9 -> String.format(java.util.Locale.US, if (bytes >= 1e10) "%.0f GB" else "%.1f GB", bytes / 1e9)
    bytes >= 1e6 -> String.format(java.util.Locale.US, "%.0f MB", bytes / 1e6)
    bytes > 0 -> "< 1 MB"
    else -> "0"
}

/** What to say about a volume, worst first. */
internal fun volumeStatus(volume: VolumeState): Pair<String, DomainHealth> = when {
    volume.robustness == "faulted" -> "Faulted" to DomainHealth.Critical
    volume.robustness == "degraded" -> "Replica missing" to DomainHealth.Warning
    volume.churn -> "Heavy writes" to DomainHealth.Warning
    (volume.usedRatio ?: 0.0) > .8 -> "${Math.round(volume.usedRatio!! * 100)}% full" to DomainHealth.Warning
    volume.fillsSoon -> "Full in 30 days" to DomainHealth.Warning
    volume.state == "detached" -> "Not in use" to DomainHealth.Unknown
    volume.robustness == "healthy" -> "Healthy" to DomainHealth.Healthy
    else -> "Not reported" to DomainHealth.Unknown
}

internal fun storageSubtitle(pool: StoragePool?): String = pool?.let { "${it.percent}% of ${sizeLabel(it.capacityBytes)} used" }.orEmpty()

@Composable
internal fun StorageScreen(openPod: (String, String) -> Unit) {
    val context = LocalContext.current
    var report by remember { mutableStateOf<StorageReport?>(null) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var all by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(refresh) {
        while (true) {
            try {
                val pair = Pairing.read(context) ?: error("Not connected")
                report = withContext(Dispatchers.IO) { parseStorageReport(JSONObject(LiveRepository.request(pair, "/v1/storage"))) }
                failed = false
            } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
            delay(60_000)
        }
    }
    StorageContent(report, failed, LiveRepository.backup, wideWindow() && LocalDensity.current.fontScale <= 1.15f, all, { all = it }, { refresh++ }, openPod)
}

@Composable
internal fun StorageContent(report: StorageReport?, failed: Boolean, backupTarget: Boolean?, wide: Boolean, all: Boolean, showAll: (Boolean) -> Unit, retry: () -> Unit, openPod: (String, String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (report == null) {
            if (failed) { DeskEmpty("Volumes unavailable", "The backend couldn't read Longhorn, or it is older than this app."); DeskAction("Retry", click = retry) }
            else Text("Loading volumes…", color = DeskColors.muted, fontSize = 14.sp)
            return@Column
        }
        val volumes = report.volumes
        val problems = volumes.count { volumeStatus(it).second in setOf(DomainHealth.Warning, DomainHealth.Critical) }
        val backedUp = volumes.count { it.lastBackup.isNotBlank() }
        Text(listOf(
            "${volumes.size} volumes", if (problems == 0) "none need a look" else "$problems need${if (problems == 1) "s" else ""} a look",
            "${writtenLabel(volumes.sumOf { it.writesPerDay ?: 0.0 })} written a day",
            if (backedUp > 0) "$backedUp backed up" else if (backupTarget == true) "no backups yet" else "no backups set up"
        ).joinToString(" · "), color = DeskColors.muted, fontSize = 14.sp, lineHeight = 19.sp)
        if (failed) Text("Couldn't refresh. Showing figures from ${localTime(report.time)}.", color = Glance.warnText, fontSize = 13.sp)
        else if (report.partial) Text("Some figures are missing because Prometheus didn't answer.", color = Glance.warnText, fontSize = 13.sp)
        val shown = if (all) volumes else volumes.take(maxOf(8, problems))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DeskColors.surface)) {
            if (wide) VolumeColumns(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), { SectionLabel("Volume") }, { HeaderCell("Used") }, { HeaderCell("7 days") }, { HeaderCell("Writes a day") }, { SectionLabel("State") })
            shown.forEachIndexed { index, volume ->
                if (index > 0 || wide) HorizontalDivider(color = DeskColors.raised)
                val open = if (volume.workload.isBlank()) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Open the pod using this volume") { openPod(volume.namespace, volume.workload) }
                if (wide) VolumeRow(volume, open) else VolumeCard(volume, open)
            }
        }
        if (volumes.size > shown.size) DeskAction("${volumes.size - shown.size} more") { showAll(true) }
        else if (all && volumes.size > 8) DeskAction("Show fewer") { showAll(false) }
        Text("Writes are averaged over the last 24 hours. Heavy writes means more than 20 GB a day, or 20 times the volume's size once past 5 GB. They wait in Later and never change the glance.",
            color = DeskColors.muted, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable private fun HeaderCell(text: String) = Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { SectionLabel(text) }

@Composable
private fun VolumeColumns(modifier: Modifier, volume: @Composable () -> Unit, used: @Composable () -> Unit, growth: @Composable () -> Unit, writes: @Composable () -> Unit, state: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(2.5f)) { volume() }
        Box(Modifier.weight(1.75f)) { used() }
        Box(Modifier.weight(1f)) { growth() }
        Box(Modifier.weight(1.35f)) { writes() }
        Box(Modifier.weight(1.75f)) { state() }
    }
}

private fun usedLabel(volume: VolumeState) = "${volume.usedBytes?.let(::sizeLabel) ?: "—"} / ${sizeLabel(volume.sizeBytes)}"
private fun growthLabel(volume: VolumeState) = volume.growth7d?.let { if (abs(it) < 1048576) "steady" else (if (it > 0) "+" else "") + sizeLabel(it) } ?: "—"

@Composable
private fun VolumeName(volume: VolumeState) {
    Column {
        Text(volume.name, color = DeskColors.text, fontFamily = GeistMono, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        Text(volume.namespace.ifBlank { "No claim" }, color = DeskColors.muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun VolumeStateLine(volume: VolumeState) {
    val (label, health) = volumeStatus(volume)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        StateMark(health, 11.dp)
        Text(label, color = stateInk(health), fontSize = 14.sp, fontWeight = if (health == DomainHealth.Healthy || health == DomainHealth.Unknown) FontWeight.Normal else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun stateInk(health: DomainHealth): Color = when (health) { DomainHealth.Critical -> Glance.critText; DomainHealth.Warning -> Glance.warnText; else -> Glance.unknown }

@Composable
private fun VolumeRow(volume: VolumeState, modifier: Modifier) {
    @Composable fun figure(text: String, warn: Boolean = false) = Text(text, Modifier.fillMaxWidth(), color = if (warn) Glance.warnText else DeskColors.text, fontSize = 14.sp,
        fontWeight = if (warn) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.End, maxLines = 1)
    VolumeColumns(modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 7.dp), { VolumeName(volume) },
        { figure(usedLabel(volume), (volume.usedRatio ?: 0.0) > .8) }, { figure(growthLabel(volume)) }, { figure(volume.writesPerDay?.let(::writtenLabel) ?: "—", volume.churn) }, { VolumeStateLine(volume) })
}

@Composable
private fun VolumeCard(volume: VolumeState, modifier: Modifier) {
    Column(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Box(Modifier.weight(1f)) { VolumeName(volume) }; VolumeStateLine(volume) }
        Text("${usedLabel(volume)} · 7 days ${growthLabel(volume)} · writes ${volume.writesPerDay?.let { writtenLabel(it) + "/day" } ?: "—"}", color = Glance.unknown, fontSize = 13.sp, lineHeight = 18.sp)
    }
}
