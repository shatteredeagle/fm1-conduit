package fm1.core.backup

import fm1.core.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class SloopBackupTest {
    /**
     * A simulated unit on the "FL" editor head. As SLOOP it answers INFO, BK_LIST and BK_GET; as JIANT it answers INFO
     * with JIANT's layout and treats 34..36 as settings commands (it records them, and a test fails if one arrives).
     * Every message the unit is sent is recorded.
     */
    private class FakeUnit(
        val jiant: Boolean = false, val version: String = "FELUCCA 2.8.5", val protocol: Int = 12, val dropFirst: Boolean = false,
        val flaky: Set<Int> = emptySet(), val alwaysChanging: Set<Int> = emptySet(), val badListCrc: Set<Int> = emptySet(),
        val silent: Boolean = false, val infoTail: ByteArray? = null,
    ) : Transport {
        val objects = LinkedHashMap<Int, ByteArray>()
        val sent = ArrayList<ByteArray>()
        private val gets = HashMap<Int, Int>()
        private var dropped = false
        init {
            val r = java.util.Random(5)
            fun rnd(n: Int) = ByteArray(n).also { r.nextBytes(it) }
            objects[0] = rnd(3816); objects[1] = rnd(400); objects[2] = rnd(3816); objects[3] = ByteArray(0)
            objects[4] = rnd(3816); objects[5] = ByteArray(0); objects[6] = rnd(1000); objects[7] = ByteArray(0)
            objects[8] = rnd(27 * 128); objects[9] = rnd(1464)
            objects[32] = rnd(512 + 700); objects[33] = ByteArray(0)
        }
        private val desc = DeviceDesc("Felucca", 0x1209, 0x0001, 1)
        override suspend fun list() = listOf(desc)
        override suspend fun present(match: (DeviceDesc) -> Boolean) = desc.takeIf(match)
        override suspend fun open(timeoutMs: Long, match: (DeviceDesc) -> Boolean): SysexLink? = object : SysexLink {
            private val out = ArrayDeque<ByteArray>()
            override val desc get() = this@FakeUnit.desc
            private fun reply(cmd: Int, vararg parts: ByteArray) {
                out += byteArrayOf(0xF0.toByte(), 0x7D, 0x46, 0x4C, cmd.toByte()) + parts.fold(ByteArray(0)) { a, b -> a + b } + byteArrayOf(0xF7.toByte())
            }
            override suspend fun send(message: ByteArray) {
                sent += message
                if (silent || message[1] != 0x7D.toByte()) return
                if (dropFirst && !dropped) { dropped = true; return }
                when (message[4].toInt()) {
                    1 -> {
                        val names = (0 until 11).map { "E$it".toByteArray() + 0 }.fold(ByteArray(0)) { a, b -> a + b }
                        val head = (version.toByteArray() + 0) + byteArrayOf(11, 71, 45, 16, 63) + names + byteArrayOf(4)
                        val tail = infoTail ?: if (jiant) byteArrayOf(16, 0x55, 1, 3, 0x42, 1, 3, 0x4A, 1, 1) else byteArrayOf(protocol.toByte())
                        reply(1, head, tail)
                    }
                    34 -> {
                        if (jiant) return
                        reply(34, byteArrayOf(0, objects.size.toByte()) + objects.entries.fold(ByteArray(0)) { a, (id, d) ->
                            val crc = EditorCodec.crc32(d) xor (if (id in badListCrc) 1L else 0L)
                            a + byteArrayOf(id.toByte()) + EditorCodec.u35(d.size.toLong()) + EditorCodec.u35(crc)
                        })
                    }
                    35 -> {
                        if (jiant) return
                        val id = message[5].toInt(); val off = EditorCodec.readU35(message, 6).toInt(); val n = EditorCodec.readU14(message, 11)
                        val o = objects[id]
                        if (o == null || n < 1 || off + n > o.size) { reply(35, byteArrayOf(id.toByte(), 1), EditorCodec.u35(off.toLong()), byteArrayOf(0, 0)); return }
                        val c = gets.merge(id, 1, Int::plus)!!
                        var bytes = o.copyOfRange(off, off + n)
                        if ((id in flaky && c == 1 && off == 0) || (id in alwaysChanging && off == 0)) bytes = bytes.copyOf().also { it[0] = (it[0] + c).toByte() }
                        reply(35, byteArrayOf(id.toByte(), 0), EditorCodec.u35(off.toLong()), EditorCodec.u14(n), EditorCodec.pack7(bytes))
                    }
                }
            }
            override suspend fun receive(timeoutMs: Long) = out.removeFirstOrNull()
            override fun close() {}
        }
        fun editorCmds() = sent.filter { it[1] == 0x7D.toByte() }.map { it[4].toInt() }
    }

    private fun b64(s: String) = java.util.Base64.getDecoder().decode(s)

    @Test fun fullBackupMatchesTheUnitAndOnlyEverReads() = runTest {
        val u = FakeUnit()
        val ticks = ArrayList<Float>()
        val r = SloopBackup.take(u, onProgress = { f, _ -> ticks += f }, timeoutMs = 100)
        assertIs<BackupResult.Done>(r)
        val f = r.file
        assertEquals("sloop", f.family); assertEquals("FELUCCA 2.8.5", f.firmware); assertEquals(12, f.protocol)
        assertEquals(10, f.objects.size); assertEquals(2, f.samples.size)
        assertTrue(f.verify())
        (f.objects + f.samples).forEach { assertContentEquals(u.objects[it.id], b64(it.data), it.name) }
        assertEquals(0, f.objects.first { it.id == 3 }.len)
        assertEquals(1f, ticks.last())
        assertEquals(f, BackupFile.fromJson(f.toJson()))
        // only INFO, BK_LIST and BK_GET were ever sent: no BK_PUT (36), no SMP_BEGIN/WRITE/END/ERASE (11..14), no SMP_INFO (15)
        val cmds = u.editorCmds()
        assertEquals(setOf(1, 34, 35), cmds.toSet())
        assertEquals(1, cmds.first(), "INFO must come first"); assertEquals(1, cmds.count { it == 1 })
        assertTrue(cmds.none { it == 36 || it in 11..14 })
        assertTrue(u.sent.all { it[1] == 0x7D.toByte() && it[2] == 0x46.toByte() && it[3] == 0x4C.toByte() }, "no base-frame traffic")
    }

    @Test fun aLostFirstRequestIsAskedAgain() = runTest {
        val r = SloopBackup.take(FakeUnit(dropFirst = true), timeoutMs = 60)
        assertIs<BackupResult.Done>(r); assertTrue(r.retries >= 1)
    }

    @Test fun anObjectThatChangedBetweenTwoReadsIsReadAgainFromAFreshList() = runTest {
        val u = FakeUnit(flaky = setOf(2, 32))
        val r = SloopBackup.take(u, timeoutMs = 100)
        assertIs<BackupResult.Done>(r); assertTrue(r.file.verify())
        assertTrue(u.editorCmds().count { it == 34 } >= 2)
        assertContentEquals(u.objects[2], b64(r.file.objects.first { it.id == 2 }.data))
    }

    @Test fun anObjectThatNeverSettlesFailsTheBackup() = runTest {
        assertIs<BackupResult.Failed>(SloopBackup.take(FakeUnit(alwaysChanging = setOf(4)), timeoutMs = 100))
    }

    @Test fun anObjectThatDoesNotMatchTheListedCrcFailsTheBackup() = runTest {
        assertIs<BackupResult.Failed>(SloopBackup.take(FakeUnit(badListCrc = setOf(1)), timeoutMs = 100))
    }

    @Test fun jiantGetsNothingButInfo() = runTest {
        val u = FakeUnit(jiant = true, version = "JIANT 1.0.3")
        val r = SloopBackup.take(u, timeoutMs = 60)
        assertIs<BackupResult.Refused>(r)
        assertEquals(listOf(1), u.editorCmds())
    }

    @Test fun oldFeluccaLookingJiantStillGetsNothingButInfo() = runTest {
        // before 0.7.0 JIANT said "FELUCCA ..."; its INFO ends with CHAIN_ROWS and a run of tags
        val u = FakeUnit(jiant = true, version = "FELUCCA v10.6")
        assertIs<BackupResult.Refused>(SloopBackup.take(u, timeoutMs = 60))
        assertEquals(listOf(1), u.editorCmds())
    }

    @Test fun refusesUnknownOrOldIdentities() = runTest {
        for (u in listOf(FakeUnit(version = "HORTATOR 1.2"), FakeUnit(protocol = 5), FakeUnit(protocol = 99), FakeUnit(infoTail = ByteArray(0)))) {
            assertIs<BackupResult.Refused>(SloopBackup.take(u, timeoutMs = 50))
            assertEquals(listOf(1), u.editorCmds())
        }
    }

    @Test fun aUnitThatDoesNotAnswerInfoIsRefusedAfterOnlyInfoRequests() = runTest {
        val u = FakeUnit(silent = true)
        assertIs<BackupResult.Refused>(SloopBackup.take(u, timeoutMs = 30))
        assertTrue(u.editorCmds().all { it == 1 })
    }

    @Test fun otherHeadsReceiveNoEditorMessage() = runTest {
        // GR!MM-style identity does not matter: SLOOP's INFO is the only thing ever sent first, and it is a read
        val u = FakeUnit(version = "GRIMM 3.0")
        assertIs<BackupResult.Refused>(SloopBackup.take(u, timeoutMs = 30))
        assertEquals(listOf(1), u.editorCmds())
    }
}
