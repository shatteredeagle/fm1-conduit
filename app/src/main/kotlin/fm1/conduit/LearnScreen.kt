package fm1.conduit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fm1.core.Severity
import fm1.core.learn.*
import kotlinx.serialization.json.*

/** Course names shown on the Learn home. Unknown tracks (firmware courses later) show their track id capitalised. */
private fun courseName(track: String) = when (track) {
    "fundamentals" -> "Music basics"
    "synth" -> "How a synth works"
    else -> track.replaceFirstChar { it.uppercase() }
}

private fun trackOf(l: Lesson): String = l.track.ifBlank { when (l.id.firstOrNull()) { 'F' -> "fundamentals"; 'S' -> "synth"; else -> "other" } }
private fun order(l: Lesson): Int = l.id.dropWhile { !it.isDigit() }.toIntOrNull() ?: 0

/** Loaded once; if the repository has nothing yet (content still arriving) one built-in sample keeps the screen reviewable. */
private fun loadLessons(): Pair<List<Lesson>, Boolean> {
    val all = runCatching { LessonRepository.loadAll() }.getOrDefault(emptyList())
    return if (all.isEmpty()) listOf(SampleLesson) to true else all to false
}

@Composable
fun LearnScreen(vm: ConduitViewModel) {
    val ctx = LocalContext.current
    val progress = remember { LearnProgress(ctx) }
    val (lessons, isSample) = remember { loadLessons() }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val open = lessons.firstOrNull { it.id == openId }
    BackHandler(enabled = open != null) { openId = null }
    if (open != null) {
        LessonScreen(vm, open, firstLesson = open.id == lessons.first().id, progress = progress, onBack = { openId = null })
        return
    }
    val courses = lessons.groupBy { trackOf(it) }.toList().sortedBy { (k, _) -> when (k) { "fundamentals" -> 0; "synth" -> 1; else -> 2 } }
    val cs = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Learn", style = MaterialTheme.typography.headlineSmall)
            Text("Short lessons on music and on how a synth works. Each takes ten minutes or less.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        if (isSample) item {
            NoteRow("The lessons are not installed yet. This is one sample lesson so you can see how they look.", Severity.INFO, Modifier.padding(top = 8.dp))
        }
        for ((track, list) in courses) {
            val sorted = list.sortedBy { order(it) }
            item(key = "h-$track") {
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle(courseName(track))
                    Spacer(Modifier.weight(1f))
                    Text("${sorted.count { progress.isDone(it.id) }} of ${sorted.size} done", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
            }
            items(sorted, key = { it.id }) { l -> LessonRow(l, progress.isDone(l.id)) { openId = l.id } }
        }
    }
}

@Composable
private fun LessonRow(l: Lesson, done: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(cs.surfaceContainer, MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(28.dp).background(if (done) Brand.Ok else cs.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.Filled.Check, "Done", Modifier.size(16.dp), tint = cs.surface)
            else Text(l.id, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
        }
        Column(Modifier.weight(1f)) {
            Text(l.title, style = MaterialTheme.typography.titleSmall)
            Text(l.goal, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Text("${l.minutes} min", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
    }
}

private fun obj(vararg p: Pair<String, JsonElement>) = JsonObject(mapOf(*p))
private fun n(v: Number) = JsonPrimitive(v)
private fun s(v: String) = JsonPrimitive(v)
private fun arr(vararg v: Number) = JsonArray(v.map { JsonPrimitive(it) })

/** Placeholder content for review only; shown just when [LessonRepository.loadAll] returns nothing. */
private val SampleLesson = Lesson(
    id = "F0", title = "Sample: notes, waves and envelopes", minutes = 5, track = "fundamentals",
    goal = "See every kind of diagram a lesson can use, and hear a short demo on your FM-1.",
    terms = listOf(Term("Note", "A single pitch, such as middle C."), Term("Envelope", "How a sound's loudness changes from key press to silence.")),
    sections = listOf(
        Section("What you will see", listOf("Lessons are short. A diagram plays above the text and you can scrub it with the slider.", "Press Play, or drag the slider to any moment.")),
        Section("", listOf("This sample is built into the app and goes away once the real lessons are installed.")),
    ),
    animation = listOf(
        Scene(0.0, 4.0, "keyboard", "Middle C is MIDI note 60. Highlighted keys show the notes being talked about.", obj("from" to n(48), "to" to n(72), "highlight" to arr(60, 64, 67), "labels" to s("letters"), "bracket" to arr(60, 72))),
        Scene(4.0, 8.0, "wave", "A saw wave, with its harmonics drawn faintly beneath it.", obj("shape" to s("saw"), "cycles" to n(3), "harmonics" to JsonPrimitive(true))),
        Scene(8.0, 12.0, "adsr", "Attack, Decay, Sustain, Release: the loudness over one key press.", obj("a" to n(0.15), "d" to n(0.25), "s" to n(0.6), "r" to n(0.5), "gate" to n(1.0))),
        Scene(12.0, 16.0, "lfo", "A slow wave can push a setting up and down.", obj("target" to s("filter"), "rate" to n(1.5), "depth" to n(0.7))),
        Scene(16.0, 20.0, "beats", "Beats group into measures, and each beat splits into steps.", obj("bpm" to n(120), "signature" to arr(4, 4), "measures" to n(2), "subdivision" to n(4), "filled" to arr(0, 4, 8, 12, 16, 22, 24, 28))),
        Scene(20.0, 24.0, "filter", "A low-pass filter lets low sounds through and cuts the high ones.", obj("type" to s("lowpass"), "cutoff" to n(0.45), "resonance" to n(0.5))),
        Scene(24.0, 27.0, "text", "That is the whole toolbox."),
    ),
    demos = listOf(
        Demo("c-major", "Play a C major chord", 100.0, listOf(60, 64, 67).map { DemoEvent(0.0, "note", 1, it, 80, 3.0) }),
        Demo("sweep", "Sweep the filter", 100.0, listOf(DemoEvent(0.0, "cc", 1, 74, 20), DemoEvent(2.0, "cc", 1, 74, 110)), needs = "instrument"),
    ),
    tryIt = "Press Play on the diagram, then drag the slider back and forth.",
    check = Check("Which letter of ADSR is how long a note keeps sounding while the key is held?", "Sustain, the S, is the level it stays at while the key is held."),
    sources = listOf(Source("Middle C is MIDI note 60.", listOf("https://www.midi.org/specifications"))),
)
