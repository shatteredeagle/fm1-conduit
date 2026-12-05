package fm1.conduit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import fm1.core.Severity
import fm1.core.learn.*
import fm1.core.looksLikeFm1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Plays lesson demos on the connected unit. One at a time; the MIDI port is open only while one plays. */
@Stable
private class DemoRunner(private val vm: ConduitViewModel, private val midi: LiveMidi) {
    var playingId by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<String?>(null)
    private var player: DemoPlayer? = null
    private var job: Job? = null

    fun start(scope: kotlinx.coroutines.CoroutineScope, demo: Demo) {
        if (playingId != null || vm.lessonPlaying) return
        val dev = vm.transport.devices.value.firstOrNull { it.second.looksLikeFm1() && !it.second.isLoader } ?: return
        error = null; playingId = demo.id; vm.holdPortForLesson(true)
        job = scope.launch(Dispatchers.Default) {
            val p = DemoPlayer(midi.sink); player = p
            try {
                val err = midi.open(dev.first)
                if (err != null) error = err else p.play(demo)
            } catch (_: CancellationException) {
            } catch (e: Exception) { error = "The demo stopped: ${e.message}" }
            finally {
                p.stop()                // note-offs and All Notes Off while the port is still open
                midi.close()
                player = null; playingId = null; vm.holdPortForLesson(false)
            }
        }
    }

    /** Ends every sounding note now, then lets the coroutine close the port. Safe to call when nothing plays. */
    fun stop() { player?.stop(); job?.cancel() }
}

@Composable
fun LessonScreen(vm: ConduitViewModel, lesson: Lesson, firstLesson: Boolean, progress: LearnProgress, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val runner = remember { DemoRunner(vm, LiveMidi(ctx)) }
    DisposableEffect(Unit) { onDispose { runner.stop() } }   // leaving the screen (Back, another tab) must not leave a note hanging
    val devices by vm.transport.devices.collectAsState()
    val unit = devices.firstOrNull { it.second.looksLikeFm1() && !it.second.isLoader }
    val blocked: String? = when {
        vm.editor != null -> "Close the editor first: it is using the FM-1's USB port."
        vm.flow != null -> "An install, backup or restore is in progress. Demos wait until it finishes."
        vm.probing -> "Checking the FM-1. Try again in a moment."
        unit == null -> "Connect your FM-1 with USB to hear this."
        else -> null
    }
    val done = progress.isDone(lesson.id)
    var revealed by rememberSaveable(lesson.id) { mutableStateOf(false) }
    var sources by rememberSaveable(lesson.id) { mutableStateOf(false) }
    var checking by rememberSaveable(lesson.id) { mutableStateOf(false) }
    // Points still being checked are for the curious: keep them out of the reading flow, one tap away at the bottom.
    val (checkSecs, bodySecs) = lesson.sections.partition { it.heading.equals("Still being checked", ignoreCase = true) }
    val uri = LocalUriHandler.current

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ onBack() }, Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to lessons") }
            Badge("${lesson.id} · ${lesson.minutes} min", cs.secondaryContainer, cs.onSecondaryContainer, Modifier.offset(x = (-12).dp))
            Spacer(Modifier.weight(1f))
            if (done) StatusPill("Done", Brand.Ok)
        }
        Text(lesson.title, style = MaterialTheme.typography.headlineSmall)
        Text(lesson.goal, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
        if (firstLesson) NoteRow("Demos play through the FM-1 itself. The sound comes from the unit's own output, not from this phone, so plug in headphones or speakers there.", Severity.INFO)

        if (lesson.terms.isNotEmpty()) {
            SectionTitle("Words to know")
            for (t in lesson.terms) Column(Modifier.fillMaxWidth().background(cs.surfaceContainer, MaterialTheme.shapes.medium).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(t.term, style = MaterialTheme.typography.titleSmall, color = cs.primary)
                Text(t.def, style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (lesson.animation.isNotEmpty()) { SectionTitle("Watch"); DiagramPlayer(lesson.animation) }

        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (sec in bodySecs) {
                    if (sec.heading.isNotBlank()) Text(sec.heading, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
                    for (p in sec.paragraphs) Text(p, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }

        if (lesson.demos.isNotEmpty()) {
            SectionTitle("Hear it on the FM-1")
            for (d in lesson.demos) {
                if (d.needs == "instrument") {
                    Row(Modifier.fillMaxWidth().background(cs.surfaceContainer, MaterialTheme.shapes.medium).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.label, style = MaterialTheme.typography.titleSmall)
                            Text("Animation only on this firmware", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                } else {
                    val mine = runner.playingId == d.id
                    Button({ if (mine) runner.stop() else runner.start(scope, d) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = MaterialTheme.shapes.large,
                        enabled = mine || (blocked == null && runner.playingId == null),
                        colors = if (mine) ButtonDefaults.buttonColors(containerColor = cs.errorContainer, contentColor = cs.onErrorContainer) else ButtonDefaults.buttonColors()) {
                        if (mine) Icon(Icons.Filled.Close, null, Modifier.size(18.dp)) else Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp)); Text(if (mine) "Stop: ${d.label}" else d.label, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            if (blocked != null && runner.playingId == null) Text(blocked, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            runner.error?.let { NoteRow(it, Severity.WARN) }
        }

        if (lesson.tryIt.isNotBlank()) {
            SectionTitle("Try it")
            Column(Modifier.fillMaxWidth().background(cs.primaryContainer.copy(alpha = 0.5f), MaterialTheme.shapes.medium).padding(14.dp)) {
                Text(lesson.tryIt, style = MaterialTheme.typography.bodyLarge, color = cs.onPrimaryContainer)
            }
        }

        lesson.check?.let { c ->
            SectionTitle("Check yourself")
            Column(Modifier.fillMaxWidth().background(cs.surfaceContainer, MaterialTheme.shapes.medium).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(c.q, style = MaterialTheme.typography.titleSmall)
                if (revealed) Text(c.a, style = MaterialTheme.typography.bodyLarge, color = cs.tertiary)
                else OutlinedButton({ revealed = true; progress.markDone(lesson.id) }) { Text("Show the answer") }
            }
        }

        if (!done) FilledTonalButton({ progress.markDone(lesson.id) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(Icons.Filled.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Mark done")
        } else TextButton({ progress.clear(lesson.id) }) { Text("Mark as not done") }

        if (checkSecs.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().clickable { checking = !checking }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Still being checked", Modifier.weight(1f))
                Icon(if (checking) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, if (checking) "Hide" else "Show")
            }
            if (checking) for (sec in checkSecs) for (p in sec.paragraphs) Text("• $p", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
        }
        if (lesson.sources.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().clickable { sources = !sources }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Sources (${lesson.sources.size})", Modifier.weight(1f))
                Icon(if (sources) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, if (sources) "Hide sources" else "Show sources")
            }
            if (sources) for (src in lesson.sources) Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(src.claim, style = MaterialTheme.typography.bodyMedium)
                for (u in src.urls) Text(u, style = MaterialTheme.typography.bodySmall, color = cs.primary, modifier = Modifier.clickable { runCatching { uri.openUri(u) } })
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
