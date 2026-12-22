package dev.olympus.desk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.olympus.desk.data.Actions
import dev.olympus.desk.data.RestartTarget

/** A cluster write the user must confirm: what it does, what it won't fix, and what runs on Confirm. */
internal data class PendingAction(
    val verb: String, val target: String, val does: String, val wontFix: String, val done: String,
    val destructive: Boolean = false, val run: (Pair<String, String>) -> String?
)

internal fun restartAction(target: RestartTarget) = PendingAction(
    "Restart", "${target.namespace}/${target.name}",
    "Rolling restart of the ${target.kind}. With a single replica, the app may be down until the new pod is ready.",
    "A bad image or configuration. Change that in Git.", "Restarting ${target.name}"
) { Actions.restart(it, target) }

internal fun deletePodAction(namespace: String, pod: String) = PendingAction(
    "Delete", "$namespace/$pod",
    "Removes this pod. Its controller creates a replacement. For a pod that is stuck.",
    "A bad image or configuration. The new pod would fail the same way.", "Deleted $pod", destructive = true
) { Actions.deletePod(it, namespace, pod) }

internal fun syncAction(app: String) = PendingAction(
    "Sync", app,
    "Asks Argo CD to apply what is in Git, the same as pressing Sync.",
    "A bad version that is already in Git. Revert it there first.", "Syncing $app"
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
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.widthIn(max = 480.dp).fillMaxWidth().clip(shape).background(Color(0xFF161A20)).border(1.dp, Color(0xFF262D36), shape).padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(buildAnnotatedString {
                append("${action.verb} ")
                withStyle(SpanStyle(fontFamily = GeistMono, fontSize = 19.sp)) { append(action.target) }
                append("?")
            }, Modifier.semantics { heading() }, color = DeskColors.text, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
            Fact("Does", action.does)
            Fact("Won't fix", action.wontFix)
            Fact("Logged", "In the backend's log. The same action on this target is blocked for a minute.")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DeskAction("Cancel", modifier = Modifier.weight(1f), click = cancel)
            DeskAction(action.verb, primary = true, modifier = Modifier.weight(1f), destructive = action.destructive, click = confirm)
        }
    }
}

@Composable
private fun Fact(label: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(label, Modifier.width(96.dp).padding(top = 2.dp))
        Text(text, Modifier.weight(1f), color = Glance.unknown, fontSize = 14.sp, lineHeight = 20.sp)
    }
}
