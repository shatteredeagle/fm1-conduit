package fm1.conduit

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fm1.core.*

private val BRAND_BLURB = "Not affiliated with M-VAVE. Firmware list: The Firmware Hub – https://thefirmwarehub.com (CC BY 4.0). " +
    "Firmware descriptions and pictures belong to their makers."

@Composable
fun ConduitApp(vm: ConduitViewModel) {
    var tab by remember { mutableIntStateOf(0) }
    // Leaving the app screen must not interrupt a write: swallow Back while one is running.
    androidx.activity.compose.BackHandler(enabled = vm.flow is Flow.Running) { }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { if (android.os.Build.VERSION.SDK_INT >= 33) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    val sel = vm.selected
    Scaffold(
        bottomBar = {
            NavigationBar {
                listOf("Device" to Icons.Filled.Home, "Firmware" to Icons.Filled.Build, "Library" to Icons.AutoMirrored.Filled.List, "About" to Icons.Filled.Info)
                    .forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i; vm.selected = null }, icon = { Icon(icon, null) }, label = { Text(label) })
                    }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                tab == 1 && sel != null -> DetailScreen(vm, sel)
                tab == 0 -> DeviceScreen(vm)
                tab == 1 -> CatalogScreen(vm)
                tab == 2 -> LibraryScreen(vm)
                else -> AboutScreen(vm)
            }
        }
    }
    FlowDialogs(vm)
    if (vm.showAdd) AddSourceDialog(vm)
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

// ------------------------------------------------------------------ Device
@Composable
private fun DeviceScreen(vm: ConduitViewModel) {
    val devices by vm.transport.devices.collectAsState()
    LaunchedEffect(devices.size) { vm.readDevice() }
    val p = vm.probe
    Page {
        Text("FM-1 Conduit", style = MaterialTheme.typography.headlineSmall)
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val fm = devices.map { it.second }.filter { it.looksLikeFm1() }
            when {
                p is Probe.InUpdateMode -> { Text("FM-1 is in update mode", style = MaterialTheme.typography.titleMedium); Text("Answered as: ${p.identity ?: "(no identity reply)"}. An install was interrupted; choose the same firmware to resume.") }
                p is Probe.Running -> { Text("Connected: ${p.identity.text}", style = MaterialTheme.typography.titleMedium)
                    Text(if (p.identity.isStock) "Stock M-VAVE firmware." else "Custom firmware." + (fm.firstOrNull()?.let { " (appears to the phone as \"${it.name}\")" } ?: "")) }
                p is Probe.Silent -> { Text("Found a MIDI device, but it did not answer", style = MaterialTheme.typography.titleMedium); Text("Is it an FM-1 running a firmware that supports the identity request?") }
                vm.probing -> Text("Checking…")
                fm.isEmpty() -> { Text("No FM-1 found", style = MaterialTheme.typography.titleMedium); Text("Connect it to the phone with a USB data cable (OTG adapter if needed) and switch it on.") }
                else -> Text("Found: " + fm.joinToString { it.name })
            }
            OutlinedButton(onClick = { vm.readDevice() }, enabled = !vm.probing) { Text("Check again") }
        } }
        vm.updates.firstOrNull()?.let { u ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(u.text)
                    if (u.latest != null) Button(onClick = { vm.installEntry(u.latest!!) }) { Text("Update to ${u.latest!!.version ?: "latest"}") }
                }
            }
        }
        vm.advice().takeIf { it.isNotEmpty() }?.let { lines ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { lines.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) } }
            }
        }
        val others = devices.map { it.second }.filter { !it.looksLikeFm1() }
        if (others.isNotEmpty() && p !is Probe.Running) {
            Text("Not seeing your FM-1? Some units appear under another MIDI name. Tap one to treat it as the FM-1:", style = MaterialTheme.typography.bodySmall)
            others.forEach { d -> OutlinedButton(onClick = { vm.treatAsFm1(d.name) }) { Text(d.name) } }
        }
        val pending = vm.pendingResume()
        if (pending != null && (p is Probe.InUpdateMode)) {
            Button(onClick = { vm.installFile(pending.second) }, modifier = Modifier.fillMaxWidth()) { Text("Resume: ${pending.first}") }
        }
        Button(onClick = { vm.returnToStock() }, modifier = Modifier.fillMaxWidth(), enabled = vm.catalog?.stock != null) { Text("Return to stock V15") }
        Text("Before any install: make sure the FM-1 is charged or plugged into its own power (it can be on a charger and connected to the phone at the same time), use a good cable, and keep this app open. A write takes about a minute; " +
            "a cut during it can leave the unit unresponsive.", style = MaterialTheme.typography.bodySmall)
        Text("Attached MIDI devices: " + (devices.joinToString { it.second.name }.ifEmpty { "none" }), style = MaterialTheme.typography.bodySmall)
    }
}

// ------------------------------------------------------------------ Catalog
@Composable
private fun CatalogScreen(vm: ConduitViewModel) {
    val cat = vm.catalog
    var q by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Firmware", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp))
        OutlinedTextField(q, { q = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        val all = cat?.fm1 ?: emptyList()
        val kinds = all.map { it.kind }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(8)
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FilterChip(kind == null, { kind = null }, label = { Text("All") }) }
            item { FilterChip(vm.hideBeta, { vm.hideBeta = !vm.hideBeta }, label = { Text("Hide beta") }) }
            items(kinds) { k -> FilterChip(kind == k, { kind = if (kind == k) null else k }, label = { Text(k) }) }
        }
        // Name matches first (exact, then prefix, then substring), then author, then description.
        fun rank(e: CatalogEntry) = when {
            q.isBlank() -> 0
            e.name.equals(q, true) -> 0
            e.name.startsWith(q, true) -> 1
            e.name.contains(q, true) -> 2
            e.author.contains(q, true) -> 3
            else -> 4
        }
        val shown = all.filter { !(vm.hideBeta && it.beta) && (kind == null || it.kind == kind) && (q.isBlank() || it.name.contains(q, true) || it.author.contains(q, true) || it.what.contains(q, true)) }
            .sortedWith(compareBy({ rank(it) }, { it.name.lowercase() }))
        Text("${shown.size} of ${all.size} · ${vm.catalogStatus}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(shown, key = { it.id }) { e -> EntryCard(vm, e) }
            item { Text(BRAND_BLURB, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp)) }
        }
    }
}

@Composable
private fun EntryCard(vm: ConduitViewModel, e: CatalogEntry) {
    Card(Modifier.fillMaxWidth().clickable { vm.selected = e }) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(e.name, style = MaterialTheme.typography.titleMedium)
            Text(listOfNotNull(e.version, if (e.beta) "beta" else null).joinToString(" · "), style = MaterialTheme.typography.labelMedium)
        }
        Text("${e.author} · ${e.kind}" + (e.license?.let { " · $it" } ?: ""), style = MaterialTheme.typography.labelMedium)
        Text(e.what, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        val installed = e.sha256 != null && vm.installedSha() == e.sha256
        val update = vm.updates.any { it.latest?.id == e.id }
        val badge = when { update -> "Update available (you have an older build)"; installed -> "Installed"; e.sha256?.let { vm.store.has(it) } == true -> "Downloaded"; else -> null }
        badge?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
    } }
}

@Composable
private fun DetailScreen(vm: ConduitViewModel, e: CatalogEntry) {
    val uri = LocalUriHandler.current
    androidx.activity.compose.BackHandler { vm.selected = null }
    Page {
        TextButton(onClick = { vm.selected = null }) { Text("‹ Back") }
        Text(e.name, style = MaterialTheme.typography.headlineSmall)
        Text("by ${e.author}" + (e.version?.let { " · v$it" } ?: "") + (e.date?.let { " · $it" } ?: ""))
        if (e.beta) Text("Beta release", color = MaterialTheme.colorScheme.error)
        Text(e.what)
        Text(listOfNotNull(e.license?.let { "License: $it" }, e.size?.let { "Size: ${it / 1024} KiB" }, "Identity: ${e.product ?: "?"}", "Flash chip: ${when (e.chip) { "old" -> "first-generation chip only (on newer FM-1s it will not save or update)"; "new" -> "knows both chips (safe on every unit)"; else -> "any" }}").joinToString("\n"),
            style = MaterialTheme.typography.bodySmall)
        e.sha256?.let { Text("SHA-256 $it", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall) }
        Button(onClick = { vm.installEntry(e) }, modifier = Modifier.fillMaxWidth()) { Text("Install on FM-1") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            e.repo?.let { r -> OutlinedButton(onClick = { uri.openUri("https://github.com/$r") }) { Text("Source") } }
            e.editor?.let { u -> OutlinedButton(onClick = { uri.openUri(u) }) { Text("Editor") } }
            e.release?.let { u -> OutlinedButton(onClick = { uri.openUri(u) }) { Text("Release") } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            e.cheat?.takeIf { it.startsWith("http") }?.let { u -> OutlinedButton(onClick = { uri.openUri(u) }) { Text("Cheat sheet") } }
            e.play?.let { u -> OutlinedButton(onClick = { uri.openUri(u) }) { Text("Try in browser") } }
            e.video?.takeIf { it.startsWith("http") }?.let { u -> OutlinedButton(onClick = { uri.openUri(u) }) { Text("Video") } }
        }
        Text("Description and details are provided by the firmware's maker${e.repo?.let { " (github.com/$it)" } ?: ""}. Listing: The Firmware Hub.", style = MaterialTheme.typography.bodySmall)
    }
}

// ------------------------------------------------------------------ Library
@Composable
private fun LibraryScreen(vm: ConduitViewModel) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importFile(u) }
    Page {
        Text("Library", style = MaterialTheme.typography.headlineSmall)
        Text("Packages stored on this phone. Keep a copy of what you flash so you can go back.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pick.launch(arrayOf("*/*")) }) { Text("Import file") }
            OutlinedButton(onClick = { vm.showAdd = true }) { Text("Add from link / GitHub") }
        }
        if (vm.historyList.isNotEmpty()) {
            Text("Installed with Conduit", style = MaterialTheme.typography.titleMedium)
            vm.historyList.reversed().take(8).forEachIndexed { i, r ->
                val fmt = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(r.at))
                Text("${if (i == 0) "▶ " else "   "}${r.name}${r.version?.let { " $it" } ?: ""} · $fmt" + if (i == 0) "  (current)" else "", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (vm.library.isEmpty()) Text("Nothing here yet. Downloaded and imported packages appear in this list.")
        vm.library.forEach { (f, pkg) ->
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(pkg?.product ?: "Unreadable package", style = MaterialTheme.typography.titleMedium)
                Text("${f.length() / 1024} KiB · ${f.name.take(12)}…", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                val named = vm.catalog?.entries?.firstOrNull { it.sha256 == f.name.removeSuffix(".fwsc") }
                named?.let { Text(it.name + (it.version?.let { v -> " $v" } ?: ""), style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pkg != null) Button(onClick = { vm.installFile(f) }) { Text("Install") }
                    TextButton(onClick = { vm.deleteFromLibrary(f) }) { Text("Delete") }
                }
            } }
        }
    }
}

// ------------------------------------------------------------------ About
@Composable
private fun AboutScreen(vm: ConduitViewModel) {
    val uri = LocalUriHandler.current
    Page {
        Text("About", style = MaterialTheme.typography.headlineSmall)
        Text("FM-1 Conduit is an independent firmware manager for the M-VAVE FM-1. It is not made by or affiliated with M-VAVE.")
        Text(vm.catalog?.attribution ?: "Firmware list: The Firmware Hub – https://thefirmwarehub.com")
        OutlinedButton(onClick = { uri.openUri("https://thefirmwarehub.com") }) { Text("thefirmwarehub.com") }
        Text("The firmware list is licensed CC BY 4.0. Card texts and pictures belong to their makers, who are named on each firmware page.", style = MaterialTheme.typography.bodySmall)
        Text(vm.catalogStatus, style = MaterialTheme.typography.bodySmall)
        Text("Stock firmware V15 is © M-VAVE, redistributed under Apache-2.0 by M-VAVE's open FM1 Open project.", style = MaterialTheme.typography.bodySmall)
        Text("Version ${SelfUpdater.versionName(LocalContext.current)} · Flashing is at your own risk; make sure the FM-1 is charged or on its own power during a write.", style = MaterialTheme.typography.bodySmall)
        Text("Settings", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(vm.alertsEnabled, { vm.setAlerts(it) })
            Text("Alert me when a newer build of the firmware I installed is listed (checked daily)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
        var feed by remember { mutableStateOf(vm.feedUrl) }
        OutlinedTextField(feed, { feed = it; vm.setFeed(it) }, label = { Text("App update feed (https://…/latest.json)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.checkAppUpdate() }) { Text("Check for app update") }
            vm.appUpdate?.let { f -> Button(onClick = { vm.installAppUpdate() }) { Text("Install ${f.version}") } }
        }
        if (vm.appUpdateMsg.isNotEmpty()) Text(vm.appUpdateMsg, style = MaterialTheme.typography.bodySmall)
        Text("The first time, Android may ask you to allow installs from this app, and Google Play Protect may ask to scan the update: approve both. Samsung's Auto Blocker, if on, blocks updates like this.", style = MaterialTheme.typography.labelSmall)
        vm.appUpdate?.notes?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text("If something goes wrong", style = MaterialTheme.typography.titleMedium)
        Text("• Black screen and three key-light flashes: the FM-1 is in update mode. Leave it powered, reconnect it, and use Resume on the Device tab. Do not power-cycle it twice in a row.\n" +
            "• Does not start properly: hold OCT− while switching it on. It then waits for an update over USB; connect it and install V15 or any firmware from this app.\n" +
            "• Still stuck: on Felucca-family firmware hold OCT− + OCT+ for 5 s to enter the chip's download mode; some firmwares use REC at power-on.\n" +
            "• Download mode shows on a computer as a USB disk (4C4A:8057). Use a computer tool such as M-Flasher to restore a backup or stock V15.\n" +
            "• Nothing on USB at all: leave it on for two minutes, or try three quick restarts; if still dead, a USB_KEY dongle is needed.\n" +
            "Source: the community FM-1 wiki, Recovery page. Make a full flash backup with a computer tool while the unit works.", style = MaterialTheme.typography.bodySmall)
    }
}

// ------------------------------------------------------------------ Install flow dialogs
@Composable
private fun FlowDialogs(vm: ConduitViewModel) {
    val f = vm.flow ?: return
    when (f) {
        is Flow.Preparing -> AlertDialog(onDismissRequest = {}, title = { Text(f.title) }, text = {
            Column { Text(f.text); Spacer(Modifier.height(8.dp)); if (f.frac != null) LinearProgressIndicator(progress = { f.frac }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) } },
            confirmButton = {}, dismissButton = { TextButton(onClick = { vm.dismiss() }) { Text("Cancel") } })
        is Flow.Error -> AlertDialog(onDismissRequest = { vm.dismiss() }, title = { Text("Problem") }, text = { Text(f.message) }, confirmButton = { TextButton(onClick = { vm.dismiss() }) { Text("OK") } })
        is Flow.Confirm -> ConfirmDialog(vm, f)
        is Flow.Running -> RunningScreen(vm, f)
        is Flow.Finished -> FinishedDialog(vm, f)
    }
}

@Composable
private fun ConfirmDialog(vm: ConduitViewModel, f: Flow.Confirm) {
    val blocked = Preflight.blocked(f.problems)
    var ack by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { vm.dismiss() },
        title = { Text("Install ${f.title}?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Package identity ${f.pkg.product} · ${f.pkg.raw.size / 1024} KiB", style = MaterialTheme.typography.bodySmall)
            f.problems.forEach { p ->
                Text((if (p.severity == Severity.BLOCK) "✖ " else if (p.severity == Severity.WARN) "⚠ " else "ℹ ") + p.message,
                    color = if (p.severity == Severity.BLOCK) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
            if (!blocked) Row(Modifier.clickable { ack = !ack }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(ack, { ack = it })
                Text("The FM-1 is charged or on its own power, the cable is secure, and I understand a failed write can leave it unresponsive.", style = MaterialTheme.typography.bodySmall)
            }
        } },
        confirmButton = { TextButton(onClick = { vm.confirm() }, enabled = !blocked && ack) { Text("Install") } },
        dismissButton = { TextButton(onClick = { vm.dismiss() }) { Text(if (blocked) "Close" else "Cancel") } },
    )
}

@Composable
private fun RunningScreen(vm: ConduitViewModel, f: Flow.Running) {
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(f.title, style = MaterialTheme.typography.titleLarge)
                Text(f.text, style = MaterialTheme.typography.titleSmall)
                if (f.frac != null) LinearProgressIndicator(progress = { f.frac }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                if (f.phase in listOf(Phase.STAGING, Phase.WAIT_LOADER, Phase.WRITING, Phase.WAIT_RETURN))
                    Text("Do not unplug the FM-1 and keep this screen open.", color = MaterialTheme.colorScheme.error)
                SelectionContainer { Text(f.log.takeLast(6).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall) }
                val canCancel = f.phase in listOf(Phase.CHECKING, Phase.STAGING) && (f.frac ?: 0f) < 0.98f
                if (canCancel) TextButton(onClick = { vm.cancel() }) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun FinishedDialog(vm: ConduitViewModel, f: Flow.Finished) {
    val r = f.result
    val (title, body) = when (r) {
        is UpdateResult.Success -> (if (r.verified) "Done" else "Finished") to
            (if (r.verified) "The FM-1 now reports ${r.identity}." else "The install finished, but the unit reports ${r.identity ?: "nothing"} instead of ${f.pkg.product}. It may use a different identity scheme; check the FM-1.")
        is UpdateResult.DryRunOk -> "Finished" to "Unexpected result: ${r.identity}"
        is UpdateResult.Refused -> "Not installed" to r.problems.filter { it.severity != Severity.INFO }.joinToString("\n") { it.message }
        is UpdateResult.Failed -> (if (r.resumable) "Interrupted" else "Failed") to r.message
    }
    AlertDialog(onDismissRequest = { vm.dismiss() }, title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(body)
            if (r is UpdateResult.Failed) Recovery.forFailure(r).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            Text(f.log.takeLast(12).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            val ctx = LocalContext.current
            TextButton(onClick = { ctx.startActivity(vm.shareReport()) }) { Text("Share report") } } },
        confirmButton = { if (r is UpdateResult.Failed && r.resumable) TextButton(onClick = { vm.resume() }) { Text("Resume") } else TextButton(onClick = { vm.dismiss() }) { Text("OK") } },
        dismissButton = { if (r is UpdateResult.Failed && r.resumable) TextButton(onClick = { vm.dismiss() }) { Text("Close") } })
}


@Composable
private fun AddSourceDialog(vm: ConduitViewModel) {
    var url by remember { mutableStateOf("") }
    var sha by remember { mutableStateOf("") }
    var gh by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { vm.showAdd = false },
        title = { Text("Add firmware") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("From a link", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(url, { url = it }, label = { Text("https:// link to a .fwsc") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(sha, { sha = it }, label = { Text("SHA-256 (recommended)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Without a SHA-256 the package cannot be checked against what the author published; you will be warned before installing.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { vm.installFromUrl(url.trim(), sha.trim().lowercase().ifBlank { null }) }, enabled = url.isNotBlank()) { Text("Download and check") }
            HorizontalDivider()
            Text("From a GitHub release", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(gh, { gh = it }, label = { Text("owner/repo or github.com link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { vm.lookupGithub(gh) }, enabled = gh.isNotBlank()) { Text("Look up latest release") }
            if (vm.addMsg.isNotEmpty()) Text(vm.addMsg, style = MaterialTheme.typography.bodySmall)
            vm.githubAssets.forEach { a ->
                OutlinedButton(onClick = { vm.installAsset(a) }, modifier = Modifier.fillMaxWidth()) {
                    Text("${a.name} ${a.tag}" + if (a.sha256 != null) "  ✓ digest" else "  (no digest)")
                }
            }
        } },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { vm.showAdd = false }) { Text("Close") } },
    )
}
