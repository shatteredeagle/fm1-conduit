package fm1.core.learn

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToLong

/** Checks lessons and demos before they are shown or played. Every function returns problem texts; empty means fine. */
object LessonValidator {
    val sceneKinds = setOf("keyboard", "wave", "adsr", "lfo", "beats", "filter", "text")
    val demoNeeds = setOf("notes", "instrument")

    fun check(lesson: Lesson): List<String> {
        val p = mutableListOf<String>()
        val who = "lesson '${lesson.id}'"
        if (lesson.id.isBlank()) p += "lesson id is blank"
        if (lesson.title.isBlank()) p += "$who: title is blank"
        if (lesson.minutes !in 1..10) p += "$who: minutes ${lesson.minutes} not in 1..10"
        if (lesson.track.isBlank()) p += "$who: track is blank"
        lesson.animation.forEachIndexed { i, s ->
            val w = "$who: scene #$i (${s.kind})"
            if (s.kind !in sceneKinds) p += "$w: unknown kind"
            if (s.at < 0.0) p += "$w: at ${s.at} is negative"
            if (s.until < 0.0) p += "$w: until ${s.until} is negative"
            if (!(s.at < s.until)) p += "$w: at ${s.at} must be before until ${s.until}"
        }
        dupes(lesson.demos.map { it.id }).forEach { p += "$who: duplicate demo id '$it'" }
        lesson.demos.forEach { d -> checkDemo(d).forEach { p += "$who: $it" } }
        if (lesson.sources.isEmpty()) p += "$who: sources is empty"
        lesson.sources.forEachIndexed { i, s ->
            if (s.urls.none { it.startsWith("https://") && it.length > "https://".length }) p += "$who: source #$i has no https URL"
        }
        return p
    }

    fun checkDemo(d: Demo): List<String> {
        val p = mutableListOf<String>()
        val w = "demo '${d.id}'"
        if (d.id.isBlank()) p += "demo id is blank"
        if (d.needs !in demoNeeds) p += "$w: needs '${d.needs}' not in $demoNeeds"
        if (!(d.tempoBpm in 20.0..300.0)) p += "$w: tempo ${d.tempoBpm} not in 20..300"
        var usesCc = false
        d.events.forEachIndexed { i, e ->
            val ew = "$w event #$i"
            if (e.kind != "note" && e.kind != "cc") p += "$ew: kind '${e.kind}' must be note or cc"
            if (e.kind == "cc") usesCc = true
            if (e.ch !in 1..16) p += "$ew: channel ${e.ch} not in 1..16"
            if (e.a !in 0..127) p += "$ew: a ${e.a} not in 0..127"
            if (e.b !in 0..127) p += "$ew: b ${e.b} not in 0..127"
            if (!(e.beat >= 0.0)) p += "$ew: beat ${e.beat} must be >= 0"
            if (e.kind == "note" && !(e.lenBeats > 0.0)) p += "$ew: lenBeats ${e.lenBeats} must be > 0"
        }
        if (usesCc && d.needs != "instrument") p += "$w: uses cc events so needs must be 'instrument'"
        return p
    }

    /** [check] on every lesson plus ids unique across the list. */
    fun checkAll(lessons: List<Lesson>): List<String> =
        lessons.flatMap { check(it) } + dupes(lessons.map { it.id }).map { "duplicate lesson id '$it'" }

    private fun dupes(ids: List<String>) = ids.groupingBy { it }.eachCount().filter { it.value > 1 }.keys
}

/**
 * Plays a [Demo] over MIDI on a [MidiSink]. [stop] (or cancelling the caller) ends every note that is sounding
 * (note-offs, then All Notes Off and All Sound Off on each channel used). Only channel messages are ever sent.
 */
class DemoPlayer(private val sink: MidiSink, private val allowInstrument: Boolean = false) {
    @Volatile private var running: Job? = null

    /** Why [demo] would not be played, or null when it may be. */
    fun refusal(demo: Demo): String? {
        val bad = LessonValidator.checkDemo(demo)
        if (bad.isNotEmpty()) return bad.joinToString("; ")
        if (demo.needs != "notes" && !allowInstrument) return "demo needs '${demo.needs}' and instrument demos are not allowed"
        return null
    }

    private class Step(val beat: Double, val order: Int, val on: Boolean, val e: DemoEvent)

    /** Returns when the demo finished, was stopped, or was cancelled; always leaves nothing sounding. */
    suspend fun play(demo: Demo) {
        if (refusal(demo) != null) return
        val steps = mutableListOf<Step>()
        for (e in demo.events) {
            if (e.kind == "note") {
                steps += Step(e.beat, 2, true, e)
                steps += Step(e.beat + e.lenBeats, 0, false, e)   // offs before ons at the same instant
            } else steps += Step(e.beat, 1, true, e)
        }
        steps.sortWith(compareBy<Step> { it.beat }.thenBy { it.order })
        val channels = demo.events.map { it.ch }.toSortedSet()
        val sounding = mutableMapOf<Pair<Int, Int>, Int>()
        try {
            coroutineScope {
                val job = launch {
                    var nowMs = 0L
                    for (s in steps) {
                        val at = (s.beat * 60000.0 / demo.tempoBpm).roundToLong()
                        if (at > nowMs) { delay(at - nowMs); nowMs = at }
                        val e = s.e
                        val ch = e.ch - 1
                        if (e.kind == "cc") {
                            safeSend(byteArrayOf((0xB0 or ch).toByte(), e.a.toByte(), e.b.toByte()))
                        } else if (s.on) {
                            sounding.merge(ch to e.a, 1, Int::plus)
                            safeSend(byteArrayOf((0x90 or ch).toByte(), e.a.toByte(), e.b.toByte()))
                        } else {
                            val n = sounding[ch to e.a] ?: 0
                            if (n <= 1) sounding.remove(ch to e.a) else sounding[ch to e.a] = n - 1
                            safeSend(byteArrayOf((0x80 or ch).toByte(), e.a.toByte(), 0))
                        }
                    }
                }
                running = job
                job.join()
            }
        } finally {
            running = null
            withContext(NonCancellable) {
                for ((key, _) in sounding) safeSend(byteArrayOf((0x80 or key.first).toByte(), key.second.toByte(), 0))
                for (c in channels) {
                    safeSend(byteArrayOf((0xB0 or (c - 1)).toByte(), 123, 0))
                    safeSend(byteArrayOf((0xB0 or (c - 1)).toByte(), 120, 0))
                }
            }
        }
    }

    /** Ends the demo now; the running [play] does the clean-up and returns. Harmless when nothing plays. */
    fun stop() { running?.cancel(CancellationException("stopped")) }

    private fun safeSend(b: ByteArray) {
        try { sink.send(b) } catch (_: Exception) { /* keep going, clean-up must finish */ }
    }
}

/** Loads the lessons shipped as resources (`learn/index.json` lists the ids, `learn/<id>.json` holds each lesson). */
object LessonRepository {
    class LoadResult(val lessons: List<Lesson>, val errors: List<String>)

    /** Lessons in index order; a missing/broken file is skipped and passed to [onError]. No index means no lessons. */
    fun loadAll(root: String = "learn", onError: (String) -> Unit = {}): List<Lesson> =
        load(root, ::classpathText).also { r -> r.errors.forEach(onError) }.lessons

    internal fun load(root: String, read: (String) -> String?): LoadResult {
        val indexText = read("$root/index.json") ?: return LoadResult(emptyList(), emptyList())
        val ids = try {
            ((Json.parseToJsonElement(indexText) as JsonObject)["lessons"] as JsonArray).map { (it as JsonPrimitive).content }
        } catch (e: Exception) {
            return LoadResult(emptyList(), listOf("$root/index.json: ${e.message}"))
        }
        val errors = mutableListOf<String>()
        val out = mutableListOf<Lesson>()
        for (id in ids) {
            val path = "$root/$id.json"
            val text = read(path)
            if (text == null) { errors += "$path: missing"; continue }
            try {
                val l = LessonJson.parse(text)
                if (l.id != id) { errors += "$path: lesson id '${l.id}' does not match file name"; continue }
                out += l
            } catch (e: Exception) {
                errors += "$path: ${e.message?.lineSequence()?.firstOrNull()}"
            }
        }
        return LoadResult(out, errors)
    }

    private fun classpathText(path: String): String? =
        LessonRepository::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes().toString(Charsets.UTF_8) }
}
