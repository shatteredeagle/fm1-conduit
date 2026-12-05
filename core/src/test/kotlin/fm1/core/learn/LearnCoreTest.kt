package fm1.core.learn

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class LearnCoreTest {
    class Rec(val now: () -> Long = { 0 }, val failOn: (ByteArray) -> Boolean = { false }) : MidiSink {
        val log = mutableListOf<Pair<Long, List<Int>>>()
        override fun send(bytes: ByteArray) {
            log += now() to bytes.map { it.toInt() and 0xFF }
            if (failOn(bytes)) throw IllegalStateException("boom")
        }
        val msgs get() = log.map { it.second }
    }

    private fun good() = Lesson(
        id = "X1", title = "t", minutes = 5, track = "fundamentals", goal = "g",
        animation = listOf(Scene(0.0, 2.0, "text")),
        demos = listOf(scale(120.0)),
        sources = listOf(Source("c", listOf("https://example.com"))),
    )
    private fun scale(bpm: Double) = Demo("scale", "Scale", bpm,
        listOf(60, 62, 64, 65).mapIndexed { i, n -> DemoEvent(beat = i.toDouble(), a = n, b = 90, lenBeats = 1.0) })

    // ---- validator
    @Test fun validatorAcceptsGood() = assertEquals(emptyList(), LessonValidator.check(good()))

    @Test fun validatorRejectsEachBadCase() {
        val g = good()
        val d = g.demos[0]
        fun bad(l: Lesson, frag: String) { val p = LessonValidator.check(l); assertTrue(p.any { frag in it }, "expected '$frag' in $p") }
        bad(g.copy(id = ""), "id is blank")
        bad(g.copy(title = " "), "title")
        bad(g.copy(minutes = 0), "minutes")
        bad(g.copy(minutes = 11), "minutes")
        bad(g.copy(track = ""), "track")
        bad(g.copy(animation = listOf(Scene(-1.0, 2.0, "text"))), "negative")
        bad(g.copy(animation = listOf(Scene(2.0, 2.0, "text"))), "before until")
        bad(g.copy(animation = listOf(Scene(0.0, 2.0, "hologram"))), "unknown kind")
        bad(g.copy(demos = listOf(d.copy(events = listOf(DemoEvent(0.0, a = 128))))), "a 128")
        bad(g.copy(demos = listOf(d.copy(events = listOf(DemoEvent(0.0, a = 60, b = 200))))), "b 200")
        bad(g.copy(demos = listOf(d.copy(events = listOf(DemoEvent(0.0, a = 60, ch = 0))))), "channel")
        bad(g.copy(demos = listOf(d.copy(events = listOf(DemoEvent(0.0, a = 60, ch = 17))))), "channel")
        bad(g.copy(demos = listOf(d.copy(events = listOf(DemoEvent(-1.0, a = 60))))), "beat")
        bad(g.copy(demos = listOf(d.copy(events = listOf(DemoEvent(0.0, a = 60, lenBeats = 0.0))))), "lenBeats")
        bad(g.copy(demos = listOf(d.copy(needs = "magic"))), "needs")
        bad(g.copy(demos = listOf(d.copy(tempoBpm = 10.0))), "tempo")
        bad(g.copy(demos = listOf(d.copy(tempoBpm = 301.0))), "tempo")
        bad(g.copy(demos = listOf(d.copy(events = listOf(DemoEvent(0.0, "cc", a = 74, b = 10))))), "needs must be 'instrument'")
        bad(g.copy(demos = listOf(d, d)), "duplicate demo")
        bad(g.copy(sources = emptyList()), "sources")
        bad(g.copy(sources = listOf(Source("c", listOf("http://x.org")))), "https")
        bad(g.copy(sources = listOf(Source("c", emptyList()))), "https")
    }

    @Test fun ccWithInstrumentNeedsIsOk() {
        val d = scale(100.0).copy(needs = "instrument", events = listOf(DemoEvent(0.0, "cc", a = 74, b = 10)))
        assertEquals(emptyList(), LessonValidator.checkDemo(d))
    }

    @Test fun checkAllFindsDuplicateIds() {
        assertEquals(emptyList(), LessonValidator.checkAll(listOf(good(), good().copy(id = "X2"))))
        assertTrue(LessonValidator.checkAll(listOf(good(), good())).any { "duplicate lesson id" in it })
    }

    // ---- repository
    @Test fun loadsFixture() {
        val ls = LessonRepository.loadAll("learn_test")
        assertEquals(listOf("test-lesson"), ls.map { it.id })
        assertEquals(emptyList(), LessonValidator.checkAll(ls))
    }

    @Test fun missingRootIsEmpty() = assertEquals(emptyList(), LessonRepository.loadAll("no_such_root"))

    @Test fun brokenFilesAreSkippedAndReportedInIndexOrder() {
        val ok = { id: String -> LessonJson.write(good().copy(id = id)) }
        val files = mapOf(
            "r/index.json" to """{"lessons":["B","bad","gone","A","wrongid"]}""",
            "r/B.json" to ok("B"), "r/A.json" to ok("A"), "r/bad.json" to "{ not json",
            "r/wrongid.json" to ok("other"),
        )
        val r = LessonRepository.load("r") { files[it] }
        assertEquals(listOf("B", "A"), r.lessons.map { it.id })
        assertEquals(3, r.errors.size, r.errors.toString())
        assertTrue(r.errors.any { "gone" in it && "missing" in it })
    }

    @Test fun brokenIndexIsReportedNotThrown() {
        val r = LessonRepository.load("r") { if (it.endsWith("index.json")) "[]" else null }
        assertTrue(r.lessons.isEmpty()); assertEquals(1, r.errors.size)
    }

    /** Passes on an empty folder; fails loudly on any broken shipped lesson. */
    @Test fun everyShippedLessonValidates() {
        val errors = mutableListOf<String>()
        val ls = LessonRepository.loadAll { errors += it }
        assertEquals(emptyList(), errors, "shipped lesson files failed to load")
        val problems = LessonValidator.checkAll(ls)
        assertTrue(problems.isEmpty(), "shipped lessons are broken:\n" + problems.joinToString("\n"))
    }

    // ---- player
    private fun expectedScale(): List<List<Int>> = listOf(
        listOf(0x90, 60, 90), listOf(0x80, 60, 0), listOf(0x90, 62, 90), listOf(0x80, 62, 0),
        listOf(0x90, 64, 90), listOf(0x80, 64, 0), listOf(0x90, 65, 90), listOf(0x80, 65, 0))
    private val tail = listOf(listOf(0xB0, 123, 0), listOf(0xB0, 120, 0))

    @Test fun scaleTimingAt120() = runTest {
        val rec = Rec({ currentTime })
        DemoPlayer(rec).play(scale(120.0))
        // note-on 0, then off of one note and on of the next share an instant (off first), 500 ms per beat
        // sequence: on60@0, then off60 + on62 @500 ... off65 @2000 (the first on has no preceding off)
        val expected = listOf(0x90 to 0L, 0x80 to 500L, 0x90 to 500L)
        assertEquals(expected.map { it.second }, rec.log.take(3).map { it.first })
        assertEquals(listOf(listOf(0x90, 60, 90), listOf(0x80, 60, 0), listOf(0x90, 62, 90)), rec.msgs.take(3))
        assertEquals(listOf(0L, 500L, 500L, 1000L, 1000L, 1500L, 1500L, 2000L), rec.log.take(8).map { it.first })
        assertEquals(listOf(0x90, 0x80, 0x90, 0x80, 0x90, 0x80, 0x90, 0x80), rec.msgs.take(8).map { it[0] })
        assertEquals(listOf(60, 60, 62, 62, 64, 64, 65, 65), rec.msgs.take(8).map { it[1] })
        assertEquals(tail, rec.msgs.drop(8))
        assertEquals(2000L, currentTime)
    }

    @Test fun scaleTimingAt60() = runTest {
        val rec = Rec({ currentTime })
        DemoPlayer(rec).play(scale(60.0))
        assertEquals(listOf(0L, 1000L, 1000L, 2000L, 2000L, 3000L, 3000L, 4000L), rec.log.take(8).map { it.first })
        assertEquals(listOf(60, 60, 62, 62, 64, 64, 65, 65), rec.msgs.take(8).map { it[1] })
        assertEquals(4000L, currentTime)
    }

    @Test fun overlappingNotesAndChannel() = runTest {
        val rec = Rec()
        val d = Demo("o", "o", 120.0, listOf(
            DemoEvent(0.0, a = 60, b = 100, lenBeats = 2.0), DemoEvent(1.0, ch = 3, a = 64, b = 70, lenBeats = 0.5)))
        DemoPlayer(rec).play(d)
        assertEquals(listOf(
            listOf(0x90, 60, 100), listOf(0x92, 64, 70), listOf(0x82, 64, 0), listOf(0x80, 60, 0),
            listOf(0xB0, 123, 0), listOf(0xB0, 120, 0), listOf(0xB2, 123, 0), listOf(0xB2, 120, 0)), rec.msgs)
    }

    private fun hangingDemo() =
        Demo("c", "c", 120.0, listOf(DemoEvent(0.0, a = 60, lenBeats = 8.0), DemoEvent(1.0, a = 64, lenBeats = 8.0)))

    private fun assertNoneSounding(rec: Rec) {
        val on = mutableSetOf<Int>()
        for (m in rec.msgs) if (m[0] == 0x90) on += m[1] else if (m[0] == 0x80) on -= m[1]
        assertTrue(on.isEmpty(), "hanging notes $on")
    }

    @Test fun cancelMidDemoLeavesNothingHanging() = runTest {
        val rec = Rec()
        val j = launch { DemoPlayer(rec).play(hangingDemo()) }
        advanceTimeBy(700); runCurrent()
        assertEquals(2, rec.msgs.count { it[0] == 0x90 })
        j.cancel(); j.join()
        assertNoneSounding(rec)
        assertEquals(tail, rec.msgs.takeLast(2))
        assertEquals(700L, currentTime)
    }

    @Test fun stopMidDemoLeavesNothingHangingAndPlayReturns() = runTest {
        val rec = Rec()
        val p = DemoPlayer(rec)
        val j = launch { p.play(hangingDemo()) }
        advanceTimeBy(700); runCurrent()
        p.stop(); runCurrent()
        assertTrue(j.isCompleted && !j.isCancelled)
        assertNoneSounding(rec)
        assertEquals(tail, rec.msgs.takeLast(2))
        p.stop() // nothing playing: harmless
    }

    @Test fun sinkExceptionStillCleansUp() = runTest {
        val rec = Rec(failOn = { true })
        val j = launch { DemoPlayer(rec).play(hangingDemo()) }
        advanceTimeBy(700); runCurrent()
        j.cancel(); j.join()
        assertNoneSounding(rec)
        assertTrue(rec.msgs.contains(listOf(0xB0, 123, 0)) && rec.msgs.contains(listOf(0xB0, 120, 0)))
    }

    @Test fun sinkExceptionOnNoteOffStillSendsAllNotesOff() = runTest {
        val rec = Rec(failOn = { (it[0].toInt() and 0xF0) == 0x80 })
        DemoPlayer(rec).play(scale(120.0))
        assertEquals(1, rec.msgs.count { it == listOf(0xB0, 123, 0) })
        assertEquals(1, rec.msgs.count { it == listOf(0xB0, 120, 0) })
    }

    @Test fun instrumentDemosRefusedByDefault() = runTest {
        val d = scale(120.0).copy(needs = "instrument", events = listOf(DemoEvent(0.0, "cc", a = 74, b = 10)))
        val rec = Rec(); DemoPlayer(rec).play(d)
        assertTrue(rec.log.isEmpty())
        val rec2 = Rec(); DemoPlayer(rec2, allowInstrument = true).play(d)
        assertEquals(listOf(listOf(0xB0, 74, 10)) + tail, rec2.msgs)
    }

    @Test fun invalidDemoSendsNothing() = runTest {
        val rec = Rec()
        DemoPlayer(rec).play(scale(120.0).copy(events = listOf(DemoEvent(0.0, a = 300))))
        DemoPlayer(rec).play(scale(1.0))
        assertTrue(rec.log.isEmpty())
    }

    @Test fun onlyChannelMessagesOfTwoOrThreeBytes() = runTest {
        val rec = Rec()
        val d = Demo("m", "m", 100.0, listOf(DemoEvent(0.0, ch = 16, a = 127, b = 127, lenBeats = 0.25), DemoEvent(0.5, "cc", ch = 2, a = 1, b = 5)), needs = "instrument")
        DemoPlayer(rec, allowInstrument = true).play(d)
        DemoPlayer(rec).play(scale(120.0))
        assertTrue(rec.log.isNotEmpty())
        for (m in rec.msgs) {
            assertTrue(m.size in 2..3, "size $m")
            assertTrue(m[0] in 0x80..0xEF, "status ${m[0]}")
            assertTrue(m.drop(1).all { it in 0..127 }, "data $m")
        }
    }
}
