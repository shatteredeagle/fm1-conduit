package fm1.core.backup

import fm1.core.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.util.Base64
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class GrimmRestoreTest {
    /** A simulated GR!MM unit with PUT: stop/silence state, rc codes, CRC check, readonly (factory) objects. */
    private class FakeGrimm(
        seed: Long = 1, val identity: String = "FM-1_966", val settingsSize: Int = 170, val format: Int = 1,
        var stopped: Boolean = true,
        val rcBegin: Map<Int, Int> = emptyMap(), val rcCommit: Map<Int, Int> = emptyMap(),
        val corruptOnCommit: Set<Int> = emptySet(), val linkLostOnDataOfObj: Int? = null,
        val readonly: Set<Int> = emptySet(),
    ) : Transport {
        val objects = HashMap<Int, ByteArray>()
        val sent = ArrayList<ByteArray>()
        /** (op, obj) of every PUT, in order, and the size of every DATA piece. */
        val puts = ArrayList<Pair<Int, Int>>()
        val pieceSizes = ArrayList<Int>()
        private var open: Int? = null; private var openLen = 0; private var openCrc = 0L; private val buf = java.io.ByteArrayOutputStream()
        init {
            val r = java.util.Random(seed)
            fun rnd(n: Int) = ByteArray(n).also { r.nextBytes(it) }
            objects[0] = rnd(settingsSize).also { if (settingsSize > 167) it[167] = 3 }
            for (s in 1..4) objects[s] = rnd(2532)
            for (k in 0 until 64) objects[16 + k] = rnd(64)
            val sample = rnd(480) + ByteArray(32) { 0xFF.toByte() }
            sample[16] = (700 and 0xFF).toByte(); sample[17] = (700 shr 8).toByte(); sample[18] = 0; sample[19] = 0
            objects[5] = sample + rnd(700)
        }
        val putCommands get() = puts.map { it.first }
        private val desc = DeviceDesc("FM-1", 0x1209, 0x0001, 1)
        override suspend fun list() = listOf(desc)
        override suspend fun present(match: (DeviceDesc) -> Boolean) = desc.takeIf(match)
        override suspend fun open(timeoutMs: Long, match: (DeviceDesc) -> Boolean): SysexLink? = object : SysexLink {
            private val out = ArrayDeque<ByteArray>()
            override val desc get() = this@FakeGrimm.desc
            private fun reply(cmd: Int, vararg parts: ByteArray) { out += byteArrayOf(0xF0.toByte(), 0x7D, 0x47, 0x52, cmd.toByte()) + parts.fold(ByteArray(0)) { a, b -> a + b } + byteArrayOf(0xF7.toByte()) }
            private fun putReply(op: Int, obj: Int, rc: Int) = reply(22, byteArrayOf(op.toByte(), obj.toByte(), rc.toByte()))
            override suspend fun send(message: ByteArray) {
                sent += message
                if (message[1] != 0x7D.toByte()) {
                    val f = Frame.decode(message)
                    if (f.cmd == Cmd.IDENTITY) out += Frame(Cmd.IDENTITY, identity.toByteArray().copyOf(27)).encode()
                    return
                }
                when (message[4].toInt()) {
                    20 -> reply(20, byteArrayOf(2, format.toByte()) + "3.0".toByteArray() + byteArrayOf(0, 64, 64, 40) + EditorCodec.u35(2532) + EditorCodec.u35(settingsSize.toLong()) + byteArrayOf(4, 1))
                    15 -> reply(15, byteArrayOf(4) + (0 until 4).map { k -> byteArrayOf((if (k == 0) 1 else 0).toByte()) + "S${k}".toByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0, 0) }.fold(ByteArray(0)) { a, b -> a + b } + byteArrayOf(60, 60, 60, 60))
                    21 -> {
                        val obj = message[5].toInt(); val off = EditorCodec.readU35(message, 6).toInt(); val n = EditorCodec.readU14(message, 11)
                        val o = objects[obj]
                        if (o == null || off + n > o.size) { reply(21, byteArrayOf(obj.toByte(), 1), EditorCodec.u35(off.toLong()), EditorCodec.u14(n)); return }
                        reply(21, byteArrayOf(obj.toByte(), 0), EditorCodec.u35(off.toLong()), EditorCodec.u14(n), EditorCodec.pack7(o.copyOfRange(off, off + n)))
                    }
                    22 -> put(message)
                }
            }
            private fun put(m: ByteArray) {
                val op = m[5].toInt(); val obj = m[6].toInt()
                puts += op to obj
                when (op) {
                    0 -> {
                        buf.reset(); open = null
                        val len = EditorCodec.readU35(m, 8).toInt()
                        val okLen = if (obj == 0) len in 168..settingsSize else objects[obj]?.size == len
                        val rc = when {
                            rcBegin[obj] != null -> rcBegin[obj]!!
                            !stopped -> 3
                            obj in readonly || objects[obj] == null || obj in 5..8 -> 1
                            m[7].toInt() != format || !okLen -> 1
                            else -> 0
                        }
                        if (rc == 0) { open = obj; openLen = len; openCrc = EditorCodec.readU35(m, 13) }
                        putReply(0, obj, rc)
                    }
                    1 -> {
                        if (linkLostOnDataOfObj == obj) throw LinkLost()
                        val off = EditorCodec.readU35(m, 7).toInt()
                        val data = EditorCodec.unpack7(m, 12, m.size - 1)
                        val rc = when { open != obj -> 5; data == null || off != buf.size() || data.isEmpty() || data.size > 256 -> 1; else -> 0 }
                        if (rc == 0) { buf.write(data!!); pieceSizes += data.size }
                        putReply(1, obj, rc)
                    }
                    2 -> {
                        if (open != obj) { putReply(2, obj, 5); return }
                        val bytes = buf.toByteArray()
                        val rc = when {
                            rcCommit[obj] != null -> rcCommit[obj]!!
                            !stopped -> 3
                            bytes.size != openLen || EditorCodec.crc32(bytes) != openCrc -> 2
                            else -> 0
                        }
                        if (rc == 0) {
                            var w = bytes
                            if (obj == 0 && w.size < settingsSize) { w = w + objects[0]!!.copyOfRange(w.size, settingsSize); w[167] = 3 }
                            if (obj in corruptOnCommit) w = w.copyOf().also { it[10] = (it[10] + 1).toByte() }
                            objects[obj] = w
                            open = null
                        }
                        putReply(2, obj, rc)
                    }
                    3 -> { open = null; putReply(3, obj, 0) }
                }
            }
            override suspend fun receive(timeoutMs: Long) = out.removeFirstOrNull()
            override fun close() {}
        }
    }

    private val t0 = "2026-12-04T12:00:00Z"
    private val clock = { Instant.parse("2026-12-04T12:05:00Z") }
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private suspend fun backupOf(u: FakeGrimm, at: String = t0): BackupFile =
        (GrimmBackup.take(u, now = { at }, timeoutMs = 100) as BackupResult.Done).file
    private fun raw(o: BackupObject) = Base64.getDecoder().decode(o.data)

    /** Unit [unit] (seed 1) with a safety backup taken from it, and a file from a different unit (seed 2). */
    private class Setup(val unit: FakeGrimm, val file: BackupFile, val safety: BackupFile)
    private suspend fun setup(unit: FakeGrimm = FakeGrimm(1), source: FakeGrimm = FakeGrimm(2)): Setup {
        // the safety backup is of the unit as it is now; take it from an untouched twin so the unit's log stays clean
        val twin = FakeGrimm(1, settingsSize = unit.settingsSize)
        return Setup(unit, backupOf(source), backupOf(twin))
    }
    private fun objectWith(o: BackupObject, bytes: ByteArray) =
        o.copy(len = bytes.size, crc32 = EditorCodec.crc32(bytes), sha256 = sha256Hex(bytes), data = b64(bytes))
    private fun BackupFile.replace(id: Int, bytes: ByteArray) = copy(objects = objects.map { if (it.id == id) objectWith(it, bytes) else it })

    private suspend fun run(s: Setup, safety: BackupFile = s.safety, file: BackupFile = s.file, progress: (Float, String) -> Unit = { _, _ -> }) =
        GrimmRestore.restoreAt(s.unit, file, safety, progress, now = clock, timeoutMs = 100, commitTimeoutMs = 100)

    private fun assertNothingWritten(u: FakeGrimm, before: Map<Int, ByteArray>) {
        assertTrue(u.putCommands.none { it == 0 || it == 1 || it == 2 }, "PUT sent: ${u.puts.take(5)}")
        before.forEach { (k, v) -> assertContentEquals(v, u.objects[k], "object $k changed") }
    }
    private fun snapshot(u: FakeGrimm) = u.objects.mapValues { it.value.copyOf() }

    @Test fun happyPathMakesTheUnitEqualTheFileAndLeavesSamplesAlone() = runTest {
        val s = setup(); val samples = s.unit.objects[5]!!.copyOf()
        val progress = ArrayList<Pair<Float, String>>()
        val r = run(s) { f, n -> progress += f to n }
        assertIs<RestoreResult.Done>(r)
        assertEquals(69, r.written); assertEquals(1, r.skipped)
        assertTrue("Sample" in r.summary && "not touched" in r.summary)
        for (o in s.file.objects) assertContentEquals(raw(o), s.unit.objects[o.id], "object ${o.id}")
        assertContentEquals(samples, s.unit.objects[5])
        // order 0, 1..4, 16..79, each BEGIN .. COMMIT; DATA pieces are in order and at most 256 bytes
        val begins = s.unit.puts.filter { it.first == 0 }.map { it.second }
        assertEquals(listOf(0, 1, 2, 3, 4) + (16..79).toList(), begins)
        assertEquals(69, s.unit.puts.count { it.first == 2 })
        assertTrue(s.unit.pieceSizes.all { it in 1..256 }); assertEquals(256, s.unit.pieceSizes.max())
        assertEquals(2532 / 256 + 1, s.unit.puts.count { it.first == 1 && it.second == 1 })
        // progress is 0..1, increasing, names the object
        assertEquals("Writing settings", progress.first().second); assertEquals(0f, progress.first().first)
        assertTrue(progress.map { it.first }.zipWithNext().all { (a, b) -> a <= b }); assertEquals(1f, progress.last().first)
        assertTrue(progress.any { it.second == "Writing slot B" } && progress.any { it.second == "Writing sound 64" })
    }

    @Test fun onlyAllowedObjectsAndCommandsAreEverSent() = runTest {
        val s = setup(); run(s)
        val allowed = (setOf(0) + (1..4) + (16..79))
        assertTrue(s.unit.puts.all { it.second in allowed }, "PUT to ${s.unit.puts.map { it.second }.toSet() - allowed}")
        assertTrue(s.unit.puts.all { it.first in 0..3 })
        val cmds = s.unit.sent.filter { it[1] == 0x7D.toByte() }.map { it[4].toInt() }.toSet()
        assertTrue(cmds.all { it in setOf(20, 21, 22) }, "sent $cmds")           // no 11..14, 16 (samples), 23 (TRACK), 15 (sample info)
        assertTrue(cmds.none { it in setOf(11, 12, 13, 14, 16, 23) })
    }

    @Test fun refusesWithoutEverSendingAPut() = runTest {
        val cases = mapOf<String, suspend (Setup) -> RestoreResult>(
            "wrong family" to { s -> run(s, file = s.file.copy(family = "sloop")) },
            "tampered file" to { s -> run(s, file = s.file.copy(objects = s.file.objects.map { if (it.id == 20) it.copy(data = b64(ByteArray(64))) else it })) },
            "tampered crc field" to { s -> run(s, file = s.file.copy(objects = s.file.objects.map { if (it.id == 3) it.copy(crc32 = it.crc32 xor 1) else it })) },
            "stale safety" to { s -> run(s, safety = backupOf(FakeGrimm(1), "2026-12-04T11:40:00Z")) },
            "safety from the future" to { s -> run(s, safety = backupOf(FakeGrimm(1), "2026-12-04T13:00:00Z")) },
            "safety undated" to { s -> run(s, safety = s.safety.copy(created = "yesterday")) },
            "safety other family" to { s -> run(s, safety = s.safety.copy(family = "jiant")) },
            "safety tampered" to { s -> run(s, safety = s.safety.copy(objects = s.safety.objects.map { if (it.id == 1) it.copy(data = b64(ByteArray(2532))) else it })) },
            "format mismatch" to { s -> run(s, file = s.file.copy(objectFormat = 2)) },
            "no objects" to { s -> run(s, file = s.file.copy(objects = emptyList())) },
            "duplicate object" to { s -> run(s, file = s.file.copy(objects = s.file.objects + s.file.objects.first { it.id == 2 })) },
            "wrong slot length" to { s -> run(s, file = s.file.replace(1, ByteArray(2000) { 1 })) },
            "wrong sound length" to { s -> run(s, file = s.file.replace(30, ByteArray(60) { 1 })) },
            "settings too short" to { s -> run(s, file = s.file.replace(0, ByteArray(100) { 1 })) },
        )
        for ((name, case) in cases) {
            val s = setup(); val before = snapshot(s.unit)
            val r = case(s)
            assertIs<RestoreResult.Refused>(r, name)
            assertNothingWritten(s.unit, before)
        }
    }

    @Test fun refusesAUnitThatIsNotGrimm() = runTest {
        for (id in listOf("FM-1_900", "FM-1_015")) {
            val s = setup(FakeGrimm(1, identity = id)); val before = snapshot(s.unit)
            assertIs<RestoreResult.Refused>(run(s)); assertNothingWritten(s.unit, before)
            if (id == "FM-1_015") assertTrue(s.unit.sent.none { it[1] == 0x7D.toByte() }, "no editor message to another firmware")
        }
    }

    @Test fun refusesAUnitWithAnotherFormatOrLayout() = runTest {
        val s = setup(FakeGrimm(1, format = 2)); val before = snapshot(s.unit)
        assertIs<RestoreResult.Refused>(run(s)); assertNothingWritten(s.unit, before)
    }

    @Test fun settingsLongerThanTheUnitHoldsAreRefusedAndShorterOnesAreUpgraded() = runTest {
        // a 170-byte settings file onto a unit that holds 168: the unit would refuse it at BEGIN, so Conduit never asks
        val old = setup(FakeGrimm(1, settingsSize = 168)); val before = snapshot(old.unit)
        assertIs<RestoreResult.Refused>(run(old)); assertNothingWritten(old.unit, before)

        // a 168-byte settings file onto a unit that holds 170 is accepted; the unit rewrites the version byte
        for (len in listOf(168, 169)) {
            val s = setup(); val short = raw(s.file.objects.first { it.id == 0 }).copyOf(len)
            val file = s.file.replace(0, short)
            assertIs<RestoreResult.Done>(run(s, file = file), "len $len")
            val now = s.unit.objects[0]!!
            assertEquals(170, now.size)
            assertContentEquals(short.copyOf(167), now.copyOf(167))
            for (o in file.objects.filter { it.id != 0 }) assertContentEquals(raw(o), s.unit.objects[o.id])
        }
    }

    @Test fun aSettingsReadBackThatDiffersInAnyOtherByteFails() {
        val w = ByteArray(168) { it.toByte() }
        val ok = w.copyOf(170).also { it[167] = 3 }
        assertTrue(GrimmRestore.matches(0, w, ok, 170))
        assertFalse(GrimmRestore.matches(0, w, ok.copyOf().also { it[5] = 99 }, 170))
        assertFalse(GrimmRestore.matches(0, w, ok.copyOf(169), 170))
        val full = ByteArray(170) { it.toByte() }
        assertTrue(GrimmRestore.matches(0, full, full.copyOf(), 170))
        assertFalse(GrimmRestore.matches(0, full, full.copyOf().also { it[167] = 9 }, 170), "same size is strict, version byte included")
        assertFalse(GrimmRestore.matches(1, w, w.copyOf().also { it[167] = 9 }, 170))
    }

    @Test fun notStoppedAtTheFirstBeginIsRefusedWithNothingWritten() = runTest {
        val s = setup(FakeGrimm(1, stopped = false)); val before = snapshot(s.unit)
        val r = run(s)
        assertIs<RestoreResult.Refused>(r); assertTrue("Stop the sequencer" in r.message)
        assertContentEquals(before[0], s.unit.objects[0]); before.forEach { (k, v) -> assertContentEquals(v, s.unit.objects[k]) }
        assertEquals(listOf(0 to 0, 3 to 0), s.unit.puts, "BEGIN then ABORT, nothing else")
    }

    @Test fun rc3AtTheFirstCommitIsRefusedAbortedAndNotRetried() = runTest {
        val s = setup(FakeGrimm(1, rcCommit = mapOf(0 to 3))); val before = snapshot(s.unit)
        val r = run(s)
        assertIs<RestoreResult.Refused>(r); assertTrue("Stop the sequencer" in r.message)
        before.forEach { (k, v) -> assertContentEquals(v, s.unit.objects[k]) }
        assertEquals(1, s.unit.puts.count { it.first == 2 }, "COMMIT sent once, never re-sent automatically")
        assertEquals(3 to 0, s.unit.puts.last())
    }

    @Test fun rc3AfterSomethingWasWrittenIsAPartialFailure() = runTest {
        val s = setup(FakeGrimm(1, rcBegin = mapOf(2 to 3)))
        val r = run(s)
        assertIs<RestoreResult.Failed>(r); assertTrue(r.partial); assertTrue("Stop the sequencer" in r.message)
        assertContentEquals(raw(s.file.objects[1]), s.unit.objects[1])
    }

    @Test fun rc2AtObjectThreeAbortsAndStopsWithEarlierObjectsWritten() = runTest {
        val s = setup(FakeGrimm(1, rcCommit = mapOf(3 to 2))); val before = snapshot(s.unit)
        val r = run(s)
        assertIs<RestoreResult.Failed>(r); assertTrue(r.partial)
        for (id in 0..2) assertContentEquals(raw(s.file.objects.first { it.id == id }), s.unit.objects[id], "object $id")
        assertContentEquals(before[3], s.unit.objects[3]); assertContentEquals(before[4], s.unit.objects[4])
        assertEquals(3 to 3, s.unit.puts.last(), "ABORT for object 3 is the last PUT")
        assertTrue(s.unit.puts.none { it.second == 4 || it.second >= 16 }, "stopped at once")
    }

    @Test fun anErrorBeforeAnythingWasWrittenIsNotPartial() = runTest {
        for (rc in listOf(1, 2, 4, 5)) {
            val s = setup(FakeGrimm(1, rcBegin = mapOf(0 to rc)))
            val r = run(s)
            assertIs<RestoreResult.Failed>(r, "rc $rc"); assertFalse(r.partial)
            assertEquals(listOf(0 to 0, 3 to 0), s.unit.puts)
        }
    }

    @Test fun aFactoryOrReadOnlyObjectRefusedAtBeginStops() = runTest {
        val s = setup(FakeGrimm(1, readonly = setOf(20)))
        val r = run(s)
        assertIs<RestoreResult.Failed>(r); assertTrue(r.partial)
        assertTrue(s.unit.puts.none { it.second > 20 })
    }

    @Test fun aReadBackMismatchStopsTheRestore() = runTest {
        val s = setup(FakeGrimm(1, corruptOnCommit = setOf(2)))
        val r = run(s)
        assertIs<RestoreResult.Failed>(r); assertTrue(r.partial)
        assertTrue(s.unit.puts.none { it.second == 3 }, "nothing after the bad object")
    }

    @Test fun aReadBackMismatchOnTheFirstObjectIsStillPartial() = runTest {
        val r = run(setup(FakeGrimm(1, corruptOnCommit = setOf(0))))
        assertIs<RestoreResult.Failed>(r); assertTrue(r.partial, "the object was replaced")
    }

    @Test fun aDroppedUsbCableMidWriteFailsWithoutRetrying() = runTest {
        val s = setup(FakeGrimm(1, linkLostOnDataOfObj = 2))
        val r = run(s)
        assertIs<RestoreResult.Failed>(r); assertTrue(r.partial)
        assertContentEquals(raw(s.file.objects.first { it.id == 1 }), s.unit.objects[1])
        assertEquals(1, s.unit.puts.count { it == (1 to 2) }.coerceAtLeast(1), "one DATA attempt")
        assertTrue(s.unit.puts.none { it.second == 3 })
        // dropped before anything was committed: not partial
        val first = setup(FakeGrimm(1, linkLostOnDataOfObj = 0))
        val r0 = run(first)
        assertIs<RestoreResult.Failed>(r0); assertFalse(r0.partial)
    }
}
