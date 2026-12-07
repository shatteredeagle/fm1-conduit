package fm1.conduit

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.BatteryManager
import android.net.Uri
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fm1.core.*
import fm1.core.backup.*
import kotlinx.coroutines.*
import java.io.File

/** SHA-256 of M-VAVE's stock V15 package. "Return to stock" accepts only this file, whatever the catalog says. */
const val STOCK_V15_SHA = "db1642b2b6fa5c2cccb11ffd13878068bb28601678d3644049f99dc40e7edb8a"

data class InstallMeta(val entryId: String?, val version: String?, val source: String, /** m-bootloader's installer package: no firmware, own checks and result. */ val installerOnly: Boolean = false)

/** Custom -> stock V15 -> custom: a direct custom-to-custom install can leave the unit unresponsive. */
data class SwitchPlan(val stock: FirmwarePackage, val target: FirmwarePackage, val title: String, val chip: String, val meta: InstallMeta)

sealed interface Flow {
    data class Preparing(val title: String, val text: String, val frac: Float?) : Flow
    data class Confirm(val title: String, val pkg: FirmwarePackage, val problems: List<Problem>, val chip: String, val meta: InstallMeta, val plan: SwitchPlan? = null, val leaving: Identity? = null) : Flow
    data class Running(val title: String, val phase: Phase, val text: String, val frac: Float?, val log: List<String>, val hop: Int = 1, val hops: Int = 1) : Flow
    data class Finished(val title: String, val result: UpdateResult, val log: List<String>, val pkg: FirmwarePackage, val chip: String, val meta: InstallMeta,
        /** Set when the stock hop did not finish: resuming reruns the whole switch. */ val plan: SwitchPlan? = null,
        /** Stock V15 is installed and verified but the target is not. */ val onStock: Boolean = false) : Flow
    data class Error(val message: String) : Flow
    /** Restoring the stock firmware's factory voice banks. */
    data class RestoreConfirm(val problems: List<Problem>) : Flow
    data class Restoring(val frac: Float, val text: String) : Flow
    data class RestoreDone(val ok: Boolean, val message: String) : Flow
    /** Reading a backup from the unit (never writes to it). */
    data class BackingUp(val frac: Float, val text: String) : Flow
    data class BackupDone(val ok: Boolean, val message: String) : Flow
    /** Restoring a GR!MM backup to the unit (panes in RestoreBackupScreens.kt). */
    data class BackupRestoreConfirm(val file: File, val backup: BackupFile, val problems: List<Problem>, val allowUndo: Boolean) : Flow
    data class BackupRestoring(val frac: Float, val text: String) : Flow
    data class BackupRestoreDone(val kind: BackupRestoreKind, val message: String, val safetyFile: File?, val offerUndo: Boolean) : Flow
}

class ConduitViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app
    private val prefs = app.getSharedPreferences("conduit", Context.MODE_PRIVATE)
    val transport = MidiTransport(app) { prefs.getStringSet("fm1_aliases", emptySet()) ?: emptySet() }
    private val journal = InstallJournal(File(app.filesDir, "install-journal.json"))
    val store = PackageStore(File(app.filesDir, "packages"))
    private val repo = CatalogRepository(File(app.filesDir, "catalog.json"))

    var catalog by mutableStateOf<Catalog?>(null); private set
    var catalogStatus by mutableStateOf("Loading firmware list…"); private set
    var probe by mutableStateOf<Probe?>(null); private set
    var probing by mutableStateOf(false); private set
    var romDownload by mutableStateOf(false); private set
    /** The firmware's own web editor, open full-screen. While it is open nothing else may use the unit's MIDI port. */
    var editor by mutableStateOf<CatalogEntry?>(null); private set
    var pendingEditor by mutableStateOf<CatalogEntry?>(null)
    /** Hand-picked maker video lessons (assets/firmware_videos.json). Only ids are stored; playback streams from YouTube. */
    val videoSets: List<fm1.core.VideoSet> by lazy {
        runCatching { fm1.core.FirmwareVideos.parse(ctx.assets.open("firmware_videos.json").bufferedReader().use { it.readText() }) }.getOrDefault(emptyList())
    }
    var video by mutableStateOf<VideoPlay?>(null); private set
    fun playVideo(title: String, lessons: List<fm1.core.VideoLesson>, index: Int) { if (lessons.isNotEmpty()) video = VideoPlay(title, lessons, index.coerceIn(0, lessons.lastIndex)) }
    fun videoIndex(i: Int) { video = video?.let { it.copy(index = i.coerceIn(0, it.lessons.lastIndex)) } }
    fun closeVideo() { video = null }
    /** A Learn demo is playing and holds the unit's MIDI input port. Port users (reading the unit, backup, editor, install) wait until it ends. */
    var lessonPlaying by mutableStateOf(false); private set
    private var readWanted = false
    fun holdPortForLesson(on: Boolean) { lessonPlaying = on; if (!on && readWanted) { readWanted = false; readDevice() } }
    var lastReport by mutableStateOf(""); private set
    var flow by mutableStateOf<Flow?>(null); private set
    var selected by mutableStateOf<CatalogEntry?>(null)
    var library by mutableStateOf<List<Pair<File, FirmwarePackage?>>>(emptyList()); private set
    private val backupDir = File(app.filesDir, "backups")
    var backups by mutableStateOf<List<Pair<File, BackupFile?>>>(emptyList()); private set
    private var job: Job? = null
    @Volatile var appVisible = true

    val history = InstallHistory(File(app.filesDir, "history.json"))
    var historyList by mutableStateOf<List<InstalledRecord>>(emptyList()); private set
    var alertsEnabled by mutableStateOf(prefs.getBoolean("alerts", true)); private set
    var appUpdate by mutableStateOf<AppFeed?>(null); private set
    var appUpdateMsg by mutableStateOf(""); private set
    var showAdd by mutableStateOf(false)
    var githubAssets by mutableStateOf<List<ReleaseAsset>>(emptyList()); private set
    var addMsg by mutableStateOf(""); private set
    var hideBeta by mutableStateOf(true)
    var sortOrder by mutableStateOf(SortOrder.parse(prefs.getString("sort", null))); private set
    fun setSort(o: SortOrder) { sortOrder = o; prefs.edit().putString("sort", o.name).apply() }
    /** Alerts for the firmware currently on the unit (a newer package for the same catalog entry, or one that was dropped). */
    val updates: List<UpdateInfo> get() = catalog?.let { UpdateCheck.available(historyList, it) } ?: emptyList()
    fun installedSha(): String? = historyList.lastOrNull()?.sha256

    private var prepGen = 0
    init {
        UrlPolicy.extraPrivateSuffixes = (prefs.getStringSet("private_suffixes", null) ?: emptySet())
        loadCatalog(); refreshLibrary(); refreshBackups(); historyList = history.all(); UpdateWorker.schedule(app, alertsEnabled)
    }

    // ---- settings, alerts, self-update ----
    fun setAlerts(on: Boolean) { alertsEnabled = on; prefs.edit().putBoolean("alerts", on).apply(); UpdateWorker.schedule(ctx, on) }

    fun checkAppUpdate() {
        appUpdateMsg = "Checking…"
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { SelfUpdate.parse(Http.getText(Links.FEED)) } }
            r.onSuccess { f ->
                val cur = SelfUpdater.currentVersionCode(ctx)
                if (SelfUpdate.isNewer(cur, f)) { appUpdate = f; appUpdateMsg = "Version ${f.version} is available." } else { appUpdate = null; appUpdateMsg = "FM-1 Conduit is up to date." }
            }.onFailure { appUpdateMsg = "Could not read the feed: ${it.message}" }
        }
    }

    fun installAppUpdate() {
        val f = appUpdate ?: return
        appUpdateMsg = "Downloading ${f.version}…"
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching {
                val url = SelfUpdate.apkUrl(Links.FEED, f)
                downloadVerified(url, f.sha256, f.size, File(ctx.cacheDir, "updates/conduit-${f.version.filter { c -> c.isLetterOrDigit() || c in ".-_" }.ifEmpty { "new" }}.apk"), maxBytes = MAX_APK_BYTES)
            } }
            r.onSuccess { apk -> appUpdateMsg = withContext(Dispatchers.IO) { SelfUpdater.install(ctx, apk) } ?: "Confirm the update on Android's screen. If Google Play Protect says Harmful app blocked, tap More details, then Install anyway (Got it cancels the update)." }
             .onFailure { appUpdateMsg = "Update not installed: ${it.message}" }
        }
    }

    // ---- direct sources: URL and GitHub release ----
    fun lookupGithub(input: String) {
        val repoName = GithubRelease.repoOf(input)
        if (repoName == null) { addMsg = "Enter owner/repo or a github.com link."; return }
        addMsg = "Looking up $repoName…"; githubAssets = emptyList()
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { GithubRelease.parse(Http.getText(GithubRelease.latestUrl(repoName))) } }
            r.onSuccess { a -> githubAssets = a; addMsg = if (a.isEmpty()) "The latest release has no .fwsc files." else "Pick a package:" }
             .onFailure { addMsg = "Could not read the release: ${it.message}" }
        }
    }
    fun installAsset(a: ReleaseAsset) = installFromUrl(a.url, a.sha256, a.name, a.tag)

    // ---- m-bootloader ----
    var bootloaderReleases by mutableStateOf<List<BootloaderRelease>?>(null); private set
    var bootloaderMsg by mutableStateOf(""); private set
    /** The tag of the m-bootloader build Conduit last installed on this phone's unit, if any. */
    val bootloaderInstalled: String? get() = prefs.getString("bootloader_tag", null)
    fun loadBootloaderReleases() {
        bootloaderMsg = "Looking up m-bootloader releases…"
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Bootloader.parse(Http.getText(Bootloader.RELEASES_URL)) } }
            r.onSuccess { l -> bootloaderReleases = l; bootloaderMsg = if (l.isEmpty()) "No installable release was found." else "" }
             .onFailure { bootloaderMsg = "Could not read the release list: ${it.message}" }
        }
    }
    fun installBootloader(r: BootloaderRelease) {
        val meta = InstallMeta(null, r.version, "url-verified", installerOnly = true)
        prepareWith("m-bootloader ${r.version}", "any", meta) { progress -> store.download(r.url, r.sha256, r.size, progress) }
    }

    /** Install from a link. With a SHA-256 it is verified; without one it is flagged as unverified in the confirmation. */
    fun installFromUrl(url: String, sha256: String?, name: String = "Package from link", version: String? = null) {
        showAdd = false
        val meta = InstallMeta(null, version, if (sha256 != null) "url-verified" else "url")
        prepareWith(name, "any", meta) { progress ->
            if (sha256 != null) store.download(url, sha256.lowercase(), null, progress) else store.downloadUnverified(url, progress).first
        }
    }


    // ---- catalog ----
    fun loadCatalog() {
        viewModelScope.launch {
            val c = withContext(Dispatchers.IO) { runCatching { repo.load() } }
            c.onSuccess { catalog = it; catalogStatus = "Firmware list updated ${it.updated}" + if (!repo.mayRefresh()) " (refreshed at most once a day)" else "" }
             .onFailure { catalogStatus = catalog?.let { "Offline: showing the saved list" } ?: "Could not load the firmware list: ${it.message}" }
        }
    }

    // ---- device ----
    fun readDevice() {
        if (lessonPlaying) { readWanted = true; return }   // a lesson demo holds the port; read when it ends
        if (probing || flow is Flow.Running || flow is Flow.BackupRestoring || editor != null) return   // never open a second link to the unit during a write or an editor session
        probing = true
        viewModelScope.launch {
            try {
                romDownload = detectRomDownload()
                probe = probeDevice(transport)
                (probe as? Probe.Running)?.let { r ->
                    journal.clear()   // a running unit is not waiting for a resume
                    if (history.reconcile(r.identity.text)) historyList = history.all()   // firmware changed outside Conduit
                }
            } finally { probing = false }
        }
    }

    /** The chip's ROM download mode shows up as a USB mass-storage disk (4C4A:8057), not as MIDI. */
    private fun detectRomDownload(): Boolean = runCatching {
        (ctx.getSystemService(Context.USB_SERVICE) as UsbManager).deviceList.values.any { it.vendorId == 0x4C4A && it.productId == 0x8057 }
    }.getOrDefault(false)

    fun advice(): List<String> = Recovery.forProbe(probe, romDownload, pendingResume() != null)

    /** Treat a MIDI device with this name as an FM-1 (for units that enumerate under another name). */
    fun treatAsFm1(name: String) {
        prefs.edit().putStringSet("fm1_aliases", (prefs.getStringSet("fm1_aliases", emptySet()) ?: emptySet()) + name).apply()
        transport.refresh(); readDevice()
    }

    private fun batteryProblems(): List<Problem> {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return emptyList()
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return PhonePower.check(level, plugged)
    }

    fun shareReport(): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "FM-1 Conduit install report"); putExtra(Intent.EXTRA_TEXT, lastReport)
    }, "Share install report")

    // ---- library ----
    fun refreshLibrary() {
        library = store.all().map { f -> f to runCatching { FirmwarePackage.parse(f.readBytes()) }.getOrNull() }
    }
    fun importFile(uri: Uri) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching {
                val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                store.import(bytes)
            } }
            r.onFailure { flow = Flow.Error("That file is not a valid FM-1 firmware package (.fwsc): ${it.message}") }
            refreshLibrary()
        }
    }
    fun deleteFromLibrary(f: File) { f.delete(); refreshLibrary() }

    // ---- install flow ----
    fun installEntry(e: CatalogEntry) = prepare(e.name, e.packageUrl, e.sha256, e.size, e.chip, null, InstallMeta(e.id, e.version, "catalog"))
    fun installFile(f: File) {
        val e = catalog?.entries?.firstOrNull { it.sha256 == f.name.removeSuffix(".fwsc") }
        prepare(e?.name ?: f.name.take(12), null, null, null, e?.chip ?: "any", f, InstallMeta(e?.id, e?.version, if (e != null) "catalog" else "file"))
    }
    fun returnToStock() {
        val s = catalog?.stock
        if (s?.packageUrl == null) { flow = Flow.Error("The stock firmware entry is not in the firmware list yet."); return }
        if (s.sha256 != STOCK_V15_SHA) { flow = Flow.Error("The firmware list's stock package does not match the known V15 checksum. Not installing."); return }
        prepare("Stock firmware V15", s.packageUrl, STOCK_V15_SHA, s.size, "any", null, InstallMeta("stock-v15", "15", "catalog"))
    }
    /** Resume an interrupted install: the unit is in update mode and needs the same package again. */
    fun pendingResume(): Pair<String, File>? {
        val j = journal.pending() ?: return null
        val f = store.fileFor(j.sha256)
        return if (f.exists()) j.title to f else null
    }

    /** Resume whatever the journal says was interrupted (a switch resumes from its current hop). */
    fun resumePending() {
        val j = journal.pending() ?: return
        val f = store.fileFor(j.sha256)
        if (!f.exists()) { flow = Flow.Error("The interrupted package is no longer stored."); return }
        val n = j.next
        if (n == null) { installFile(f); return }
        val nf = store.fileFor(n.sha256)
        if (!nf.exists()) { flow = Flow.Error("The package to install after stock is no longer stored."); return }
        prepareWith(n.title, n.chip, InstallMeta(n.entryId, n.version, n.source)) { _ -> f }
        resumeSwitchTarget = nf
    }
    private var resumeSwitchTarget: File? = null

    /** Re-runs the last prepare (probe, checks, review screen); set by prepareWith. */
    private var reviewAgain: (() -> Unit)? = null
    var reviewPending by mutableStateOf(false); private set
    /** "Back up first" on the review screen: take the read-only backup, then offer to return to the review. */
    fun backupFirst() {
        if (flow !is Flow.Confirm) return
        reviewPending = true; flow = null; backupNow()
    }
    fun retryBackupFirst() { flow = null; backupNow() }
    /** Back on the review step: prepare again (re-probes the unit and rebuilds the checks). */
    fun backToReview() { val r = reviewAgain; reviewPending = false; flow = null; r?.invoke() }

    private fun prepare(title: String, url: String?, sha: String?, size: Long?, chip: String, file: File?, meta: InstallMeta) =
        prepareWith(title, chip, meta) { progress -> file ?: store.download(url!!, sha!!, size, progress) }

    private fun prepareWith(title: String, chip: String, meta: InstallMeta, get: (progress: (Long, Long?) -> Unit) -> File) {
        if (editor != null) { flow = Flow.Error("Close the editor first: it is using the FM-1's USB port."); return }
        if (lessonPlaying) { flow = Flow.Error("A lesson demo is playing on the FM-1. Stop it first."); return }
        job?.cancel()
        val gen = ++prepGen
        reviewAgain = { prepareWith(title, chip, meta, get) }
        job = viewModelScope.launch {
            try {
                flow = Flow.Preparing(title, "Downloading…", 0f)
                // A superseded download aborts itself instead of overwriting a newer screen.
                val f = withContext(Dispatchers.IO) { get { n, total ->
                    if (gen != prepGen) throw CancellationException("superseded")
                    flow = Flow.Preparing(title, "Downloading…", total?.let { n.toFloat() / it }) } }
                refreshLibrary()
                val pkg = withContext(Dispatchers.IO) { FirmwarePackage.parse(f.readBytes()) }
                flow = Flow.Preparing(title, "Checking the FM-1…", null)
                val p = probeDevice(transport).also { probe = it }
                val id = when (p) { is Probe.Running -> p.identity; is Probe.InUpdateMode -> Identity(p.identity ?: "ota-unknown"); else -> null }
                val customToCustom = !meta.installerOnly && p is Probe.Running && !p.identity.isStock && !Preflight.isStockProduct(pkg.product)
                var plan: SwitchPlan? = null
                if (customToCustom) {
                    flow = Flow.Preparing(title, "Getting stock V15 for the safe switch…", null)
                    val st = catalog?.stock
                    val stUrl = st?.packageUrl
                    if (st == null || stUrl == null || st.sha256 != STOCK_V15_SHA) throw IllegalStateException("Switching between custom firmwares goes through stock V15, but the stock package is not available in the firmware list.")
                    val sf = withContext(Dispatchers.IO) { store.download(stUrl, STOCK_V15_SHA, st.size) { _, _ -> } }
                    plan = SwitchPlan(withContext(Dispatchers.IO) { FirmwarePackage.parse(sf.readBytes()) }, pkg, title, chip, meta)
                }
                val known = pkg.sha256 == STOCK_V15_SHA || catalog?.entries?.any { it.sha256 == pkg.sha256 } == true || meta.source == "url-verified"
                val extra = if (known) emptyList() else listOf(Problem(Severity.WARN, "unverified",
                    "This package is not on the verified firmware list (SHA-256 ${pkg.sha256.take(16)}…). Only install firmware you trust: it runs on your FM-1."))
                val mb = (p as? Probe.InUpdateMode)?.mboot
                val base = if (plan != null) Preflight.check(Identity("FM-1_015"), pkg, chip) + Problem(Severity.INFO, "via-stock",
                    "Switching from ${id?.text} to $title goes through stock V15 first: two writes, about two minutes. If the second write fails, the unit stays on working stock firmware." +
                        (if (bootloaderInstalled != null) " Faster, with m-bootloader: cancel, switch the FM-1 off, hold PLAY while switching it on, choose MIDI mode in its menu, then install again. That is one write with no stock step." else ""))
                    else if (meta.installerOnly) Preflight.checkBootloader(id, pkg, mb) else Preflight.check(id, pkg, chip, mboot = mb)
                val leaving = if (meta.installerOnly) null else (p as? Probe.Running)?.identity?.takeIf { LeavingCustom.applies(it) }
                val warn = listOfNotNull(LeavingCustom.problem(leaving, catalog?.entries ?: emptyList(), historyList.lastOrNull()?.entryId))
                flow = Flow.Confirm(title, pkg, base + warn + extra + batteryProblems(), chip, meta, plan, leaving)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { flow = Flow.Error(e.message ?: e.toString()) }
        }
    }

    fun confirm() {
        val c = flow as? Flow.Confirm ?: return
        if (Preflight.blocked(c.problems)) return
        val resumed = resumeSwitchTarget; resumeSwitchTarget = null
        val plan = c.plan ?: resumed?.let { SwitchPlan(c.pkg, FirmwarePackage.parse(it.readBytes()), c.title, c.chip, c.meta) }
        if (resumed != null && plan != null) run(c.title, plan.target, c.chip, c.meta, plan) else run(c.title, c.pkg, c.chip, c.meta, c.plan)
    }
    fun resume() { val f = flow as? Flow.Finished ?: return; run(f.title, f.pkg, f.chip, f.meta, f.plan) }

    private fun run(title: String, pkg: FirmwarePackage, chip: String, meta: InstallMeta, plan: SwitchPlan? = null) {
        job?.cancel(); prepGen++
        val log = ArrayList<String>()
        val hops = if (plan != null) 2 else 1
        var hop = 1
        flow = Flow.Running(title, Phase.CHECKING, "Starting", null, log, hop, hops)
        val wl = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "conduit:update")
        job = AppScope.scope.launch {
            var phase = Phase.CHECKING
            try {
                wl.acquire(25 * 60 * 1000L)
                InstallService.start(ctx)
                // Keep the packages so Resume works even for imported files, and journal the install so it survives a restart.
                val first = plan?.stock ?: pkg
                withContext(Dispatchers.IO) {
                    store.import(first.raw)
                    if (plan != null) {
                        store.import(plan.target.raw)
                        journal.begin(first, "Stock V15 (before $title)", JournalNext(plan.target.sha256, title, chip, meta.entryId, meta.version, meta.source))
                    } else journal.begin(pkg, title)
                }
                var text = "Starting"; var frac: Float? = null
                fun push() { flow = Flow.Running(title, phase, text, frac, log.takeLast(200), hop, hops); InstallService.update(ctx, (if (hops > 1) "Step $hop of $hops: " else "") + text, frac) }
                val onEvent: (UpdateEvent) -> Unit = { ev ->
                    android.util.Log.i("conduit", ev.toString().take(300))
                    when (ev) {
                        is UpdateEvent.PhaseChanged -> { phase = ev.phase; text = ev.text; frac = null; log += ev.text; journal.update(ev.phase, log, ev.text) }
                        is UpdateEvent.Progress -> frac = ev.done.toFloat() / ev.total
                        is UpdateEvent.Log -> { log += ev.line; journal.update(phase, log, text) }
                    }
                    push()
                }
                var onStock = false
                val result: UpdateResult = if (plan == null) UpdateSession(transport, pkg, chip, installerOnly = meta.installerOnly, onEvent = onEvent).run() else {
                    val sr = Switcher(transport, plan.stock, plan.target, plan.chip,
                        onHop = { h, p ->
                            hop = h
                            if (h == 2) {
                                // Stock is on the unit and verified: record it, and journal the target alone so a resume installs only that.
                                history.add(InstalledRecord("stock-v15", "Stock firmware V15", "15", p0(plan.stock), plan.stock.sha256, System.currentTimeMillis(), "catalog"))
                                historyList = history.all()
                                journal.begin(p, title); log += "Stock V15 installed and verified. Installing $title."
                            }
                            phase = Phase.CHECKING; text = if (h == 1) "Step 1 of 2: stock V15" else "Step 2 of 2: $title"; frac = null; push()
                        },
                        onEvent = { _, ev -> onEvent(ev) }).run()
                    when (sr) {
                        is SwitchResult.Done -> UpdateResult.Success(sr.identity, sr.verified)
                        is SwitchResult.StockFailed -> sr.result
                        is SwitchResult.StoppedOnStock -> { onStock = true; log += "Stopped on stock V15 after ${sr.attempts} attempt(s)."; sr.result }
                    }
                }
                lastReport = journal.report(journal.pending(), listOf("result: $result", "switch: ${plan != null}, on stock: $onStock", "device: " + transport.describeAll().joinToString { it.name }))
                // Keep the journal only if the unit is (or should be) waiting in update mode.
                if (!(result is UpdateResult.Failed && result.resumable)) journal.clear()
                // Only a verified result is recorded: an unexpected identity means we do not know what is on the unit.
                if (meta.installerOnly) {
                    // The unit's firmware did not change, so the install history stays as it is.
                    if (result is UpdateResult.Success) prefs.edit().putString("bootloader_tag", "v${meta.version}").apply()
                } else if (result is UpdateResult.Success && result.verified) {
                    withContext(Dispatchers.IO) { history.add(InstalledRecord(meta.entryId, title, meta.version, pkg.product, pkg.sha256, System.currentTimeMillis(), meta.source)) }
                    historyList = history.all()
                }
                if (!appVisible) Notifications.installResult(ctx,
                    when (result) { is UpdateResult.Success -> "Install finished"; is UpdateResult.Failed -> if (onStock) "Stopped on stock firmware" else if (result.resumable) "Install interrupted: action needed" else "Install failed"; else -> "Install" },
                    when (result) { is UpdateResult.Success -> "$title: the FM-1 now reports ${result.identity}."; is UpdateResult.Failed -> result.message; else -> title })
                // A failed first hop keeps the plan so Resume reruns the whole switch; once stock is on the unit, retry installs the target alone.
                val keepPlan = if (plan != null && hop == 1 && result !is UpdateResult.Success) plan else null
                flow = Flow.Finished(title, result, log.takeLast(200), pkg, chip, meta, keepPlan, onStock)
                refreshLibrary(); probe = null
            } catch (e: CancellationException) {
                // Only a cancel before the unit committed discards the journal; after that Resume must stay available.
                if ((phase == Phase.CHECKING || phase == Phase.STAGING) && hop == 1) journal.clear()
                flow = null; throw e
            } catch (e: Exception) { flow = Flow.Error("Unexpected error: ${e.message}")
            } finally { InstallService.stop(ctx); if (wl.isHeld) wl.release() }
        }
    }
    private fun p0(p: FirmwarePackage) = p.product

    /** Cancel is only offered before the unit commits (while checking or staging). */
    fun cancel() { val r = flow as? Flow.Running; if (r != null && r.hop == 1 && r.phase in listOf(Phase.CHECKING, Phase.STAGING) && (r.frac ?: 0f) < 0.98f) job?.cancel() }
    fun dismiss() { if (flow !is Flow.Running && flow !is Flow.Restoring && flow !is Flow.BackingUp && flow !is Flow.BackupRestoring) { flow = null; pendingEditor = null; reviewPending = false } }

    // ---- the firmware makers' web editors, inside Conduit ----
    /** Editors for what is on the unit now: catalog entries with this product id and an editor page. */
    fun editorCandidates(identity: String): List<CatalogEntry> {
        val list = catalog?.fm1?.filter { it.product == identity && EditorSites.parse(it.editor) != null } ?: emptyList()
        val installed = historyList.lastOrNull()?.entryId
        // Several firmwares share one base identity (SLOOP, Clipper, FM1 Quest...): the one installed last, then checked editors, then the most popular.
        return list.sortedWith(compareByDescending<CatalogEntry> { it.id == installed }.thenByDescending { EditorSites.isVetted(it.editor) }.thenByDescending { it.stars ?: 0 })
    }
    /** GR!MM: a read-only backup first when there is none from the last half hour; other firmwares open straight away. */
    /** A site the user has not vetted: asks once per host before it may touch the unit's MIDI port. */
    var editorConfirm by mutableStateOf<CatalogEntry?>(null)
    private fun confirmedHosts(): Set<String> = prefs.getStringSet("editor_hosts", emptySet()) ?: emptySet()
    fun confirmEditorHost(yes: Boolean) {
        val e = editorConfirm ?: return; editorConfirm = null
        if (!yes) return
        EditorSites.host(e.editor)?.let { h -> prefs.edit().putStringSet("editor_hosts", confirmedHosts() + h).apply() }
        openEditorSafely(e)
    }
    fun openEditorSafely(e: CatalogEntry) {
        if (editor != null || flow != null || lessonPlaying) return
        val host = EditorSites.host(e.editor) ?: return
        if (!EditorSites.isVetted(e.editor) && host !in confirmedHosts()) { editorConfirm = e; return }
        val fam = Backups.family(e.product)
        val fresh = backups.any { (f, b) -> b?.family == fam && System.currentTimeMillis() - f.lastModified() < 30 * 60_000 }
        if (fam != null && !fresh) { pendingEditor = e; backupNow() } else openEditor(e)
    }
    fun openEditor(e: CatalogEntry) { if (flow == null && !lessonPlaying) { pendingEditor = null; editor = e } }
    fun closeEditor() { editor = null; readDevice() }

    // ---- backups of the unit's own data (read-only on the unit) ----
    fun refreshBackups() {
        backups = (backupDir.listFiles { f -> f.name.endsWith(".conduit-backup.json") }?.sortedByDescending { it.lastModified() } ?: emptyList())
            .map { f -> f to runCatching { BackupFile.fromJson(f.readText()) }.getOrNull() }
    }
    fun deleteBackup(f: File) { f.delete(); refreshBackups() }
    fun exportBackup(f: File, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } } } }
    }
    fun backupNow() {
        if (flow != null || editor != null || lessonPlaying) return
        flow = Flow.BackingUp(0f, "Starting")
        val wl = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "conduit:backup")
        job = AppScope.scope.launch {
            try {
                wl.acquire(5 * 60 * 1000L)
                InstallService.start(ctx)
                val ident = (probe as? Probe.Running)?.identity?.text
                val r = Backups.take(transport, ident, onProgress = { f, t -> flow = Flow.BackingUp(f, t); InstallService.update(ctx, "Backing up: $t", f) })
                flow = when (r) {
                    is BackupResult.Done -> {
                        val name = r.file.family + "-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".conduit-backup.json"
                        withContext(Dispatchers.IO) { backupDir.mkdirs(); File(backupDir, name).writeText(r.file.toJson()) }
                        refreshBackups()
                        Flow.BackupDone(true, "Saved ${r.file.objects.size} items and ${r.file.samples.size} sample(s) from ${Backups.label(r.file.family)} ${r.file.firmware}. Find it under Library, Backups.")
                    }
                    is BackupResult.Refused -> Flow.BackupDone(false, r.message)
                    is BackupResult.Failed -> Flow.BackupDone(false, r.message)
                }
                probe = null
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { flow = Flow.BackupDone(false, "Unexpected error: ${e.message}")
            } finally { InstallService.stop(ctx); if (wl.isHeld) wl.release() }
        }
    }

    // ---- restore the stock factory voices ----
    fun startRestore() {
        if (lessonPlaying) { flow = Flow.Error("A lesson demo is playing on the FM-1. Stop it first."); return }
        if (editor != null) { flow = Flow.Error("Close the editor first: it is using the FM-1's USB port."); return }
        flow = Flow.RestoreConfirm(listOf(Problem(Severity.INFO, "restore",
            "This rewrites the unit's four voice banks (128 voices) with M-VAVE's factory voices, about 15 seconds. Voices you saved or edited in banks A to D are replaced. Firmware and settings are not touched.")) + batteryProblems())
    }
    fun confirmRestore() {
        if (flow !is Flow.RestoreConfirm) return
        flow = Flow.Restoring(0f, "Starting")
        val wl = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "conduit:restore")
        job = AppScope.scope.launch {
            try {
                wl.acquire(5 * 60 * 1000L)
                InstallService.start(ctx)
                val data = withContext(Dispatchers.IO) { ctx.assets.open("v15_factory_voices.bin").use { it.readBytes() } }
                val r = FactoryVoices.restore(transport, data) { f -> flow = Flow.Restoring(f, "Writing voice banks ${(f * 100).toInt()}%"); InstallService.update(ctx, "Restoring factory voices", f) }
                flow = when (r) {
                    FactoryVoices.Result.Done -> Flow.RestoreDone(true, "The factory voices are back. Scroll the PRESETS knob on the FM-1: the names should look normal.")
                    is FactoryVoices.Result.Refused -> Flow.RestoreDone(false, r.message)
                    is FactoryVoices.Result.Failed -> Flow.RestoreDone(false, r.message)
                }
                probe = null
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { flow = Flow.RestoreDone(false, "Unexpected error: ${e.message}")
            } finally { InstallService.stop(ctx); if (wl.isHeld) wl.release() }
        }
    }

    // ---- restore a GR!MM backup to the unit (screens in RestoreBackupScreens.kt) ----
    /** Review step for restoring [file]. [allowUndo] is false when the source is itself a safety copy, so there is never an Undo chain. */
    fun startBackupRestore(file: File, allowUndo: Boolean = true) {
        if (lessonPlaying) { flow = Flow.Error("A lesson demo is playing on the FM-1. Stop it first."); return }
        if (editor != null) { flow = Flow.Error("Close the editor first: it is using the FM-1's USB port."); return }
        if (flow != null) return
        val b = runCatching { BackupFile.fromJson(file.readText()) }.getOrNull()
        if (b == null || b.family != "grimm" || !b.verify()) { flow = Flow.Error("This backup file cannot be restored: it is unreadable or damaged."); return }
        val ident = (probe as? Probe.Running)?.identity?.text
        val problems = mutableListOf<Problem>()
        if (ident != GrimmBackup.IDENTITY) problems += Problem(Severity.BLOCK, "not-grimm",
            "The connected unit must be running GR!MM (it reports ${ident ?: "nothing"}). Connect it, turn it on, and check the Home tab.")
        flow = Flow.BackupRestoreConfirm(file, b, problems + batteryProblems(), allowUndo)
    }
    fun confirmBackupRestore() {
        val c = flow as? Flow.BackupRestoreConfirm ?: return
        if (editor != null || Preflight.blocked(c.problems)) return
        flow = Flow.BackupRestoring(0f, "Checking the FM-1")
        val wl = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "conduit:backup-restore")
        job = AppScope.scope.launch {
            try {
                wl.acquire(10 * 60 * 1000L)
                InstallService.start(ctx)
                fun prog(f: Float, t: String) { flow = Flow.BackupRestoring(f, t); InstallService.update(ctx, "Restoring backup: $t", f) }
                val ident = (probeDevice(transport) as? Probe.Running)?.identity?.text
                if (ident != GrimmBackup.IDENTITY) {
                    flow = Flow.BackupRestoreDone(BackupRestoreKind.REFUSED, "The connected unit must be running GR!MM (it reports ${ident ?: "nothing"}). Nothing was changed.", null, false); return@launch
                }
                // A safety copy of what is on the unit now; nothing is written unless it is saved and reads back intact.
                val sr = Backups.take(transport, ident, onProgress = { f, _ -> prog(f * 0.3f, "Saving a safety copy") })
                val safety = (sr as? BackupResult.Done)?.file
                if (safety == null) {
                    val why = (sr as? BackupResult.Refused)?.message ?: (sr as? BackupResult.Failed)?.message ?: "unknown error"
                    flow = Flow.BackupRestoreDone(BackupRestoreKind.REFUSED, "Could not save a safety copy of what is on the unit now, so nothing was written. $why", null, false); return@launch
                }
                val name = "grimm-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + "-before-restore.conduit-backup.json"
                val safetyFile = File(backupDir, name)
                val saved = withContext(Dispatchers.IO) { runCatching { backupDir.mkdirs(); safetyFile.writeText(safety.toJson()); BackupFile.fromJson(safetyFile.readText()).verify() }.getOrDefault(false) }
                if (!saved) {
                    safetyFile.delete()
                    flow = Flow.BackupRestoreDone(BackupRestoreKind.REFUSED, "Could not save the safety copy on this phone (storage problem?), so nothing was written to the unit.", null, false); return@launch
                }
                refreshBackups()
                val r = GrimmRestore.restore(transport, c.backup, safety) { f, t -> prog(0.3f + 0.7f * f, t) }
                flow = when (r) {
                    is RestoreResult.Done -> Flow.BackupRestoreDone(BackupRestoreKind.DONE, r.summary, safetyFile, false)
                    is RestoreResult.Refused -> Flow.BackupRestoreDone(BackupRestoreKind.REFUSED, r.message, safetyFile, false)
                    is RestoreResult.Failed -> Flow.BackupRestoreDone(BackupRestoreKind.FAILED, r.message, safetyFile, r.partial && c.allowUndo)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { flow = Flow.BackupRestoreDone(BackupRestoreKind.FAILED, "Unexpected error: ${e.message}", null, false)
            } finally { probe = null; InstallService.stop(ctx); if (wl.isHeld) wl.release() }
        }
    }
    /** After a partial failure: review restoring the safety copy. That run offers no further Undo. */
    fun restoreSafetyCopy() {
        val f = (flow as? Flow.BackupRestoreDone)?.safetyFile ?: return
        flow = null
        viewModelScope.launch { probe = probeDevice(transport); startBackupRestore(f, allowUndo = false) }
    }
}
