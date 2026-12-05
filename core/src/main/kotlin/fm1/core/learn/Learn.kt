package fm1.core.learn

/** CONTRACT STUBS: the Learn-core agent replaces these bodies (same signatures). */

/** Plays a [Demo] over MIDI on a [MidiSink]. [stop] must end every note that is sounding (note-offs plus All Notes Off). */
class DemoPlayer(private val sink: MidiSink) {
    suspend fun play(demo: Demo) { /* stub */ }
    fun stop() { /* stub */ }
}

/** Loads the lessons shipped as resources (`learn/index.json` lists the ids, `learn/<id>.json` holds each lesson). */
object LessonRepository {
    fun loadAll(): List<Lesson> = emptyList()   // stub
}
