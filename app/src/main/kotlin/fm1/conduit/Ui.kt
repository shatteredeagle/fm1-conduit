package fm1.conduit

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import fm1.core.*

private data class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val Tabs = listOf(
    Tab("Device", Icons.Filled.Home), Tab("Firmware", Icons.Filled.Build),
    Tab("Library", Icons.AutoMirrored.Filled.List), Tab("About", Icons.Filled.Info),
)

@Composable
fun ConduitApp(vm: ConduitViewModel) {
    var tab by remember { mutableIntStateOf(0) }
    // Leaving the app screen must not interrupt a write: swallow Back while one is running.
    BackHandler(enabled = vm.flow is Flow.Running) { }
    BackHandler(enabled = tab == 1 && vm.selected != null) { vm.selected = null }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { if (android.os.Build.VERSION.SDK_INT >= 33) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    val cs = MaterialTheme.colorScheme
    Scaffold(
        containerColor = cs.background,
        topBar = { TopBar(vm) { tab = 0; vm.selected = null } },
        bottomBar = {
            NavigationBar(containerColor = cs.surfaceContainer) {
                Tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i; vm.selected = null },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label, style = MaterialTheme.typography.labelMedium) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = cs.primaryContainer, selectedIconColor = cs.onPrimaryContainer,
                            selectedTextColor = cs.onSurface, unselectedIconColor = cs.onSurfaceVariant, unselectedTextColor = cs.onSurfaceVariant),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val sel = vm.selected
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
private fun TopBar(vm: ConduitViewModel, onStatus: () -> Unit) {
    val p = vm.probe
    val idle = MaterialTheme.colorScheme.outline
    val (text, color) = when {
        p is Probe.Running -> p.identity.text to Brand.Ok
        p is Probe.InUpdateMode -> "Update mode" to Brand.Amber
        p == Probe.Silent -> "No reply" to Brand.Amber
        else -> "No unit" to idle
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        ChipGlyph(32.dp, color)
        Spacer(Modifier.width(10.dp))
        Text("Conduit", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.weight(1f))
        StatusPill(text, color, Modifier.clickable(onClick = onStatus))
    }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

// ------------------------------------------------------------------ Device
private data class DevState(val label: String, val title: String, val sub: String, val color: Color)

@Composable
private fun DeviceScreen(vm: ConduitViewModel) {
    val devices by vm.transport.devices.collectAsState()
    LaunchedEffect(devices.size) { vm.readDevice() }
    val cs = MaterialTheme.colorScheme
    val p = vm.probe
    val fm = devices.map { it.second }.filter { it.looksLikeFm1() }
    val others = devices.map { it.second }.filter { !it.looksLikeFm1() }
    val st = when {
        p is Probe.Running -> DevState("CONNECTED", p.identity.text,
            if (p.identity.isStock) "Stock M-VAVE firmware" else "Custom firmware" + (fm.firstOrNull()?.let { " · appears as ${it.name}" } ?: ""), Brand.Ok)
        p is Probe.InUpdateMode -> DevState("UPDATE MODE", "Waiting for data", "An install was interrupted. It answered as ${p.identity ?: "no identity"}.", Brand.Amber)
        p == Probe.Silent -> DevState("NO ANSWER", "MIDI device found", "It did not answer the identity request.", Brand.Amber)
        vm.probing -> DevState("CHECKING", "Looking…", "Asking the FM-1 who it is", cs.outline)
        fm.isEmpty() -> DevState("NOT FOUND", "No FM-1", "Connect it with a USB data cable and switch it on.", cs.outline)
        else -> DevState("FOUND", fm.first().name, "Waiting for it to answer", cs.outline)
    }
    Page {
        Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChipGlyph(84.dp, st.color)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(st.label, style = MaterialTheme.typography.labelSmall, color = st.color)
                        Text(st.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(st.sub, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                }
                TextButton(onClick = { vm.readDevice() }, enabled = !vm.probing, modifier = Modifier.align(Alignment.End)) {
                    Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Check again")
                }
            }
        }
        vm.updates.firstOrNull()?.let { u ->
            Surface(color = cs.primaryContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(u.text, style = MaterialTheme.typography.bodyMedium, color = cs.onPrimaryContainer)
                    if (u.latest != null) Button(onClick = { vm.installEntry(u.latest!!) }) { Text("Update to ${u.latest!!.version ?: "latest"}") }
                }
            }
        }
        val pending = vm.pendingResume()
        if (pending != null && p is Probe.InUpdateMode) {
            Button(onClick = { vm.resumePending() }, Modifier.fillMaxWidth().height(52.dp)) { Text("Resume: ${pending.first}") }
        }
        vm.advice().forEach { NoteRow(it, Severity.INFO) }
        if (others.isNotEmpty() && p !is Probe.Running) {
            SectionTitle("Not seeing your FM-1?")
            Text("Some units appear under another MIDI name. Tap one to treat it as the FM-1.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            others.forEach { d -> FilledTonalButton(onClick = { vm.treatAsFm1(d.name) }) { Text(d.name) } }
        }
        SectionTitle("Actions")
        Surface(onClick = { vm.returnToStock() }, enabled = vm.catalog?.stock != null, color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Return to stock V15", style = MaterialTheme.typography.titleMedium)
                Text("The safe way back to M-VAVE's factory firmware.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        NoteRow("Before any install, make sure the FM-1 is charged or on its own power (it can be on a charger and connected to the phone at once), use a good cable, and keep this app open. A write takes about a minute.", Severity.INFO)
        Text("Attached MIDI: " + devices.joinToString { it.second.name }.ifEmpty { "none" }, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
    }
}

// ------------------------------------------------------------------ Firmware list
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogScreen(vm: ConduitViewModel) {
    val cs = MaterialTheme.colorScheme
    var q by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val all = vm.catalog?.fm1 ?: emptyList()
    val kinds = all.map { it.kind }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(8)
    // Name matches first (exact, prefix, substring), then author, then description; the chosen sort order breaks ties.
    fun rank(e: CatalogEntry) = when {
        q.isBlank() -> 0
        e.name.equals(q, true) -> 0
        e.name.startsWith(q, true) -> 1
        e.name.contains(q, true) -> 2
        e.author.contains(q, true) -> 3
        else -> 4
    }
    val shown = vm.sortOrder.apply(all.filter { !(vm.hideBeta && it.beta) && (kind == null || it.kind == kind) &&
        (q.isBlank() || it.name.contains(q, true) || it.author.contains(q, true) || it.what.contains(q, true)) }).sortedBy { rank(it) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("Firmware", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.weight(1f))
                Text("${shown.size} of ${all.size}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(50),
                placeholder = { Text("Search firmware or makers") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton({ q = "" }) { Icon(Icons.Filled.Clear, "Clear") } },
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = cs.surfaceContainer, unfocusedContainerColor = cs.surfaceContainer,
                    unfocusedBorderColor = Color.Transparent, focusedBorderColor = cs.primary))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(kind == null, { kind = null }, label = { Text("All") }) }
                items(kinds) { k -> FilterChip(kind == k, { kind = if (kind == k) null else k }, label = { Text(k) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    TextButton(onClick = { menu = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text("Sort: ${vm.sortOrder.label}", style = MaterialTheme.typography.labelLarge); Icon(Icons.Filled.ArrowDropDown, null)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        SortOrder.entries.forEach { o ->
                            DropdownMenuItem(text = { Text(o.label) }, onClick = { vm.setSort(o); menu = false },
                                trailingIcon = { if (o == vm.sortOrder) Icon(Icons.Filled.Check, null, tint = cs.primary) })
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                FilterChip(vm.hideBeta, { vm.hideBeta = !vm.hideBeta }, label = { Text("Hide beta") })
            }
        }
        if (all.isEmpty()) Text(vm.catalogStatus, Modifier.padding(24.dp), color = cs.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shown, key = { it.id }) { e -> EntryCard(vm, e) }
            item {
                Text(vm.catalogStatus + "\nFirmware list: The Firmware Hub, thefirmwarehub.com (CC BY 4.0). Descriptions belong to their makers.",
                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryCard(vm: ConduitViewModel, e: CatalogEntry) {
    val cs = MaterialTheme.colorScheme
    val installed = e.sha256 != null && vm.installedSha() == e.sha256
    val update = vm.updates.any { it.latest?.id == e.id }
    val downloaded = e.sha256?.let { vm.store.has(it) } == true
    Surface(onClick = { vm.selected = e }, shape = MaterialTheme.shapes.large, color = cs.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(e.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("by ${e.author}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                e.version?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp)) }
            }
            Text(e.what, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (e.kind.isNotEmpty()) KindLabel(e.kind)
                e.stars?.takeIf { it > 0 }?.let { Text("★ $it", style = MaterialTheme.typography.labelMedium, color = Brand.Amber) }
                e.license?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
                e.size?.let { Text("${it / 1024} KB", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (update) Badge("UPDATE AVAILABLE", cs.primaryContainer, cs.onPrimaryContainer)
                else if (installed) Badge("INSTALLED", cs.tertiaryContainer, cs.onTertiaryContainer)
                else if (downloaded) Badge("DOWNLOADED", cs.secondaryContainer, cs.onSecondaryContainer)
                if (e.beta) Badge("BETA", cs.errorContainer, cs.onErrorContainer)
                if (e.chip == "old") Badge("OLDER CHIP ONLY", cs.primaryContainer, cs.onPrimaryContainer)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailScreen(vm: ConduitViewModel, e: CatalogEntry) {
    val cs = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current
    var details by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ vm.selected = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Firmware", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(e.name, style = MaterialTheme.typography.headlineMedium)
            Text("by ${e.author}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (e.kind.isNotEmpty()) KindLabel(e.kind)
            e.version?.let { Text("v$it", style = MaterialTheme.typography.labelLarge) }
            e.date?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
            if (e.beta) Badge("BETA", cs.errorContainer, cs.onErrorContainer)
            if (e.sha256 != null && vm.installedSha() == e.sha256) Badge("INSTALLED", cs.tertiaryContainer, cs.onTertiaryContainer)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Size", e.size?.let { "${it / 1024} KB" } ?: "?", Modifier.weight(1f))
            StatTile("License", e.license ?: "n/a", Modifier.weight(1f))
            StatTile("Stars", e.stars?.toString() ?: "n/a", Modifier.weight(1f))
        }
        Text(e.what, style = MaterialTheme.typography.bodyLarge)
        if (e.chip == "old") NoteRow("Built for the first FM-1s' flash chip only. On newer units (chip 0xB36014) it does not write the flash: saves vanish and updates fail. You can recover by holding OCT− while switching on.", Severity.WARN)
        else NoteRow("Knows both flash chips: safe on every unit.", Severity.INFO)
        Button(onClick = { vm.installEntry(e) }, Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.large) {
            Text("Install on FM-1", style = MaterialTheme.typography.titleSmall)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            e.repo?.let { r -> AssistChip({ uri.openUri("https://github.com/$r") }, { Text("Source") }) }
            e.editor?.let { u -> AssistChip({ uri.openUri(u) }, { Text("Editor") }) }
            e.release?.let { u -> AssistChip({ uri.openUri(u) }, { Text("Release") }) }
            e.cheat?.takeIf { it.startsWith("http") }?.let { u -> AssistChip({ uri.openUri(u) }, { Text("Cheat sheet") }) }
            e.play?.let { u -> AssistChip({ uri.openUri(u) }, { Text("Try in browser") }) }
            e.video?.takeIf { it.startsWith("http") }?.let { u -> AssistChip({ uri.openUri(u) }, { Text("Video") }) }
        }
        Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.animateContentSize()) {
            Column(Modifier.fillMaxWidth().clickable { details = !details }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Technical details", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Icon(if (details) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
                }
                if (details) {
                    Text("Identity  ${e.product ?: "?"}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    e.sha256?.let { Text("SHA-256  $it", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                    Text("Flash chip  " + when (e.chip) { "old" -> "first generation only"; "new" -> "both generations"; else -> "any" }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text("Description and details come from the firmware's maker${e.repo?.let { " (github.com/$it)" } ?: ""}. Listing: The Firmware Hub.",
            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 24.dp))
    }
}

// ------------------------------------------------------------------ Library
@Composable
private fun LibraryScreen(vm: ConduitViewModel) {
    val cs = MaterialTheme.colorScheme
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importFile(u) }
    Page {
        Text("Library", style = MaterialTheme.typography.headlineSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ pick.launch(arrayOf("*/*")) }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Import file") }
            OutlinedButton({ vm.showAdd = true }) { Text("From link or GitHub") }
        }
        if (vm.historyList.isNotEmpty()) {
            SectionTitle("Installed with Conduit")
            vm.historyList.reversed().take(8).forEachIndexed { i, r ->
                val fmt = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(r.at))
                Surface(color = if (i == 0) cs.surfaceContainerHigh else cs.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(10.dp).background(if (i == 0) Brand.Ok else cs.outline, CircleShape))
                        Column(Modifier.weight(1f)) {
                            Text("${r.name}${r.version?.let { " $it" } ?: ""}", style = MaterialTheme.typography.titleSmall)
                            Text("$fmt · ${r.source}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        }
                        if (i == 0) Text("CURRENT", style = MaterialTheme.typography.labelSmall, color = Brand.Ok)
                    }
                }
            }
        }
        SectionTitle("Stored packages")
        if (vm.library.isEmpty()) Text("Nothing here yet. Downloaded and imported packages appear in this list so you can go back to them.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        vm.library.forEach { (f, pkg) ->
            val named = vm.catalog?.entries?.firstOrNull { it.sha256 == f.name.removeSuffix(".fwsc") }
            Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text((named?.name ?: pkg?.product ?: "Unreadable package") + (named?.version?.let { " $it" } ?: ""), style = MaterialTheme.typography.titleMedium)
                    Text("${pkg?.product ?: "?"} · ${f.length() / 1024} KB · ${f.name.take(10)}…", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (pkg != null) Button({ vm.installFile(f) }) { Text("Install") }
                        TextButton({ vm.deleteFromLibrary(f) }) { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Delete") }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ About
@Composable
private fun AboutScreen(vm: ConduitViewModel) {
    val cs = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current
    var help by remember { mutableStateOf(false) }
    Page {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            ChipGlyph(72.dp, Brand.Amber)
            Column {
                Text("FM-1 Conduit", style = MaterialTheme.typography.headlineSmall)
                Text("Version ${SelfUpdater.versionName(LocalContext.current)}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
        Text("An independent firmware manager for the M-VAVE FM-1. It is not made by or affiliated with M-VAVE. Flashing is at your own risk: make sure the FM-1 is charged or on its own power during a write.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        SectionTitle("Firmware list")
        Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(vm.catalog?.attribution ?: "Firmware list: The Firmware Hub – https://thefirmwarehub.com", style = MaterialTheme.typography.bodyMedium)
                Text("Licensed CC BY 4.0. Descriptions and pictures belong to their makers. Stock V15 is © M-VAVE, redistributed under Apache-2.0 by their open FM1 Open project.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                Text(vm.catalogStatus, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                OutlinedButton({ uri.openUri("https://thefirmwarehub.com") }) { Text("thefirmwarehub.com") }
            }
        }
        SectionTitle("Updates and alerts")
        Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Switch(vm.alertsEnabled, { vm.setAlerts(it) })
                    Text("Alert me when a newer build of the firmware I installed is listed (checked daily)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
                var feed by remember { mutableStateOf(vm.feedUrl) }
                OutlinedTextField(feed, { feed = it; vm.setFeed(it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("App update feed (https://…/latest.json)") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ vm.checkAppUpdate() }) { Text("Check for app update") }
                    vm.appUpdate?.let { f -> Button({ vm.installAppUpdate() }) { Text("Install ${f.version}") } }
                }
                if (vm.appUpdateMsg.isNotEmpty()) Text(vm.appUpdateMsg, style = MaterialTheme.typography.bodySmall)
                vm.appUpdate?.notes?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                Text("The first time, Android may ask you to allow installs from this app, and Google Play Protect may ask to scan the update. Samsung's Auto Blocker, if on, blocks updates like this.",
                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
        }
        SectionTitle("If something goes wrong")
        Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.animateContentSize()) {
            Column(Modifier.fillMaxWidth().clickable { help = !help }.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recovery steps", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Icon(if (help) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
                }
                if (help) {
                    listOf(
                        "Black screen and three key-light flashes: the FM-1 is in update mode. Leave it powered, reconnect it, and use Resume on the Device tab. Do not power-cycle it twice in a row.",
                        "Does not start properly: hold OCT− while switching it on. It then waits for an update over USB; connect it and install V15 or any firmware from this app.",
                        "Still stuck: on Felucca-family firmware hold OCT− + OCT+ for 5 s to enter the chip's download mode; some firmwares use REC at power-on.",
                        "Download mode shows on a computer as a USB disk (4C4A:8057). Use a computer tool such as M-Flasher to restore a backup or stock V15.",
                        "Nothing on USB at all: leave it on for two minutes, or try three quick restarts; if still dead, a USB_KEY dongle is needed.",
                    ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                    Text("Source: the community FM-1 wiki, Recovery page. Make a full flash backup with a computer tool while the unit works.", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
            }
        }
        SectionTitle("Legal")
        Text("GPL-3.0. Clean-room code: no source from FM-1 Hub, Felucca or other GPL projects. Space Grotesk font © The Space Grotesk Project Authors, SIL OFL 1.1.",
            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 24.dp))
    }
}

// ------------------------------------------------------------------ Install flow dialogs
@Composable
private fun FlowDialogs(vm: ConduitViewModel) {
    val f = vm.flow ?: return
    when (f) {
        is Flow.Preparing -> Dialog(onDismissRequest = {}) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(f.title, style = MaterialTheme.typography.titleLarge)
                    Text(f.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (f.frac != null) LinearProgressIndicator(progress = { f.frac }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                    TextButton({ vm.dismiss() }, Modifier.align(Alignment.End)) { Text("Cancel") }
                }
            }
        }
        is Flow.Error -> AlertDialog(onDismissRequest = { vm.dismiss() }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            icon = { Icon(Icons.Filled.Warning, null, tint = Brand.Amber) }, title = { Text("Something went wrong") },
            text = { Text(f.message, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton({ vm.dismiss() }) { Text("OK") } })
        is Flow.Confirm -> ConfirmDialog(vm, f)
        is Flow.Running -> RunningDialog(vm, f)
        is Flow.Finished -> FinishedDialog(vm, f)
    }
}

@Composable
private fun ConfirmDialog(vm: ConduitViewModel, f: Flow.Confirm) {
    val cs = MaterialTheme.colorScheme
    val blocked = Preflight.blocked(f.problems)
    var ack by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { vm.dismiss() }, containerColor = cs.surfaceContainerHigh,
        title = { Text(if (f.plan != null) "Switch to ${f.title}?" else "Install ${f.title}?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Package ${f.pkg.product} · ${f.pkg.raw.size / 1024} KB", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            if (f.plan != null) Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("1  Stock V15  (safe hop)", style = MaterialTheme.typography.titleSmall)
                    Text("2  ${f.title}", style = MaterialTheme.typography.titleSmall)
                    Text("Both packages are downloaded and verified before anything is written.", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
            }
            f.problems.forEach { NoteRow(it.message, it.severity) }
            if (!blocked) Row(Modifier.clickable { ack = !ack }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(ack, { ack = it })
                Text("The FM-1 is charged or on its own power, the cable is secure, and I understand a failed write can leave it unresponsive.", style = MaterialTheme.typography.bodySmall)
            }
        } },
        confirmButton = { Button({ vm.confirm() }, enabled = !blocked && ack) { Text(if (f.plan != null) "Start" else "Install") } },
        dismissButton = { TextButton({ vm.dismiss() }) { Text(if (blocked) "Close" else "Cancel") } },
    )
}

@Composable
private fun RunningDialog(vm: ConduitViewModel, f: Flow.Running) {
    val cs = MaterialTheme.colorScheme
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    val step = when (f.phase) { Phase.CHECKING -> 0; Phase.STAGING, Phase.WAIT_LOADER -> 1; Phase.WRITING -> 2; Phase.WAIT_RETURN, Phase.VERIFYING -> 3; Phase.DONE -> 4 }
    val labels = listOf("Check", "Stage", "Write", "Verify")
    Dialog(onDismissRequest = {}) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = cs.surfaceContainerHigh) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(if (f.hops > 1) "Switching to ${f.title}" else f.title, style = MaterialTheme.typography.titleLarge)
                if (f.hops > 1) Text("Step ${f.hop} of ${f.hops}: " + if (f.hop == 1) "stock V15 (safe hop)" else f.title, style = MaterialTheme.typography.labelLarge, color = cs.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    labels.forEachIndexed { i, l ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            when {
                                i < step -> LinearProgressIndicator(progress = { 1f }, Modifier.fillMaxWidth(), color = Brand.Ok, trackColor = cs.outlineVariant)
                                i == step && f.frac != null -> LinearProgressIndicator(progress = { f.frac }, Modifier.fillMaxWidth(), color = cs.primary, trackColor = cs.outlineVariant)
                                i == step -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = cs.primary, trackColor = cs.outlineVariant)
                                else -> LinearProgressIndicator(progress = { 0f }, Modifier.fillMaxWidth(), trackColor = cs.outlineVariant)
                            }
                            Text(l, style = MaterialTheme.typography.labelSmall, color = if (i <= step) cs.onSurface else cs.onSurfaceVariant)
                        }
                    }
                }
                Text(f.text, style = MaterialTheme.typography.titleSmall)
                if (f.phase in listOf(Phase.STAGING, Phase.WAIT_LOADER, Phase.WRITING, Phase.WAIT_RETURN))
                    NoteRow("Do not unplug the FM-1 and keep this screen open.", Severity.WARN)
                SelectionContainer { Text(f.log.takeLast(4).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) }
                val canCancel = f.hop == 1 && f.phase in listOf(Phase.CHECKING, Phase.STAGING) && (f.frac ?: 0f) < 0.98f
                if (canCancel) TextButton({ vm.cancel() }, Modifier.align(Alignment.End)) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun FinishedDialog(vm: ConduitViewModel, f: Flow.Finished) {
    val cs = MaterialTheme.colorScheme
    val r = f.result
    val ok = r is UpdateResult.Success && r.verified
    val (title, body) = if (f.onStock && r is UpdateResult.Failed) "Stopped on stock V15" to
        "Stock V15 is installed and the FM-1 works. ${f.title} was not installed: ${r.message}" else when (r) {
        is UpdateResult.Success -> (if (r.verified) "All done" else "Finished") to
            (if (r.verified) "The FM-1 now reports ${r.identity}." else "The install finished, but the unit reports ${r.identity ?: "nothing"} instead of ${f.pkg.product}. It may use a different identity scheme; check the FM-1.")
        is UpdateResult.DryRunOk -> "Finished" to "Unexpected result: ${r.identity}"
        is UpdateResult.Refused -> "Not installed" to r.problems.filter { it.severity != Severity.INFO }.joinToString("\n") { it.message }
        is UpdateResult.Failed -> (if (r.resumable) "Interrupted" else "Failed") to r.message
    }
    val ctx = LocalContext.current
    AlertDialog(onDismissRequest = { vm.dismiss() }, containerColor = cs.surfaceContainerHigh,
        icon = { if (ok) SuccessIcon(48.dp) else Icon(Icons.Filled.Warning, null, tint = Brand.Amber, modifier = Modifier.size(48.dp)) },
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(body, style = MaterialTheme.typography.bodyMedium)
            if (r is UpdateResult.Failed) Recovery.forFailure(r).forEach { NoteRow(it, Severity.INFO) }
            TextButton({ ctx.startActivity(vm.shareReport()) }) { Icon(Icons.Filled.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share report") }
        } },
        confirmButton = { if (r is UpdateResult.Failed && (r.resumable || f.onStock)) Button({ vm.resume() }) { Text(if (f.onStock) "Retry ${f.title}" else "Resume") } else TextButton({ vm.dismiss() }) { Text("OK") } },
        dismissButton = { if (r is UpdateResult.Failed && (r.resumable || f.onStock)) TextButton({ vm.dismiss() }) { Text(if (f.onStock) "Stay on stock" else "Close") } })
}

@Composable
private fun AddSourceDialog(vm: ConduitViewModel) {
    var url by remember { mutableStateOf("") }
    var sha by remember { mutableStateOf("") }
    var gh by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { vm.showAdd = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Add firmware") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle("From a link")
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("https:// link to a .fwsc") })
            OutlinedTextField(sha, { sha = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("SHA-256 (recommended)") })
            Text("Without a SHA-256 the package cannot be checked against what the author published; you will be warned before installing.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button({ vm.installFromUrl(url.trim(), sha.trim().lowercase().ifBlank { null }) }, enabled = url.isNotBlank()) { Text("Download and check") }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            SectionTitle("From a GitHub release")
            OutlinedTextField(gh, { gh = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("owner/repo or github.com link") })
            OutlinedButton({ vm.lookupGithub(gh) }, enabled = gh.isNotBlank()) { Text("Look up latest release") }
            if (vm.addMsg.isNotEmpty()) Text(vm.addMsg, style = MaterialTheme.typography.bodySmall)
            vm.githubAssets.forEach { a ->
                FilledTonalButton({ vm.installAsset(a) }, Modifier.fillMaxWidth()) { Text("${a.name} ${a.tag}" + if (a.sha256 != null) "  ✓ digest" else "  (no digest)") }
            }
        } },
        confirmButton = {},
        dismissButton = { TextButton({ vm.showAdd = false }) { Text("Close") } },
    )
}
