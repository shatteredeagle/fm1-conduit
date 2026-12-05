package fm1.conduit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import fm1.core.Preflight
import fm1.core.Severity
import fm1.core.backup.Backups
import java.io.File

/** "Restore a backup": review, run and result screens. State and logic live in ConduitViewModel (startBackupRestore and friends). */
enum class BackupRestoreKind { DONE, REFUSED, FAILED }

fun Flow?.isBackupRestore() = this is Flow.BackupRestoreConfirm || this is Flow.BackupRestoring || this is Flow.BackupRestoreDone

/** Library, Backups list: the Restore button for a GR!MM backup. */
@Composable
fun BackupRestoreButton(vm: ConduitViewModel, f: File) {
    FilledTonalButton({ vm.startBackupRestore(f) }, enabled = vm.flow == null && vm.editor == null, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Restore") }
}

@Composable
fun BackupRestoreNote() {
    Text("Restore not available yet", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun BackupRestoreScreen(vm: ConduitViewModel, f: Flow) {
    val cs = MaterialTheme.colorScheme
    val stepNow = when (f) { is Flow.BackupRestoreConfirm -> 0; is Flow.BackupRestoring -> 1; else -> 2 }
    Surface(Modifier.fillMaxSize(), color = cs.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("Review", "Restore", "Done").forEachIndexed { i, l ->
                    Box(Modifier.size(22.dp).background(if (i < stepNow) Brand.Ok else if (i == stepNow) cs.primary else cs.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
                        if (i < stepNow) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = cs.surface) else Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = if (i == stepNow) cs.onPrimary else cs.onSurfaceVariant)
                    }
                    Text(l, style = MaterialTheme.typography.labelLarge, color = if (i <= stepNow) cs.onSurface else cs.onSurfaceVariant)
                    if (i < 2) HorizontalDivider(Modifier.width(24.dp), color = cs.outlineVariant)
                }
            }
            when (f) {
                is Flow.BackupRestoreConfirm -> ConfirmPane(vm, f)
                is Flow.BackupRestoring -> RunningPane(f)
                is Flow.BackupRestoreDone -> DonePane(vm, f)
                else -> {}
            }
        }
    }
}

@Composable
private fun ColumnScope.ConfirmPane(vm: ConduitViewModel, f: Flow.BackupRestoreConfirm) {
    val cs = MaterialTheme.colorScheme
    val blocked = Preflight.blocked(f.problems)
    var ack by remember { mutableStateOf(false) }
    val date = f.backup.created.take(16).replace('T', ' ') + " UTC"
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (f.allowUndo) "Restore a backup" else "Restore the safety copy", style = MaterialTheme.typography.headlineSmall)
        Text("${Backups.label(f.backup.family)} ${f.backup.firmware} · saved $date", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("What will happen", style = MaterialTheme.typography.titleSmall)
                Text("The unit's settings, slots A to D and its 64 sounds are replaced with the ones in this backup, from ${f.backup.firmware} on $date.", style = MaterialTheme.typography.bodyMedium)
                Text("Samples are not touched.", style = MaterialTheme.typography.bodyMedium)
                Text("First, Conduit saves a safety copy of what is on the unit now, so you can go back. If that copy cannot be saved, nothing is written.", style = MaterialTheme.typography.bodyMedium)
            }
        }
        f.problems.forEach { NoteRow(it.message, it.severity) }
        if (!blocked) {
            NoteRow("Close the maker's editor if it is open, and keep the FM-1 connected and powered during the restore.", Severity.INFO)
            Row(Modifier.clickable { ack = !ack }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(ack, { ack = it })
                Text("The FM-1 is running GR!MM, the cable is secure, and I understand its settings, slots and sounds will be replaced.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    Button({ vm.confirmBackupRestore() }, Modifier.fillMaxWidth().height(54.dp), enabled = !blocked && ack, shape = MaterialTheme.shapes.large) { Text("Restore", style = MaterialTheme.typography.titleSmall) }
    TextButton({ vm.dismiss() }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (blocked) "Close" else "Cancel") }
}

@Composable
private fun ColumnScope.RunningPane(f: Flow.BackupRestoring) {
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        ChipGlyph(96.dp, Brand.Amber)
        Spacer(Modifier.height(20.dp))
        Text("Restoring backup", style = MaterialTheme.typography.titleLarge)
        Text(f.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(progress = { f.frac }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        NoteRow("Do not unplug the FM-1 and keep this screen open.", Severity.WARN)
    }
}

@Composable
private fun ColumnScope.DonePane(vm: ConduitViewModel, f: Flow.BackupRestoreDone) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        if (f.kind == BackupRestoreKind.DONE) SuccessIcon(72.dp) else Icon(Icons.Filled.Warning, null, tint = Brand.Amber, modifier = Modifier.size(72.dp))
        Text(when (f.kind) { BackupRestoreKind.DONE -> "Backup restored"; BackupRestoreKind.REFUSED -> "Nothing changed"; BackupRestoreKind.FAILED -> if (f.offerUndo) "Restore did not finish" else "Not restored" },
            style = MaterialTheme.typography.headlineSmall)
        Text(f.message, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
        when (f.kind) {
            BackupRestoreKind.DONE -> {
                Text("The unit now matches the backup. Samples were not touched.", style = MaterialTheme.typography.bodyMedium)
                if (f.safetyFile != null) Text("The safety copy of what was there before is under Library, Backups.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            BackupRestoreKind.REFUSED -> Text("The unit was not changed.", style = MaterialTheme.typography.bodyMedium)
            BackupRestoreKind.FAILED -> if (f.offerUndo) NoteRow("Some data on the unit was already replaced, so it may be a mix of the old and the backup. Restoring the safety copy puts back what was there before.", Severity.WARN)
        }
    }
    if (f.offerUndo && f.safetyFile != null) Button({ vm.restoreSafetyCopy() }, Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.large) { Text("Restore the safety copy", style = MaterialTheme.typography.titleSmall) }
    TextButton({ vm.dismiss() }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (f.kind == BackupRestoreKind.DONE) "Done" else "Close") }
}
