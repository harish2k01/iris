package dev.olympus.desk

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.olympus.desk.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Actions for a firing incident: logs, the allowlisted cluster writes (restart, delete pod, sync),
 * snooze and Argo CD. Writes appear only when the backend enables them and this phone allows them,
 * and each asks first.
 */
@Composable
internal fun IncidentActions(event: LabEvent, app: ServiceState?, open: (String) -> Unit) {
    if (event.state != "Firing") return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val writes = LiveRepository.actionsEnabled && context.getSharedPreferences("home-v3", 0).getBoolean("allowActions", true)
    var pending by remember(event.id) { mutableStateOf<PendingAction?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember(event.id) { mutableStateOf("") }
    val argo = LiveRepository.dashboardLinks["argo"]

    IncidentActionButtons(event, app, writes, busy, Snoozes.isSnoozed(event), argo != null, message,
        logs = { open("pod:${event.namespace}/${event.pod}@${event.node}#${if (event.id.startsWith("crashloop:")) "previous" else "logs"}") },
        ask = { pending = it },
        snooze = { minutes ->
            if (minutes == 0L) { Snoozes.clear(event); message = "Back on the glance" }
            else { Snoozes.snooze(event, minutes); message = "Snoozed for ${minutes / 60} h" }
        },
        openArgo = {
            if (argo != null && app != null) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${argo.trimEnd('/')}/applications/${Uri.encode(app.name)}"))) }
        })

    pending?.let { action ->
        ConfirmActionDialog(action, cancel = { pending = null }) {
            pending = null
            val pair = Pairing.read(context)
            if (pair == null) message = "Not connected"
            else if (!busy) {
                busy = true
                message = "Asking the backend…"
                scope.launch {
                    val error = withContext(Dispatchers.IO) { action.run(pair) }
                    busy = false
                    message = error ?: action.done
                }
            }
        }
    }
}

@Composable
internal fun IncidentActionButtons(
    event: LabEvent, app: ServiceState?, writes: Boolean, busy: Boolean, snoozed: Boolean, argoLink: Boolean, message: String,
    logs: () -> Unit, ask: (PendingAction) -> Unit, snooze: (Long) -> Unit, openArgo: () -> Unit
) {
    val full = Modifier.fillMaxWidth()
    val hasPod = event.pod.isNotBlank() && event.namespace.isNotBlank()
    val target = restartTargetFor(event.namespace, event.pod)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (message.isNotEmpty()) Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Glance.irisText, fontSize = 14.sp)
        if (hasPod) DeskAction("View logs", primary = true, modifier = full, click = logs)
        if (writes && target != null) DeskAction("Restart ${target.kind}…", enabled = !busy, modifier = full) { ask(restartAction(target)) }
        if (writes && hasPod) DeskAction("Delete pod…", enabled = !busy, modifier = full) { ask(deletePodAction(event.namespace, event.pod)) }
        if (writes && app != null) DeskAction("Sync ${app.name}…", enabled = !busy, modifier = full) { ask(syncAction(app.name)) }
        if (snoozed) DeskAction("Unsnooze", modifier = full) { snooze(0) }
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeskAction("Snooze 1 h", modifier = Modifier.weight(1.4f)) { snooze(60) }
            DeskAction("8 h", modifier = Modifier.weight(1f), description = "Snooze 8 hours") { snooze(480) }
        }
        if (argoLink && app != null) DeskAction("Open in Argo CD ↗", modifier = full, click = openArgo)
    }
}
