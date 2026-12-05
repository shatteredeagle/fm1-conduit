package fm1.core.learn

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The format of a Learn-tab lesson (JSON, one file per lesson under core/src/main/resources/learn/).
 * Written by hand from the checked drafts in the vault (Projects/fm1-conduit/lessons/_drafts). Every fact in a lesson has a source.
 */
@Serializable
data class Lesson(
    val id: String,                 // "F1", "S4", later "G3"
    val title: String,
    val minutes: Int,               // 10 at most
    val track: String,              // "fundamentals" | "synth" | firmware course ids later
    val goal: String,
    val terms: List<Term> = emptyList(),
    val sections: List<Section> = emptyList(),     // the explanation: short paragraphs under optional headings
    val animation: List<Scene> = emptyList(),      // timeline of diagram scenes with captions
    val demos: List<Demo> = emptyList(),           // things Conduit can play on the unit
    val tryIt: String = "",
    val check: Check? = null,
    val sources: List<Source> = emptyList(),
    val status: String = "checked",
)

@Serializable data class Term(val term: String, val def: String)
@Serializable data class Section(val heading: String = "", val paragraphs: List<String>)

/** One scene of the animated diagram. [kind] picks the drawing; [data] holds its parameters (see docs/LEARN-FORMAT.md). */
@Serializable
data class Scene(val at: Double, val until: Double, val kind: String, val caption: String = "", val data: JsonObject = JsonObject(emptyMap()))

/**
 * A short piece of playing sent over MIDI. [needs] says what the unit must accept: "notes" (any synth) or "instrument"
 * (a parameter move that only some firmwares map; the lesson then shows it as an animation only unless the unit is known to support it).
 */
@Serializable
data class Demo(val id: String, val label: String, val tempoBpm: Double, val events: List<DemoEvent>, val needs: String = "notes")

/** kind "note": a = MIDI note, b = velocity, [lenBeats] long. kind "cc": a = controller, b = value (instant). beat counts from 0. */
@Serializable data class DemoEvent(val beat: Double, val kind: String = "note", val ch: Int = 1, val a: Int, val b: Int = 80, val lenBeats: Double = 1.0)

@Serializable data class Check(val q: String, val a: String)
@Serializable data class Source(val claim: String, val urls: List<String>)

/** Where the player sends bytes (the unit's MIDI port, or a recorder in tests). */
fun interface MidiSink { fun send(bytes: ByteArray) }

object LessonJson {
    val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    fun parse(text: String): Lesson = json.decodeFromString(Lesson.serializer(), text)
    fun write(l: Lesson): String = json.encodeToString(Lesson.serializer(), l)
}
