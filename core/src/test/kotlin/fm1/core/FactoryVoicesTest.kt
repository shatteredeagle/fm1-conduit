package fm1.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class FactoryVoicesTest {
    /** Real factory data (extracted from the official V15 package) so the pinned checksum is exercised. */
    private val data: ByteArray = javaClass.getResourceAsStream("/v15_factory_voices.bin")!!.readBytes()

    private class FakeUnit(val identity: String, val ackWrites: Boolean = true) : Transport {
        val frames = ArrayList<Frame>()
        private val desc = DeviceDesc("FM-1", 0x4C4A, 0xC755, 1)
        override suspend fun list() = listOf(desc)
        override suspend fun present(match: (DeviceDesc) -> Boolean) = desc.takeIf(match)
        override suspend fun open(timeoutMs: Long, match: (DeviceDesc) -> Boolean): SysexLink? = object : SysexLink {
            private val out = ArrayDeque<ByteArray>()
            override val desc get() = this@FakeUnit.desc
            override suspend fun send(message: ByteArray) {
                val f = Frame.decode(message); frames += f
                when (f.cmd) {
                    Cmd.IDENTITY -> out += Frame(Cmd.IDENTITY, identity.toByteArray().copyOf(27)).encode()
                    FactoryVoices.CMD_ERASE, FactoryVoices.CMD_WRITE -> if (ackWrites) out += Frame(0, byteArrayOf(0)).encode()
                }
            }
            override suspend fun receive(timeoutMs: Long) = out.removeFirstOrNull()
            override fun close() {}
        }
    }

    @Test fun shippedDataMatchesThePinnedChecksum() { assertTrue(FactoryVoices.isGenuine(data)); assertFalse(FactoryVoices.isGenuine(data.copyOf().also { it[0] = (it[0] + 1).toByte() })) }

    @Test fun writesFourBanksInOrderOnStock() = runTest {
        val u = FakeUnit("FM-1_015"); var last = 0f
        assertEquals(FactoryVoices.Result.Done, FactoryVoices.restore(u, data, ackMs = 200) { last = it })
        val cmds = u.frames.filter { it.cmd == FactoryVoices.CMD_ERASE || it.cmd == FactoryVoices.CMD_WRITE }
        assertEquals(4 + 32, cmds.size)
        assertEquals(listOf(0, 16, 32, 48), cmds.filter { it.cmd == FactoryVoices.CMD_ERASE }.map { it.body[2].toInt() })   // banks 0, 4096, 8192, 12288
        assertTrue(cmds.first().cmd == FactoryVoices.CMD_ERASE)
        val w = cmds.filter { it.cmd == FactoryVoices.CMD_WRITE }
        assertTrue(w.all { it.body.size == 520 && it.body[0] == 5.toByte() })
        // every write carries exactly the right 512 bytes at its offset
        w.forEach { f -> val off = (f.body[1].toInt() and 0xFF) or ((f.body[2].toInt() and 0xFF) shl 8); assertContentEquals(data.copyOfRange(off, off + 512), f.body.copyOfRange(8, 520)) }
        assertEquals((0 until 32).map { it * 512 }, w.map { (it.body[1].toInt() and 0xFF) or ((it.body[2].toInt() and 0xFF) shl 8) })
        assertEquals(1f, last)
    }

    @Test fun refusesAnythingButStockBeforeWriting() = runTest {
        for (id in listOf("FM-1_909", "FM-1_8000014", "ota-FM-1_015")) {
            val u = FakeUnit(id)
            assertIs<FactoryVoices.Result.Refused>(FactoryVoices.restore(u, data, ackMs = 100), id)
            assertTrue(u.frames.none { it.cmd == FactoryVoices.CMD_ERASE || it.cmd == FactoryVoices.CMD_WRITE }, id)
        }
    }

    @Test fun refusesTamperedData() = runTest {
        val u = FakeUnit("FM-1_015")
        assertIs<FactoryVoices.Result.Refused>(FactoryVoices.restore(u, data.copyOf().also { it[100] = 1 }, ackMs = 100))
        assertTrue(u.frames.isEmpty())
    }

    @Test fun stopsAndSaysSoWhenTheUnitStopsAcknowledging() = runTest {
        val u = FakeUnit("FM-1_015", ackWrites = false)
        assertIs<FactoryVoices.Result.Failed>(FactoryVoices.restore(u, data, ackMs = 50))
        assertEquals(1, u.frames.count { it.cmd == FactoryVoices.CMD_ERASE })   // stopped at the first unanswered command
    }
}
