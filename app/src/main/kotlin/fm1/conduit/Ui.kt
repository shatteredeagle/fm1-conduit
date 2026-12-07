package fm1.conduit

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fm1.core.*
import fm1.core.backup.Backups

private data class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val Tabs = listOf(Tab("Home", Icons.Filled.Home), Tab("Browse", Icons.Filled.Star), Tab("Library", Icons.AutoMirrored.Filled.List))

@Composable
fun ConduitApp(vm: ConduitViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var learn by rememberSaveable { mutableStateOf(false) }
    val flow = vm.flow
    val inInstall = flow is Flow.Preparing || flow is Flow.Confirm || flow is Flow.Running || flow is Flow.Finished ||
        flow is Flow.RestoreConfirm || flow is Flow.Restoring || flow is Flow.RestoreDone || flow is Flow.BackingUp || flow is Flow.BackupDone || flow.isBackupRestore()
    // Leaving the app screen must not interrupt a write: swallow Back while one is running.
    BackHandler(enabled = flow is Flow.Running || flow is Flow.Restoring || flow is Flow.BackingUp || flow is Flow.BackupRestoring) { }
    BackHandler(enabled = inInstall && flow !is Flow.Running && flow !is Flow.Restoring && flow !is Flow.BackingUp && flow !is Flow.BackupRestoring) { vm.dismiss() }
    BackHandler(enabled = !inInstall && settings) { settings = false }
    BackHandler(enabled = !inInstall && settings && learn) { learn = false }
    BackHandler(enabled = !inInstall && !settings && tab == 1 && vm.selected != null) { vm.selected = null }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { if (android.os.Build.VERSION.SDK_INT >= 33) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = cs.background,
            topBar = { TopBar(vm, settings, onStatus = { tab = 0; settings = false; learn = false; vm.selected = null }, onSettings = { settings = !settings; learn = false }) },
            bottomBar = {
                if (!settings) NavigationBar(containerColor = cs.surfaceContainer) {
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
                    settings && learn -> LearnScreen(vm)
                    settings -> SettingsScreen(vm, onLearn = { learn = true })
                    tab == 1 && sel != null -> DetailScreen(vm, sel)
                    tab == 0 -> HomeScreen(vm, goBrowse = { tab = 1 })
                    tab == 1 -> BrowseScreen(vm)
                    else -> LibraryScreen(vm)
                }
            }
        }
        if (flow.isBackupRestore()) BackupRestoreScreen(vm, flow!!) else if (inInstall) InstallScreen(vm, flow!!)
        vm.editor?.let { EditorScreen(vm, it) }
        vm.video?.let { v -> VideoPlayerScreen(v, onClose = { vm.closeVideo() }, onIndex = { vm.videoIndex(it) }) }
    }
    (flow as? Flow.Error)?.let { f ->
        AlertDialog(onDismissRequest = { vm.dismiss() }, containerColor = cs.surfaceContainerHigh,
            icon = { Icon(Icons.Filled.Warning, null, tint = Brand.Amber) }, title = { Text("Something went wrong") },
            text = { Text(f.message, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton({ vm.dismiss() }) { Text("OK") } })
    }
    vm.editorConfirm?.let { e ->
        AlertDialog(onDismissRequest = { vm.confirmEditorHost(false) }, containerColor = cs.surfaceContainerHigh,
            title = { Text("Open the ${e.name} editor?") },
            text = { Text("This editor is a web page from ${EditorSites.host(e.editor)}, listed by the firmware catalog. It was not checked by Conduit's maker. While it is open it can read and change what is saved on your FM-1. Only continue if you trust this site.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { Button({ vm.confirmEditorHost(true) }) { Text("Open it") } },
            dismissButton = { TextButton({ vm.confirmEditorHost(false) }) { Text("Cancel") } })
    }
    if (vm.showAdd) AddSourceDialog(vm)
}

@Composable
private fun TopBar(vm: ConduitViewModel, settings: Boolean, onStatus: () -> Unit, onSettings: () -> Unit) {
    val p = vm.probe
    val idle = MaterialTheme.colorScheme.outline
    val (text, color) = when {
        p is Probe.Running -> p.identity.text to Brand.Ok
        p is Probe.InUpdateMode -> "Update mode" to Brand.Amber
        p == Probe.Silent -> "No reply" to Brand.Amber
        else -> "No unit" to idle
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ChipGlyph(30.dp, color)
        Spacer(Modifier.width(10.dp))
        Text(if (settings) "Settings" else "Conduit", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.weight(1f))
        StatusPill(text, color, Modifier.clickable(onClick = onStatus))
        IconButton(onSettings) { Icon(if (settings) Icons.Filled.Close else Icons.Filled.Settings, if (settings) "Close settings" else "Settings") }
    }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content)

// ================================================================== HOME
private data class DevState(val label: String, val title: String, val sub: String, val color: Color)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeScreen(vm: ConduitViewModel, goBrowse: () -> Unit) {
    val devices by vm.transport.devices.collectAsState()
    // Re-check when the unit appears or disappears, and after any operation cleared the last result (it would otherwise say "waiting for it to answer").
    LaunchedEffect(devices.size, vm.probe == null, vm.flow == null) { vm.readDevice() }
    val cs = MaterialTheme.colorScheme
    val p = vm.probe
    val fm = devices.map { it.second }.filter { it.looksLikeFm1() }
    val others = devices.map { it.second }.filter { !it.looksLikeFm1() }
    val last = vm.historyList.lastOrNull()
    val st = when {
        p is Probe.Running -> DevState("CONNECTED", p.identity.text,
            if (p.identity.isStock) "Stock M-VAVE firmware" else "Custom firmware", Brand.Ok)
        p is Probe.InUpdateMode && p.mboot != null -> DevState("UPDATE MODE", "m-bootloader ${p.mboot?.version}", "Its MIDI mode: waiting for firmware. Install any firmware, or switch the unit off and on to leave.", Brand.Amber)
        p is Probe.InUpdateMode -> DevState("UPDATE MODE", "Waiting for data", "An install was interrupted. It answered as ${p.identity ?: "no identity"}.", Brand.Amber)
        p == Probe.Silent -> DevState("NO ANSWER", "MIDI device found", "It did not answer the identity request.", Brand.Amber)
        vm.probing -> DevState("CHECKING", "Looking…", "Asking the FM-1 who it is", cs.outline)
        fm.isEmpty() -> DevState("NOT FOUND", "Plug in your FM-1", "Three things to check:", cs.outline)
        else -> DevState("FOUND", fm.first().name, "Waiting for it to answer", cs.outline)
    }
    val pending = vm.pendingResume()
    val noUnit = fm.isEmpty() && p !is Probe.Running && p !is Probe.InUpdateMode && p != Probe.Silent
    Page {
        Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChipGlyph(72.dp, st.color)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(st.label, style = MaterialTheme.typography.labelSmall, color = st.color)
                        Text(st.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(st.sub, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                        if (p is Probe.Running && last != null) Text("Last change ${relTime(last.at)}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
                if (p is Probe.Running) Button(onClick = goBrowse, Modifier.fillMaxWidth().height(50.dp), shape = MaterialTheme.shapes.large) {
                    Text(if (p.identity.isStock) "Browse firmware" else "Switch firmware", style = MaterialTheme.typography.titleSmall)
                }
                if (p is Probe.InUpdateMode && pending != null) Button(onClick = { vm.resumePending() }, Modifier.fillMaxWidth().height(50.dp), shape = MaterialTheme.shapes.large) {
                    Text("Resume: ${pending.first}", style = MaterialTheme.typography.titleSmall)
                }
                if (noUnit) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("USB data cable (not charge-only), with an OTG adapter if needed", "FM-1 switched on", "Allow USB access when Android asks").forEachIndexed { i, t ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                            Text(t, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                        }
                    }
                }
                TextButton(onClick = { vm.readDevice() }, enabled = !vm.probing, modifier = Modifier.align(Alignment.End)) {
                    Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Check again")
                }
            }
        }
        val ups = vm.updates
        if (ups.isNotEmpty()) {
            SectionTitle("Needs attention")
            ups.take(2).forEach { u ->
                Surface(color = cs.primaryContainer, shape = MaterialTheme.shapes.large) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(u.text, style = MaterialTheme.typography.bodyMedium, color = cs.onPrimaryContainer, modifier = Modifier.weight(1f))
                        if (u.latest != null) Button(onClick = { vm.installEntry(u.latest!!) }) { Text("Update") }
                    }
                }
            }
        }
        vm.advice().filter { p !is Probe.Running }.drop(if (noUnit) 1 else 0).take(2).forEach { NoteRow(it, Severity.INFO) }
        if (others.isNotEmpty() && p !is Probe.Running) {
            SectionTitle("Not seeing your FM-1?")
            Text("Some units appear under another MIDI name. Tap one to treat it as the FM-1.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { others.forEach { d -> FilledTonalButton(onClick = { vm.treatAsFm1(d.name) }) { Text(d.name) } } }
        }
        // Quick switch: what was installed before, plus the safe way back.
        val cat = vm.catalog
        val recent = vm.historyList.reversed().mapNotNull { r -> cat?.entries?.firstOrNull { it.id == r.entryId && it.id != "stock-v15" } }.distinctBy { it.id }.take(4)
        if (p is Probe.Running || recent.isNotEmpty()) {
            SectionTitle("Quick switch")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (cat?.stock != null) QuickChip("Stock V15", "factory", Brand.Ok, enabled = p is Probe.Running || p is Probe.InUpdateMode) { vm.returnToStock() }
                recent.forEach { e -> QuickChip(e.name, e.version ?: e.kind, kindColor(e.kind), enabled = p is Probe.Running) { vm.installEntry(e) } }
            }
        }
        if (p is Probe.Running && p.identity.text == FactoryVoices.STOCK_IDENTITY) {
            SectionTitle("Maintenance")
            Surface(onClick = { vm.startRestore() }, color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Restore factory voices", style = MaterialTheme.typography.titleMedium)
                    Text("Use this if the preset names look scrambled after leaving a custom firmware.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
        if (p is Probe.Running) {
            val eds = vm.editorCandidates(p.identity.text)
            if (eds.isNotEmpty()) {
                SectionTitle("Editor")
                eds.take(5).forEach { e ->
                    Surface(onClick = { vm.openEditorSafely(e) }, color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Open the ${e.name} editor", style = MaterialTheme.typography.titleMedium)
                            Text(if (Backups.supports(e.product)) "The maker's own editor, inside Conduit. Conduit makes a read-only backup first." else "The maker's own editor, inside Conduit. Its own Backup tab can save your work; Conduit's backup for this firmware is not built yet.",
                                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (p is Probe.Running && Backups.supports(p.identity.text)) {
            SectionTitle("Maintenance")
            Surface(onClick = { vm.backupNow() }, color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Back up this unit", style = MaterialTheme.typography.titleMedium)
                    Text("Saves your sounds, songs, settings and samples from the firmware on the unit. Read-only: nothing on the unit changes.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
        if (vm.historyList.isNotEmpty()) {
            SectionTitle("Recent activity")
            vm.historyList.reversed().take(3).forEachIndexed { i, r ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(9.dp).background(if (i == 0) Brand.Ok else cs.outline, CircleShape))
                    Text("${r.name}${r.version?.let { " $it" } ?: ""}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(relTime(r.at), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun QuickChip(name: String, sub: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, enabled = enabled, color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.width(118.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(26.dp).background(color.copy(alpha = if (enabled) 0.25f else 0.1f), CircleShape), contentAlignment = Alignment.Center) {
                Text(name.take(1).uppercase(), style = MaterialTheme.typography.labelLarge, color = if (enabled) color else cs.outline)
            }
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (enabled) cs.onSurface else cs.outline)
            Text(sub, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1)
        }
    }
}

private fun relTime(at: Long): String {
    val m = (System.currentTimeMillis() - at) / 60_000
    return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 60 * 24 -> "${m / 60} h ago"; m < 60 * 24 * 30 -> "${m / 1440} days ago"
        else -> java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(java.util.Date(at)) }
}

// ================================================================== BROWSE
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BrowseScreen(vm: ConduitViewModel) {
    val cs = MaterialTheme.colorScheme
    var q by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf(false) }
    val all = vm.catalog?.fm1 ?: emptyList()
    val visible = all.forBrowse(vm.hideBeta, false)
    val kinds = all.map { it.kind }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(10)
    val filtering = q.isNotBlank() || kind != null
    // Name matches first (exact, prefix, substring), then author, then description; the chosen sort order breaks ties.
    // Punctuation and case are ignored and "!" reads as "i", so "grimm" finds GR!MM and "x0x" finds X0X.
    fun norm(t: String) = t.lowercase().replace('!', 'i').filter { it.isLetterOrDigit() }
    val nq = norm(q)
    fun rank(e: CatalogEntry) = when {
        nq.isEmpty() -> 0
        norm(e.name) == nq -> 0
        norm(e.name).startsWith(nq) -> 1
        norm(e.name).contains(nq) -> 2
        norm(e.author).contains(nq) -> 3
        else -> 4
    }
    // Beta firmware stays hidden on the shelves, but a search always finds it (it carries a BETA badge).
    val results = vm.sortOrder.apply(all.forBrowse(vm.hideBeta, nq.isNotEmpty()).filter { (kind == null || it.kind == kind) &&
        (nq.isEmpty() || norm(it.name).contains(nq) || norm(it.author).contains(nq) || it.what.contains(q.trim(), true)) }).sortedBy { rank(it) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Browse", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            IconButton({ searching = !searching; if (!searching) q = "" }) { Icon(if (searching) Icons.Filled.Close else Icons.Filled.Search, "Search") }
            IconButton({ sheet = true }) { Icon(Icons.Filled.Menu, "Sort and filter") }
        }
        if (searching) OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, shape = RoundedCornerShape(50),
            placeholder = { Text("Search firmware or makers") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = cs.surfaceContainer, unfocusedContainerColor = cs.surfaceContainer,
                unfocusedBorderColor = Color.Transparent, focusedBorderColor = cs.primary))
        if (all.isEmpty()) Text(vm.catalogStatus, Modifier.padding(24.dp), color = cs.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!filtering) {
                item { Shelf("Popular", visible.sortedByDescending { it.stars ?: 0 }.take(10), vm) }
                item { Shelf("New", visible.sortedByDescending { it.added ?: "" }.take(10), vm) }
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (filtering) "${results.size} results" else "All firmware (${results.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    kind?.let { AssistChip({ kind = null }, { Text(it) }, trailingIcon = { Icon(Icons.Filled.Close, null, Modifier.size(16.dp)) }) }
                    Spacer(Modifier.width(8.dp))
                    Text(vm.sortOrder.label, style = MaterialTheme.typography.labelMedium, color = cs.primary, modifier = Modifier.clickable { sheet = true })
                }
            }
            items(results, key = { it.id }) { e -> Row(Modifier.padding(horizontal = 16.dp)) { EntryRow(vm, e) } }
            item {
                Text(vm.catalogStatus + "\nFirmware list: The Firmware Hub, thefirmwarehub.com (CC BY 4.0). Descriptions belong to their makers.",
                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
        }
    }
    if (sheet) ModalBottomSheet({ sheet = false }, containerColor = cs.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle("Sort by")
            SortOrder.entries.forEach { o ->
                Row(Modifier.fillMaxWidth().clickable { vm.setSort(o) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(o == vm.sortOrder, { vm.setSort(o) }); Text(o.label, style = MaterialTheme.typography.bodyLarge)
                }
            }
            SectionTitle("Kind")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(kind == null, { kind = null }, label = { Text("All") })
                kinds.forEach { k -> FilterChip(kind == k, { kind = if (kind == k) null else k }, label = { Text(k) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Hide beta firmware", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(vm.hideBeta, { vm.hideBeta = it })
            }
            Button({ sheet = false }, Modifier.fillMaxWidth()) { Text("Show ${results.size} firmware") }
        }
    }
}

@Composable
private fun Shelf(title: String, items: List<CatalogEntry>, vm: ConduitViewModel) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items, key = { it.id }) { e ->
                val c = kindColor(e.kind)
                Surface(onClick = { vm.selected = e }, shape = MaterialTheme.shapes.large, color = cs.surfaceContainer) {
                    Column(Modifier.width(150.dp)) {
                        Box(Modifier.fillMaxWidth().height(64.dp).background(Brush.linearGradient(listOf(c.copy(alpha = 0.45f), c.copy(alpha = 0.1f)))).padding(12.dp), contentAlignment = Alignment.BottomStart) {
                            Text(e.kind.ifEmpty { "firmware" }.uppercase(), style = MaterialTheme.typography.labelSmall, color = cs.onSurface)
                        }
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(e.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(e.author, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(e.stars?.takeIf { it > 0 }?.let { "★ $it" } ?: (e.version ?: ""), style = MaterialTheme.typography.labelMedium, color = Brand.Amber)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EntryRow(vm: ConduitViewModel, e: CatalogEntry) {
    val cs = MaterialTheme.colorScheme
    val installed = e.sha256 != null && vm.installedSha() == e.sha256
    val update = vm.updates.any { it.latest?.id == e.id }
    Surface(onClick = { vm.selected = e }, shape = MaterialTheme.shapes.medium, color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.fillMaxHeight().width(5.dp).background(kindColor(e.kind)))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(e.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (update) Badge("UPDATE", cs.primaryContainer, cs.onPrimaryContainer)
                    else if (installed) Badge("ON UNIT", cs.tertiaryContainer, cs.onTertiaryContainer)
                    if (e.beta) Badge("BETA", cs.errorContainer, cs.onErrorContainer)
                }
                Text(listOfNotNull(e.author, e.kind.takeIf { it.isNotEmpty() }, e.size?.let { "${it / 1024} KB" }).joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(Modifier.padding(end = 14.dp).align(Alignment.CenterVertically), horizontalAlignment = Alignment.End) {
                e.stars?.takeIf { it > 0 }?.let { Text("★ $it", style = MaterialTheme.typography.labelMedium, color = Brand.Amber) }
                e.version?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
            }
        }
    }
}

// ================================================================== DETAIL
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailScreen(vm: ConduitViewModel, e: CatalogEntry) {
    val cs = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current
    var details by remember { mutableStateOf(false) }
    val kc = kindColor(e.kind)
    val p = vm.probe
    val switching = p is Probe.Running && !p.identity.isStock && !Preflight.isStockProduct(e.product ?: "")
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(kc.copy(alpha = 0.35f), Color.Transparent)))) {
                Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton({ vm.selected = null }, Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Text(e.kind.uppercase(), style = MaterialTheme.typography.labelSmall, color = cs.onSurface)
                    Text(e.name, style = MaterialTheme.typography.headlineMedium)
                    Text("by ${e.author}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        e.version?.let { Badge("v$it", cs.surfaceContainerHighest, cs.onSurface) }
                        if (e.beta) Badge("BETA", cs.errorContainer, cs.onErrorContainer)
                        if (e.sha256 != null && vm.installedSha() == e.sha256) Badge("ON YOUR UNIT", cs.tertiaryContainer, cs.onTertiaryContainer)
                    }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Stars", e.stars?.toString() ?: "n/a", Modifier.weight(1f))
                    StatTile("Size", e.size?.let { "${it / 1024} KB" } ?: "?", Modifier.weight(1f))
                    StatTile("Updated", e.date ?: "n/a", Modifier.weight(1.3f))
                }
                Text(e.what, style = MaterialTheme.typography.bodyLarge)
                if (e.chip == "old") NoteRow("Built for the first FM-1s' flash chip only. On newer units (chip 0xB36014) it does not write the flash: saves vanish and updates fail. You can recover by holding OCT− while switching on.", Severity.WARN)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    e.repo?.let { r -> AssistChip({ uri.openUri("https://github.com/$r") }, { Text("Source") }) }
                    e.editor?.let { u -> AssistChip({ uri.openUri(u) }, { Text("Editor") }) }
                    e.release?.let { u -> AssistChip({ uri.openUri(u) }, { Text("Release") }) }
                    e.cheat?.takeIf { it.startsWith("http") }?.let { u -> AssistChip({ uri.openUri(u) }, { Text("Cheat sheet") }) }
                    e.play?.let { u -> AssistChip({ uri.openUri(u) }, { Text("Try in browser") }) }
                    e.video?.takeIf { it.startsWith("http") }?.let { u ->
                        val yt = fm1.core.FirmwareVideos.youtubeId(u)
                        if (yt != null) AssistChip({ vm.playVideo(e.name, listOf(fm1.core.VideoLesson(yt, "${e.name} video", null)), 0) }, { Text("Video") })
                        else AssistChip({ uri.openUri(u) }, { Text("Video") })
                    }
                }
                for (vs in fm1.core.FirmwareVideos.forFirmwareAll(vm.videoSets, e.id))
                    VideoShelf(vs.title, vs.maker, vs.lessons) { i -> vm.playVideo(vs.title, vs.lessons, i) }
                Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.animateContentSize()) {
                    Column(Modifier.fillMaxWidth().clickable { details = !details }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Technical details", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Icon(if (details) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
                        }
                        if (details) {
                            Text("License  ${e.license ?: "n/a"}", style = MaterialTheme.typography.bodySmall)
                            Text("Identity  ${e.product ?: "?"}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            e.sha256?.let { Text("SHA-256  $it", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                            Text("Flash chip  " + when (e.chip) { "old" -> "first generation only"; "new" -> "both generations"; else -> "any" }, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text("Description and details come from the firmware's maker${e.repo?.let { " (github.com/$it)" } ?: ""}. Listing: The Firmware Hub.",
                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 16.dp))
            }
        }
        Surface(color = cs.surfaceContainer, tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (switching) Text("Goes through stock V15 first, automatically.", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Button(onClick = { vm.installEntry(e) }, Modifier.fillMaxWidth().height(52.dp), shape = MaterialTheme.shapes.large) {
                    Text(if (switching) "Switch to ${e.name}" else "Install on FM-1", style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

// ================================================================== LIBRARY
@Composable
private fun LibraryScreen(vm: ConduitViewModel) {
    val cs = MaterialTheme.colorScheme
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importFile(u) }
    var add by remember { mutableStateOf(false) }
    Page {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Library", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            Box {
                FilledTonalIconButton({ add = true }) { Icon(Icons.Filled.Add, "Add firmware") }
                DropdownMenu(add, { add = false }) {
                    DropdownMenuItem(text = { Text("Import a file") }, onClick = { add = false; pick.launch(arrayOf("*/*")) })
                    DropdownMenuItem(text = { Text("From a link or GitHub") }, onClick = { add = false; vm.showAdd = true })
                }
            }
        }
        val now = vm.historyList.lastOrNull()
        Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(10.dp).background(if (now != null) Brand.Ok else cs.outline, CircleShape))
                Column {
                    Text("ON THE UNIT NOW", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    Text(now?.let { "${it.name}${it.version?.let { v -> " $v" } ?: ""}" } ?: "Nothing installed with Conduit yet", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        if (vm.historyList.size > 1) {
            SectionTitle("History")
            vm.historyList.reversed().drop(1).take(10).forEach { r ->
                val fmt = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(r.at))
                Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(7.dp).background(cs.outline, CircleShape))
                    Column(Modifier.weight(1f)) {
                        Text("${r.name}${r.version?.let { " $it" } ?: ""}", style = MaterialTheme.typography.bodyMedium)
                        Text("$fmt · ${r.source}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
            }
        }
        if (vm.backups.isNotEmpty()) {
            SectionTitle("Backups")
            vm.backups.forEach { (f, b) ->
                var pending by remember { mutableStateOf<java.io.File?>(null) }
                val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> if (u != null) vm.exportBackup(f, u) }
                Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (b != null) "${Backups.label(b.family)} ${b.firmware}" else "Unreadable backup", style = MaterialTheme.typography.titleSmall)
                            Text(if (b != null) "${b.created.take(16).replace('T', ' ')} UTC · ${b.objects.size} items, ${b.samples.size} samples · ${f.length() / 1024} KB" else f.name,
                                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                            if (b != null && b.family != "grimm") BackupRestoreNote()
                        }
                        if (b != null && b.family == "grimm") BackupRestoreButton(vm, f)
                        FilledTonalButton({ save.launch(f.name) }) { Text("Export") }
                        IconButton({ vm.deleteBackup(f) }) { Icon(Icons.Filled.Delete, "Delete") }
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
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text((named?.name ?: pkg?.product ?: "Unreadable package") + (named?.version?.let { " $it" } ?: ""), style = MaterialTheme.typography.titleSmall)
                        Text("${pkg?.product ?: "?"} · ${f.length() / 1024} KB · ${f.name.take(8)}…", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                    }
                    if (pkg != null) FilledTonalButton({ vm.installFile(f) }) { Text("Install") }
                    IconButton({ vm.deleteFromLibrary(f) }) { Icon(Icons.Filled.Delete, "Delete") }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

// ================================================================== SETTINGS
@Composable
private fun SettingsScreen(vm: ConduitViewModel, onLearn: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current
    var help by remember { mutableStateOf(false) }
    Page {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            ChipGlyph(64.dp, Brand.Amber)
            Column {
                Text("FM-1 Conduit", style = MaterialTheme.typography.headlineSmall)
                Text("Version ${SelfUpdater.versionName(LocalContext.current)}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
        Text("An independent firmware manager for the M-VAVE FM-1. It is not made by or affiliated with M-VAVE. Flashing is at your own risk.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        SectionTitle("Music school")
        Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().clickable { onLearn() }) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Lessons on music and synthesis", style = MaterialTheme.typography.titleSmall)
                Text("17 short written lessons with demos the FM-1 plays. Firmware makers' own video lessons are on each firmware's page in Browse.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        fm1.core.FirmwareVideos.forFirmware(vm.videoSets, "general")?.let { vs ->
            VideoShelf(vs.title, "", vs.lessons) { i -> vm.playVideo(vs.title, vs.lessons, i) }
        }
        SectionTitle("Updates and alerts")
        Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Switch(vm.alertsEnabled, { vm.setAlerts(it) })
                    Text("Alert me about updates to my firmware and to Conduit (checked daily)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ vm.checkAppUpdate() }) { Text("Check for updates") }
                    OutlinedButton({ uri.openUri(Links.REPO) }) { Text("Open GitHub") }
                }
                vm.appUpdate?.let { f -> Button({ vm.installAppUpdate() }, Modifier.fillMaxWidth()) { Text("Install version ${f.version}") } }
                if (vm.appUpdateMsg.isNotEmpty()) Text(vm.appUpdateMsg, style = MaterialTheme.typography.bodySmall)
                vm.appUpdate?.notes?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                Text("Updating here has up to three Android steps. First time only: allow installs from this app. Then tap Update on Android's screen. If Google Play Protect says \"Harmful app blocked\", tap More details, then Install anyway, and confirm with your fingerprint or PIN (the big Got it button cancels the update). Samsung's Auto Blocker, if on, blocks updates like this. Open GitHub is the fallback.",
                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
        }
        SectionTitle("Switching firmware")
        NoteRow("Moving from one custom firmware to another can leave the FM-1 unresponsive, so Conduit installs stock V15 first, checks the unit, then installs your choice. This happens automatically.", Severity.INFO)
        SectionTitle("Bootloader (advanced)")
        BootloaderCard(vm)
        SectionTitle("If something goes wrong")
        Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.animateContentSize()) {
            Column(Modifier.fillMaxWidth().clickable { help = !help }.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recovery steps", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Icon(if (help) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
                }
                if (help) {
                    listOf(
                        "Black screen and three key-light flashes: the FM-1 is in update mode. Leave it powered, reconnect it, and use Resume on the Home tab. Do not power-cycle it twice in a row.",
                        "Does not start properly: hold OCT− while switching it on. It then waits for an update over USB; connect it and install V15 or any firmware from this app.",
                        "With m-bootloader installed: hold REC while switching on for download mode, or PLAY for its recovery menu. If the firmware cannot start, the menu opens by itself.",
                        "Still stuck: on Felucca-family firmware hold OCT− + OCT+ for 5 s to enter the chip's download mode; some firmwares use REC at power-on.",
                        "Download mode shows on a computer as a USB disk (4C4A:8057). Use a computer tool such as M-Flasher to restore a backup or stock V15.",
                        "Nothing on USB at all: leave it on for two minutes, or try three quick restarts; if still dead, a USB_KEY dongle is needed.",
                    ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                    Text("Source: the community FM-1 wiki, Recovery page. Make a full flash backup with a computer tool while the unit works.", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
            }
        }
        SectionTitle("Firmware list")
        Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(vm.catalog?.attribution ?: "Firmware list: The Firmware Hub – https://thefirmwarehub.com", style = MaterialTheme.typography.bodyMedium)
                Text("Licensed CC BY 4.0. Descriptions and pictures belong to their makers. Stock V15 is © M-VAVE, redistributed under Apache-2.0 by their open FM1 Open project.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                Text(vm.catalogStatus, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                OutlinedButton({ uri.openUri("https://thefirmwarehub.com") }) { Text("thefirmwarehub.com") }
            }
        }
        SectionTitle("Legal")
        Text("GPL-3.0. Clean-room code: no source from FM-1 Hub, Felucca or other GPL projects. Space Grotesk font © The Space Grotesk Project Authors, SIL OFL 1.1.",
            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 24.dp))
    }
}

@Composable
private fun BootloaderCard(vm: ConduitViewModel) {
    val cs = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current
    var pre by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<String?>(null) }
    val all = vm.bootloaderReleases
    val shown = all?.filter { pre || !it.prerelease }.orEmpty()
    val sel = shown.firstOrNull { it.tag == picked } ?: Bootloader.latestStable(shown) ?: shown.firstOrNull()
    Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.animateContentSize()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("m-bootloader replaces M-VAVE's bootloader. It checks the firmware before starting it, and adds a recovery menu: hold PLAY while switching on, or REC for download mode. By Julius Vitkauskas, MIT licence. Not made by M-VAVE.", style = MaterialTheme.typography.bodySmall)
            vm.bootloaderInstalled?.let { Text("Installed by Conduit: $it. ${Bootloader.AFTER_NOTE}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
            NoteRow("This writes the unit's boot area, which nothing else in Conduit does. The unit must be on stock V15. Take a full flash backup with M-Flasher on a computer first if you can.", Severity.WARN)
            if (all == null) OutlinedButton({ vm.loadBootloaderReleases() }) { Text("Choose a version") }
            else {
                shown.forEach { r ->
                    Row(Modifier.fillMaxWidth().clickable { picked = r.tag }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(sel?.tag == r.tag, { picked = r.tag })
                        Text(r.version + (if (r.prerelease) " (pre-release)" else if (r == Bootloader.latestStable(all)) " (latest stable)" else "") + (r.published?.take(10)?.let { "  · $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Row(Modifier.clickable { pre = !pre }, verticalAlignment = Alignment.CenterVertically) { Checkbox(pre, { pre = it }); Text("Show pre-releases", style = MaterialTheme.typography.bodySmall) }
                Button({ sel?.let { vm.installBootloader(it) } }, enabled = sel != null) { Text(if (sel != null) "Install ${sel.version}" else "Install") }
            }
            if (vm.bootloaderMsg.isNotEmpty()) Text(vm.bootloaderMsg, style = MaterialTheme.typography.bodySmall)
            TextButton({ uri.openUri(Bootloader.PAGE) }) { Text("m-bootloader on GitHub") }
        }
    }
}

// ================================================================== INSTALL (full screen)
@Composable
private fun InstallScreen(vm: ConduitViewModel, f: Flow) {
    val cs = MaterialTheme.colorScheme
    val stepNow = when (f) { is Flow.Preparing, is Flow.Confirm, is Flow.RestoreConfirm -> 0; is Flow.Running, is Flow.Restoring, is Flow.BackingUp -> 1; else -> 2 }
    Surface(Modifier.fillMaxSize(), color = cs.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("Review", "Install", "Done").forEachIndexed { i, l ->
                    Box(Modifier.size(22.dp).background(if (i < stepNow) Brand.Ok else if (i == stepNow) cs.primary else cs.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
                        if (i < stepNow) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = cs.surface) else Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = if (i == stepNow) cs.onPrimary else cs.onSurfaceVariant)
                    }
                    Text(l, style = MaterialTheme.typography.labelLarge, color = if (i <= stepNow) cs.onSurface else cs.onSurfaceVariant)
                    if (i < 2) HorizontalDivider(Modifier.width(24.dp), color = cs.outlineVariant)
                }
            }
            when (f) {
                is Flow.Preparing -> PreparingPane(vm, f)
                is Flow.Confirm -> ConfirmPane(vm, f)
                is Flow.Running -> RunningPane(vm, f)
                is Flow.Finished -> FinishedPane(vm, f)
                is Flow.RestoreConfirm -> RestoreConfirmPane(vm, f)
                is Flow.Restoring -> RestoringPane(f)
                is Flow.RestoreDone -> RestoreDonePane(vm, f)
                is Flow.BackingUp -> BackingUpPane(f)
                is Flow.BackupDone -> BackupDonePane(vm, f)
                else -> {}
            }
        }
    }
}

@Composable
private fun ColumnScope.PreparingPane(vm: ConduitViewModel, f: Flow.Preparing) {
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        ChipGlyph(96.dp, Brand.Amber)
        Spacer(Modifier.height(20.dp))
        Text(f.title, style = MaterialTheme.typography.titleLarge)
        Text(f.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        if (f.frac != null) LinearProgressIndicator(progress = { f.frac }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    TextButton({ vm.dismiss() }, Modifier.align(Alignment.CenterHorizontally)) { Text("Cancel") }
}

@Composable
private fun ColumnScope.ConfirmPane(vm: ConduitViewModel, f: Flow.Confirm) {
    val cs = MaterialTheme.colorScheme
    val blocked = Preflight.blocked(f.problems)
    var ack by remember { mutableStateOf(false) }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (f.plan != null) "Switch to ${f.title}" else "Install ${f.title}", style = MaterialTheme.typography.headlineSmall)
        Text("Package ${f.pkg.product} · ${f.pkg.raw.size / 1024} KB", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        if (f.plan != null) Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RouteStep("1", "Stock V15", "the safe hop", Brand.Ok)
                RouteStep("2", f.title, "your choice", cs.primary)
                Text("Both packages are downloaded and verified before anything is written.", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
        }
        f.problems.forEach { NoteRow(it.message, it.severity) }
        if (LeavingCustom.hasConduitBackup(f.leaving)) OutlinedButton({ vm.backupFirst() }, Modifier.fillMaxWidth().height(48.dp), shape = MaterialTheme.shapes.large) { Text("Back up first", style = MaterialTheme.typography.titleSmall) }
        if (!blocked) Row(Modifier.clickable { ack = !ack }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(ack, { ack = it })
            Text("The FM-1 is charged or on its own power, the cable is secure, and I understand a failed write can leave it unresponsive.", style = MaterialTheme.typography.bodySmall)
        }
    }
    Button({ vm.confirm() }, Modifier.fillMaxWidth().height(54.dp), enabled = !blocked && ack, shape = MaterialTheme.shapes.large) {
        Text(if (f.plan != null) "Start switch" else "Install", style = MaterialTheme.typography.titleSmall)
    }
    TextButton({ vm.dismiss() }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (blocked) "Close" else "Cancel") }
}

@Composable
private fun RouteStep(n: String, title: String, sub: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(28.dp).background(color.copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) { Text(n, style = MaterialTheme.typography.labelLarge, color = color) }
        Column { Text(title, style = MaterialTheme.typography.titleSmall); Text(sub, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun ColumnScope.RunningPane(vm: ConduitViewModel, f: Flow.Running) {
    val cs = MaterialTheme.colorScheme
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    val step = when (f.phase) { Phase.CHECKING -> 0; Phase.STAGING, Phase.WAIT_LOADER -> 1; Phase.WRITING -> 2; Phase.WAIT_RETURN, Phase.VERIFYING -> 3; Phase.DONE -> 4 }
    val labels = listOf("Check", "Stage", "Write", "Verify")
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(if (f.hops > 1) "Switching to ${f.title}" else "Installing ${f.title}", style = MaterialTheme.typography.headlineSmall)
        if (f.hops > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Badge("1  STOCK V15", if (f.hop == 1) cs.primaryContainer else cs.tertiaryContainer, if (f.hop == 1) cs.onPrimaryContainer else cs.onTertiaryContainer)
            Badge("2  ${f.title.uppercase()}", if (f.hop == 2) cs.primaryContainer else cs.surfaceContainerHighest, if (f.hop == 2) cs.onPrimaryContainer else cs.onSurfaceVariant)
        }
        Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ChipGlyph(80.dp, Brand.Amber)
                Text(f.text, style = MaterialTheme.typography.titleMedium)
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
            }
        }
        if (f.phase in listOf(Phase.STAGING, Phase.WAIT_LOADER, Phase.WRITING, Phase.WAIT_RETURN))
            NoteRow("Do not unplug the FM-1 and keep this screen open.", Severity.WARN)
        SelectionContainer { Text(f.log.takeLast(4).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) }
    }
    val canCancel = f.hop == 1 && f.phase in listOf(Phase.CHECKING, Phase.STAGING) && (f.frac ?: 0f) < 0.98f
    if (canCancel) TextButton({ vm.cancel() }, Modifier.align(Alignment.CenterHorizontally)) { Text("Cancel") }
}

@Composable
private fun ColumnScope.FinishedPane(vm: ConduitViewModel, f: Flow.Finished) {
    val cs = MaterialTheme.colorScheme
    val r = f.result
    val ok = r is UpdateResult.Success && r.verified
    val (title, body) = if (f.onStock && r is UpdateResult.Failed) "Stopped on stock V15" to
        "Stock V15 is installed and the FM-1 works. ${f.title} was not installed: ${r.message}" else when (r) {
        is UpdateResult.Success -> (if (r.verified) "All done" else "Finished") to
            (if (f.meta.installerOnly) "The FM-1 restarted and reports ${r.identity}. To check the bootloader, switch the FM-1 off and hold PLAY while switching it on: its recovery menu should show on the screen. (REC gives download mode instead, with a blank screen: the unit then shows up on a computer as a USB disk.) Switch it off and on again to leave."
             else if (r.verified) "The FM-1 now reports ${r.identity}." else "The install finished, but the unit reports ${r.identity ?: "nothing"} instead of ${f.pkg.product}. It may use a different identity scheme; check the FM-1.")
        is UpdateResult.DryRunOk -> "Finished" to "Unexpected result: ${r.identity}"
        is UpdateResult.Refused -> "Not installed" to r.problems.filter { it.severity != Severity.INFO }.joinToString("\n") { it.message }
        is UpdateResult.Failed -> (if (r.resumable) "Interrupted" else "Failed") to r.message
    }
    val ctx = LocalContext.current
    val canRetry = r is UpdateResult.Failed && (r.resumable || f.onStock)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        if (ok) SuccessIcon(72.dp) else Icon(Icons.Filled.Warning, null, tint = Brand.Amber, modifier = Modifier.size(72.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(body, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
        if (r is UpdateResult.Failed) Recovery.forFailure(r).forEach { NoteRow(it, Severity.INFO) }
        TextButton({ ctx.startActivity(vm.shareReport()) }) { Icon(Icons.Filled.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share report") }
    }
    if (ok && f.pkg.sha256 == STOCK_V15_SHA) TextButton({ vm.startRestore() }, Modifier.align(Alignment.CenterHorizontally)) { Text("Presets look scrambled? Restore factory voices") }
    if (canRetry) Button({ vm.resume() }, Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.large) { Text(if (f.onStock) "Retry ${f.title}" else "Resume", style = MaterialTheme.typography.titleSmall) }
    if (canRetry) TextButton({ vm.dismiss() }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (f.onStock) "Stay on stock" else "Close") }
    else Button({ vm.dismiss() }, Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.large) { Text("Done", style = MaterialTheme.typography.titleSmall) }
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

@Composable
private fun ColumnScope.RestoreConfirmPane(vm: ConduitViewModel, f: Flow.RestoreConfirm) {
    val cs = MaterialTheme.colorScheme
    val blocked = Preflight.blocked(f.problems)
    var ack by remember { mutableStateOf(false) }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Restore factory voices", style = MaterialTheme.typography.headlineSmall)
        Text("Stock V15 only · M-VAVE's own voice data, checked against its published checksum", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        f.problems.forEach { NoteRow(it.message, it.severity) }
        if (!blocked) Row(Modifier.clickable { ack = !ack }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(ack, { ack = it })
            Text("The FM-1 is on stock V15, the cable is secure, and I understand the four voice banks will be replaced.", style = MaterialTheme.typography.bodySmall)
        }
    }
    Button({ vm.confirmRestore() }, Modifier.fillMaxWidth().height(54.dp), enabled = !blocked && ack, shape = MaterialTheme.shapes.large) { Text("Restore voices", style = MaterialTheme.typography.titleSmall) }
    TextButton({ vm.dismiss() }, Modifier.align(Alignment.CenterHorizontally)) { Text("Cancel") }
}

@Composable
private fun ColumnScope.RestoringPane(f: Flow.Restoring) {
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        ChipGlyph(96.dp, Brand.Amber)
        Spacer(Modifier.height(20.dp))
        Text("Restoring factory voices", style = MaterialTheme.typography.titleLarge)
        Text(f.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(progress = { f.frac }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        NoteRow("Do not unplug the FM-1 and keep this screen open.", Severity.WARN)
    }
}

@Composable
private fun ColumnScope.RestoreDonePane(vm: ConduitViewModel, f: Flow.RestoreDone) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        if (f.ok) SuccessIcon(72.dp) else Icon(Icons.Filled.Warning, null, tint = Brand.Amber, modifier = Modifier.size(72.dp))
        Text(if (f.ok) "Voices restored" else "Not restored", style = MaterialTheme.typography.headlineSmall)
        Text(f.message, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
    }
    if (!f.ok) Button({ vm.startRestore() }, Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.large) { Text("Try again", style = MaterialTheme.typography.titleSmall) }
    TextButton({ vm.dismiss() }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (f.ok) "Done" else "Close") }
}

@Composable
private fun ColumnScope.BackingUpPane(f: Flow.BackingUp) {
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        ChipGlyph(96.dp, Brand.Amber)
        Spacer(Modifier.height(20.dp))
        Text("Backing up", style = MaterialTheme.typography.titleLarge)
        Text(f.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(progress = { f.frac }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        NoteRow("This only reads from the FM-1. Keep it connected and stop any playback.", Severity.INFO)
    }
}

@Composable
private fun ColumnScope.BackupDonePane(vm: ConduitViewModel, f: Flow.BackupDone) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        if (f.ok) SuccessIcon(72.dp) else Icon(Icons.Filled.Warning, null, tint = Brand.Amber, modifier = Modifier.size(72.dp))
        Text(if (f.ok) "Backup saved" else "No backup made", style = MaterialTheme.typography.headlineSmall)
        Text(f.message, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
    }
    val waiting = vm.pendingEditor
    if (waiting != null) Button({ vm.dismiss(); vm.openEditor(waiting) }, Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.large) { Text(if (f.ok) "Open ${waiting.name} editor" else "Open the editor anyway", style = MaterialTheme.typography.titleSmall) }
    if (vm.reviewPending) Button({ vm.backToReview() }, Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.large) { Text("Back to the install", style = MaterialTheme.typography.titleSmall) }
    if (!f.ok && vm.reviewPending) OutlinedButton({ vm.retryBackupFirst() }, Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.large) { Text("Try again", style = MaterialTheme.typography.titleSmall) }
    else if (!f.ok) Button({ vm.dismiss(); vm.backupNow() }, Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.large) { Text("Try again", style = MaterialTheme.typography.titleSmall) }
    TextButton({ vm.dismiss() }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (f.ok) "Done" else "Close") }
}
