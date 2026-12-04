package fm1.core

import kotlin.random.Random
import kotlin.test.*

class FrameTest {
    @Test fun sevenBitRoundTrip() {
        val r = Random(1)
        for (n in 0..300) {
            val d = r.nextBytes(n)
            val p = SevenBit.pack(d)
            assertTrue(p.all { it.toInt() and 0x80 == 0 })
            assertContentEquals(d, SevenBit.unpack(p).copyOf(n))
        }
    }
    @Test fun frameRoundTrip() {
        val f = Frame(0x30, Random(2).nextBytes(512))
        assertEquals(f, Frame.decode(f.encode()))
    }
    @Test fun badChecksumRejected() {
        val enc = Frame(0x11, byteArrayOf(1, 2, 3)).encode()
        enc[enc.size - 2] = (enc[enc.size - 2].toInt() xor 0x01).toByte()
        assertFails { Frame.decode(enc) }
    }
}
