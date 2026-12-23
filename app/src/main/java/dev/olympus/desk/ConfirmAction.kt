package dev.olympus.desk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.olympus.desk.data.Actions
import dev.olympus.desk.data.RestartTarget

/** A cluster write the user must confirm: what it does, what it won't fix, and what runs on Confirm. */
internal data class PendingAction(
    val verb: String, val target: String, val explanation: String, val done: String, val run: (Pair<String, String>) -> String?
)

internal fun restartAction(target: RestartTarget) = PendingAction(
    "Restart", target.name, "Its pods are replaced with fresh ones. This won't help if the image or configuration itself is broken.", "Restarting ${target.name}"
) { Actions.restart(it, target) }

internal fun syncAction(app: String) = PendingAction(
    "Sync", app, "Argo CD applies what is in Git. This won't help if the version in Git is itself broken.", "Syncing $app"
) { Actions.sync(it, app) }

@Composable
internal fun ConfirmActionDialog(action: PendingAction, cancel: () -> Unit, confirm: () -> Unit) {
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        ImmersiveDialogWindow()
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(16.dp), contentAlignment = Alignment.Center) {
            ConfirmActionCard(action, cancel, confirm)
        }
    }
}

@Composable
internal fun ConfirmActionCard(action: PendingAction, cancel: () -> Unit, confirm: () -> Unit) {
    Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xFF181D23)).padding(horizontal = 28.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${action.verb} ${action.target}?", Modifier.semantics { heading() }, color = DeskColors.text, fontSize = 25.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold)
            Text(action.explanation, color = Glance.unknown, fontSize = 16.sp, lineHeight = 24.sp)
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val button = Modifier.weight(1f).heightIn(min = 52.dp)
            DeskAction("Cancel", modifier = button, click = cancel)
            DeskAction(action.verb, primary = true, modifier = button, click = confirm)
        }
    }
}
