package fm1.core.backup

import fm1.core.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class GrimmBackupTest {
    /** A simulated GR!MM unit that answers the editor protocol and records every message it was sent. */
    private class FakeGrimm(val identity: String = "FM-1_966", val slotSize: Int = 2532, val dropFirst: Boolean = false,
                            val flaky: Set<Int> = emptySet(), val alwaysChanging: Set<Int> = emptySet()) : Transport {
        val objects = HashMap<Int, ByteArray>()
        val sent = ArrayList<ByteArray>()
        private var gets = HashMap<Int, Int>()
        private var dropped = false
        init {
            val r = java.util.Random(1)
            fun rnd(n: Int) = ByteArray(n).also { r.nextBytes(it) }
            objects[0] = rnd(170)
            for (s in 1..4) objects[s] = rnd(slotSize)
            for (k in 0 until 64) objects[16 + k] = rnd(64)
            val sample = rnd(480) + ByteArray(32) { 0xFF.toByte() }
            val len = 700
            sample[16] = (len and 0xFF).toByte(); sample[17] = (len shr 8).toByte(); sample[18] = 0; sample[19] = 0
            objects[5] = sample + rnd(len)
        }
        private val desc = DeviceDesc("FM-1", 0x1209, 0x0001, 1)
        override suspend fun list() = listOf(desc)
        override suspend fun present(match: (DeviceDesc) -> Boolean) = desc.takeIf(match)
        override suspend fun open(timeoutMs: Long, match: (DeviceDesc) -> Boolean): SysexLink? = object : SysexLink {
            private val out = ArrayDeque<ByteArray>()
            override val desc get() = this@FakeGrimm.desc
            private fun reply(cmd: Int, vararg parts: ByteArray) { out += byteArrayOf(0xF0.toByte(), 0x7D, 0x47, 0x52, cmd.toByte()) + parts.fold(ByteArray(0)) { a, b -> a + b } + byteArrayOf(0xF7.toByte()) }
            override suspend fun send(message: ByteArray) {
                sent += message
                if (message[1] != 0x7D.toByte()) {            // base frame: identity request
                    val f = Frame.decode(message)
                    if (f.cmd == Cmd.IDENTITY) out += Frame(Cmd.IDENTITY, identity.toByteArray().copyOf(27)).encode()
                    return
                }
                if (dropFirst && !dropped) { dropped = true; return }
                when (message[4].toInt()) {
                    20 -> reply(20, byteArrayOf(2, 1) + "3.0".toByteArray() + byteArrayOf(0, 64, 64, 40) + EditorCodec.u35(slotSize.toLong()) + EditorCodec.u35(170) + byteArrayOf(4, 1))
                    15 -> reply(15, byteArrayOf(4) + (0 until 4).map { k -> byteArrayOf((if (k == 0) 1 else 0).toByte()) + "S${k}".toByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0, 0) }.fold(ByteArray(0)) { a, b -> a + b } + byteArrayOf(60, 60, 60, 60))
                    21 -> {
                        val obj = message[5].toInt(); val off = EditorCodec.readU35(message, 6).toInt(); val n = EditorCodec.readU14(message, 11)
                        val o = objects[obj]
                        if (o == null || off + n > o.size) { reply(21, byteArrayOf(obj.toByte(), 1), EditorCodec.u35(off.toLong()), EditorCodec.u14(n)); return }
                        val c = gets.merge(obj, 1, Int::plus)!!
                        var bytes = o.copyOfRange(off, off + n)
                        if ((obj in flaky && c == 1 && off == 0) || (obj in alwaysChanging && off == 0)) bytes = bytes.copyOf().also { it[0] = (it[0] + c).toByte() }
                        reply(21, byteArrayOf(obj.toByte(), 0), EditorCodec.u35(off.toLong()), EditorCodec.u14(n), EditorCodec.pack7(bytes))
                    }
                }
            }
            override suspend fun receive(timeoutMs: Long) = out.removeFirstOrNull()
            override fun close() {}
        }
    }

    @Test fun codecRoundTrips() {
        val r = java.util.Random(7)
        for (n in listOf(0, 1, 6, 7, 8, 13, 14, 255, 256)) {
            val d = ByteArray(n).also { r.nextBytes(it) }
            val p = EditorCodec.pack7(d)
            assertTrue(p.all { it >= 0 }, "7-bit only")
            assertContentEquals(d, EditorCodec.unpack7(p), "n=$n")
        }
        assertEquals(2532L, EditorCodec.readU35(EditorCodec.u35(2532), 0)); assertEquals(0xFFFFFFFFL, EditorCodec.readU35(EditorCodec.u35(0xFFFFFFFFL), 0))
        assertEquals(256, EditorCodec.readU14(EditorCodec.u14(256), 0))
        assertEquals(0xCBF43926L, EditorCodec.crc32("123456789".toByteArray()))          // the standard CRC-32 check value
    }

    @Test fun fullBackupMatchesTheUnitAndOnlyEverReads() = runTest {
        val u = FakeGrimm()
        val r = GrimmBackup.take(u, timeoutMs = 100)
        assertIs<BackupResult.Done>(r)
        val f = r.file
        assertEquals("grimm", f.family); assertEquals("3.0", f.firmware); assertEquals(1 + 4 + 64, f.objects.size); assertEquals(1, f.samples.size)
        assertTrue(f.verify())
        f.objects.forEach { assertContentEquals(u.objects[it.id], java.util.Base64.getDecoder().decode(it.data), it.name) }
        assertContentEquals(u.objects[5], java.util.Base64.getDecoder().decode(f.samples[0].data))
        // nothing but identity, INFO, GET and sample INFO was ever sent: no PUT (22), no sample writes (11..14, 16)
        val cmds = u.sent.filter { it[1] == 0x7D.toByte() }.map { it[4].toInt() }.toSet()
        assertTrue(cmds.all { it in setOf(20, 21, 15) }, "sent $cmds")
        assertEquals(f, BackupFile.fromJson(f.toJson()))
    }

    @Test fun aLostRequestIsAskedAgain() = runTest {
        val r = GrimmBackup.take(FakeGrimm(dropFirst = true), timeoutMs = 60)
        assertIs<BackupResult.Done>(r); assertTrue(r.retries >= 1)
    }

    @Test fun anObjectThatChangedBetweenTwoReadsIsReadAgain() = runTest {
        val r = GrimmBackup.take(FakeGrimm(flaky = setOf(1, 20)), timeoutMs = 100)
        assertIs<BackupResult.Done>(r); assertTrue(r.file.verify())
    }

    @Test fun anObjectThatNeverSettlesFailsTheBackup() = runTest {
        assertIs<BackupResult.Failed>(GrimmBackup.take(FakeGrimm(alwaysChanging = setOf(3)), timeoutMs = 100))
    }

    @Test fun refusesAnotherFirmwareAndAnUnknownLayout() = runTest {
        assertIs<BackupResult.Refused>(GrimmBackup.take(FakeGrimm(identity = "FM-1_900"), timeoutMs = 50))
        assertIs<BackupResult.Refused>(GrimmBackup.take(FakeGrimm(slotSize = 2600), timeoutMs = 50))
    }

    @Test fun anotherFirmwareGetsNoEditorMessageAtAll() = runTest {
        val u = FakeGrimm(identity = "FM-1_015")
        GrimmBackup.take(u, timeoutMs = 50)
        assertTrue(u.sent.none { it[1] == 0x7D.toByte() })
    }
}
