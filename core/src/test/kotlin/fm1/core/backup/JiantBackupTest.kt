package fm1.core.backup

import fm1.core.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class JiantBackupTest {
    /** A simulated JIANT unit that answers INFO, LIST and GET and records every message it was sent. */
    private class FakeJiant(
        val songs: Int = 8, val version: String = "JIANT 0.9.1", val jiant: Boolean = true, val caps: Int = 3,
        val sloopShape: Boolean = false, val playing: Boolean = false, val playingOnGet: Boolean = false,
        val dropGet: Int = 0,                 // lose this many GET requests (the first ones)
        val corruptFirstRead: Int? = null,    // object id whose first read of piece 0 returns altered bytes
        val lyingCrc: Int? = null,            // object id the LIST always advertises with a wrong CRC
        val realtimeInReplies: Boolean = false,
    ) : Transport {
        val objects = LinkedHashMap<Int, ByteArray>()
        val sent = ArrayList<ByteArray>()
        private var dropsLeft = dropGet
        private var corrupted = false
        private var listCalls = 0
        init {
            val r = java.util.Random(3)
            fun rnd(n: Int) = ByteArray(n).also { r.nextBytes(it) }
            objects[0] = rnd(3744); objects[1] = rnd(300)
            for (i in 2..5) objects[i] = rnd(3744)
            objects[6] = rnd(2000); objects[7] = ByteArray(0); objects[8] = ByteArray(0)
            objects[9] = rnd(3728); objects[10] = rnd(2352)
            for (id in 40 until 40 + songs * 4) objects[id] = if (id % 5 == 0) ByteArray(0) else rnd(if (id % 2 == 0) 3744 else 700)
        }
        private val desc = DeviceDesc("FM-1", 0x1209, 0x0001, 1)
        override suspend fun list() = listOf(desc)
        override suspend fun present(match: (DeviceDesc) -> Boolean) = desc.takeIf(match)
        override suspend fun open(timeoutMs: Long, match: (DeviceDesc) -> Boolean): SysexLink? = object : SysexLink {
            private val out = ArrayDeque<ByteArray>()
            override val desc get() = this@FakeJiant.desc
            private fun reply(cmd: Int, body: ByteArray) {
                var m = byteArrayOf(0xF0.toByte(), 0x7D, 0x46, 0x4C, cmd.toByte()) + body + byteArrayOf(0xF7.toByte())
                if (realtimeInReplies && m.size > 10) m = m.copyOfRange(0, 8) + byteArrayOf(0xF8.toByte()) + m.copyOfRange(8, m.size)
                out += m
            }
            private fun str(s: String) = s.toByteArray() + byteArrayOf(0)
            private fun info(): ByteArray {
                var b = str(version) + byteArrayOf(2, 90, 40, 16, 3) + str("A") + str("B") + byteArrayOf(6)
                if (sloopShape) return b + byteArrayOf(12)                 // SLOOP: one protocol byte after NTRK
                b += byteArrayOf(16)                                        // CHAIN_ROWS
                b += byteArrayOf(0x55, 1, 7, 0x4D, 1, 100, 1, 0x42, 1, caps.toByte(), 0x46, 1, 5, 0, 0x53, 1, 3)
                b += byteArrayOf(0x50, 1, 3, 0x4E, 1, 18, 0x52, 1, 4, 0x4C, 1, 1, 0x56, 1, 50)
                if (jiant) b += byteArrayOf(0x4A, 1, 1)
                b += byteArrayOf(0x4F, 1, 7, 0x45, 2, 64, 12, 0x43, 2, 1, 0, 0x59, 1, 63)
                return b
            }
            override suspend fun send(message: ByteArray) {
                sent += message
                if (message[1] != 0x7D.toByte() || message.size < 6) return   // not an editor frame: nothing answers
                when (message[4].toInt()) {
                    1 -> reply(1, info())
                    65 -> {
                        listCalls++
                        if (playing) { reply(65, byteArrayOf(1, 3, 0)); return }
                        val b = java.io.ByteArrayOutputStream()
                        b.write(1); b.write(0); b.write(objects.size)
                        for ((id, o) in objects) {
                            b.write(id); b.write(EditorCodec.u35(o.size.toLong()))
                            b.write(EditorCodec.u35(if (id == lyingCrc) EditorCodec.crc32(o) xor 1 else EditorCodec.crc32(o)))
                        }
                        reply(65, b.toByteArray())
                    }
                    66 -> {
                        if (dropsLeft > 0) { dropsLeft--; return }
                        val id = message[5].toInt(); val off = EditorCodec.readU35(message, 6).toInt(); val n = EditorCodec.readU14(message, 11)
                        val o = objects[id]
                        val head = byteArrayOf(id.toByte())
                        if (playingOnGet) { reply(66, head + byteArrayOf(3) + EditorCodec.u35(off.toLong()) + byteArrayOf(0, 0)); return }
                        if (o == null || off + n > o.size) { reply(66, head + byteArrayOf(1) + EditorCodec.u35(off.toLong()) + byteArrayOf(0, 0)); return }
                        var bytes = o.copyOfRange(off, off + n)
                        if (id == corruptFirstRead && off == 0 && !corrupted) { corrupted = true; bytes = bytes.copyOf().also { it[0] = (it[0] + 1).toByte() } }
                        reply(66, head + byteArrayOf(0) + EditorCodec.u35(off.toLong()) + EditorCodec.u14(n) + EditorCodec.pack7(bytes))
                    }
                    // anything else would be a write or an unknown command: the unit stays silent, the test sees it in [sent]
                }
            }
            override suspend fun receive(timeoutMs: Long) = out.removeFirstOrNull()
            override fun close() {}
        }

        fun cmds() = sent.filter { it[1] == 0x7D.toByte() }.map { it[4].toInt() }
    }

    private fun decoded(o: BackupObject) = java.util.Base64.getDecoder().decode(o.data)

    @Test fun fullBackupMatchesTheUnitAndOnlyEverReads() = runTest {
        val u = FakeJiant()
        val r = JiantBackup.take(u, timeoutMs = 100)
        assertIs<BackupResult.Done>(r)
        val f = r.file
        assertEquals("jiant", f.family); assertEquals("JIANT 0.9.1", f.firmware); assertEquals(100, f.protocol)
        assertEquals(u.objects.keys.toList(), f.objects.map { it.id })
        f.objects.forEach { assertContentEquals(u.objects[it.id], decoded(it), it.name) }
        assertTrue(f.verify())
        assertEquals(f, BackupFile.fromJson(f.toJson()))
        assertTrue(f.notes.any { "calibration" in it }, "settings flagged as carrying calibration")
        assertTrue(f.notes.any { "protocol tag 1.0" in it })
        assertFalse(f.objects.first { it.id == 8 }.restorable)
        assertTrue(f.objects.first { it.id == 2 }.restorable)
    }

    @Test fun onlyInfoListAndGetAreEverSent() = runTest {
        val u = FakeJiant()
        assertIs<BackupResult.Done>(JiantBackup.take(u, timeoutMs = 100))
        assertTrue(u.sent.all { it.size >= 6 && it[0] == 0xF0.toByte() && it[1] == 0x7D.toByte() && it[2] == 0x46.toByte() && it[3] == 0x4C.toByte() && it.last() == 0xF7.toByte() })
        val cmds = u.cmds().toSet()
        assertTrue(cmds.all { it in setOf(1, 65, 66) }, "sent $cmds")      // never 67 (PUT) or 34..38 (preferences)
        assertEquals(1, u.cmds().first(), "INFO is the first thing sent")
        assertTrue(JiantEditor.ALLOWED == setOf(1, 65, 66))
    }

    @Test fun eachPieceIsAtMost256BytesAndOneRequestAtATime() = runTest {
        val u = FakeJiant()
        JiantBackup.take(u, timeoutMs = 100)
        val gets = u.sent.filter { it[4].toInt() == 66 }
        assertTrue(gets.all { EditorCodec.readU14(it, 11) in 1..256 })
        assertTrue(gets.any { EditorCodec.readU14(it, 11) == 256 })
    }

    @Test fun eightSongListHas43ObjectsAndSixSongListHas35() = runTest {
        val r8 = JiantBackup.take(FakeJiant(songs = 8), timeoutMs = 100)
        assertIs<BackupResult.Done>(r8)
        assertEquals(43, r8.file.objects.size); assertTrue(r8.file.notes.any { it.startsWith("8 songs") })
        assertEquals((0..10).toList() + (40..71), r8.file.objects.map { it.id })
        val r6 = JiantBackup.take(FakeJiant(songs = 6), timeoutMs = 100)
        assertIs<BackupResult.Done>(r6)
        assertEquals(35, r6.file.objects.size); assertTrue(r6.file.notes.any { it.startsWith("6 songs") })
        assertEquals((0..10).toList() + (40..63), r6.file.objects.map { it.id })
        assertTrue(r6.file.verify())
    }

    @Test fun aLostRequestIsAskedAgain() = runTest {
        val r = JiantBackup.take(FakeJiant(dropGet = 2), timeoutMs = 60)
        assertIs<BackupResult.Done>(r); assertTrue(r.retries >= 2); assertTrue(r.file.verify())
    }

    @Test fun realtimeBytesInsideAReplyAreIgnored() = runTest {
        assertIs<BackupResult.Done>(JiantBackup.take(FakeJiant(realtimeInReplies = true), timeoutMs = 100))
    }

    @Test fun anObjectThatChangedSinceTheListIsReadAgainFromTheList() = runTest {
        val r = JiantBackup.take(FakeJiant(corruptFirstRead = 3), timeoutMs = 100)
        assertIs<BackupResult.Done>(r); assertTrue(r.retries >= 1); assertTrue(r.file.verify())
    }

    @Test fun aCrcThatNeverMatchesTheListFailsTheBackup() = runTest {
        val u = FakeJiant(lyingCrc = 4)
        val r = JiantBackup.take(u, timeoutMs = 100)
        assertIs<BackupResult.Failed>(r)
        assertTrue(u.cmds().count { it == 65 } >= 3, "restarted from LIST before giving up")
    }

    @Test fun playbackRunningIsAClearMessage() = runTest {
        val a = JiantBackup.take(FakeJiant(playing = true), timeoutMs = 60)
        assertIs<BackupResult.Failed>(a); assertTrue("STOP" in a.message && "Playback" in a.message, a.message)
        val b = JiantBackup.take(FakeJiant(playingOnGet = true), timeoutMs = 60)
        assertIs<BackupResult.Failed>(b); assertTrue("STOP" in b.message, b.message)
    }

    @Test fun anotherFirmwareIsRefusedAfterOnlyInfo() = runTest {
        for (u in listOf(FakeJiant(sloopShape = true, version = "FELUCCA 2.8.5"), FakeJiant(jiant = false, version = "FELUCCA v1.2"),
                FakeJiant(jiant = false), FakeJiant(caps = 2))) {
            val r = JiantBackup.take(u, timeoutMs = 50)
            assertIs<BackupResult.Refused>(r, u.version)
            assertEquals(listOf(1), u.cmds().distinct(), "only INFO may have been sent")
        }
    }

    @Test fun infoParserWalksTagsByLengthAndStopsAtAnUnknownOne() {
        val body = "JIANT 1.0\u0000".toByteArray() + byteArrayOf(1, 90, 40, 16, 3) + "A\u0000".toByteArray() + byteArrayOf(6, 16) +
            byteArrayOf(0x4D, 1, 100, 1, 0x42, 1, 3, 0x4A, 1, 1, 0x70, 1, 9)
        val i = JiantInfo.parse(body)!!
        assertEquals(3, i.backupCaps); assertTrue(i.isJiantMarker); assertEquals(0x70, i.unknownTag); assertNull(i.protocolTag)
        assertNull(JiantInfo.parse(byteArrayOf(1, 2, 3)))
    }

    @Test fun theClientRefusesToBuildAWriteFrame() = runTest {
        val link = FakeJiant().open(1) { true }!!
        val ed = JiantEditor(link, 10)
        val frame = JiantEditor::class.java.getDeclaredMethod("frame", Int::class.java, ByteArray::class.java).apply { isAccessible = true }
        for (cmd in listOf(34, 35, 36, 37, 38, 67)) {
            val e = assertFailsWith<java.lang.reflect.InvocationTargetException> { frame.invoke(ed, cmd, ByteArray(0)) }
            assertIs<IllegalArgumentException>(e.cause)
        }
    }
}
