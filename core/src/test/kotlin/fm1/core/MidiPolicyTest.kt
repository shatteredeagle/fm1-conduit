package fm1.core

import kotlin.test.*

class MidiPolicyTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun editorProtocolsAndPlayingAreAllowed() {
        assertTrue(MidiPolicy.allowedFromPage(b(0xF0, 0x7D, 0x46, 0x4C, 0x01, 0xF7)))      // JIANT / SLOOP INFO
        assertTrue(MidiPolicy.allowedFromPage(b(0xF0, 0x7D, 0x47, 0x52, 0x14, 0xF7)))      // GR!MM INFO
        assertTrue(MidiPolicy.allowedFromPage(b(0x90, 0x3C, 0x64)))                          // note on
        assertTrue(MidiPolicy.allowedFromPage(b(0xB0, 0x4A, 0x40)))                          // control change
        assertTrue(MidiPolicy.allowedFromPage(b(0xF0, 0x7E, 0x7F, 0x06, 0x01, 0xF7)))      // universal identity request
    }

    @Test fun theUpdateTriggerIsBlockedAlone() = assertFalse(MidiPolicy.allowedFromPage(b(0xF0, 0x22, 0x24, 0x35, 0x7F, 0xF7)))

    @Test fun baseProtocolFramesAreBlocked() {
        val erase = Frame(FactoryVoices.CMD_ERASE, FactoryVoices.eraseBody(0)).encode()
        assertFalse(MidiPolicy.allowedFromPage(erase))
        assertFalse(MidiPolicy.allowedFromPage(Frame(Cmd.IDENTITY, ByteArray(0)).encode()))  // even the harmless ones: pages do not need them
    }

    @Test fun aBlockedMessageCannotHideBehindAnAllowedOne() {
        assertFalse(MidiPolicy.allowedFromPage(b(0x90, 0x3C, 0x64, 0xF0, 0x22, 0x24, 0x35, 0x7F, 0xF7)))
        assertFalse(MidiPolicy.allowedFromPage(b(0xF0, 0x7D, 0x46, 0x4C, 0x01, 0xF7, 0xF0, 0x22, 0x24, 0x35, 0x7F, 0xF7)))
    }

    @Test fun unterminatedAndOversizedSysexAreRefused() {
        assertFalse(MidiPolicy.allowedFromPage(b(0xF0, 0x7D, 0x46, 0x4C, 0x01)))
        assertFalse(MidiPolicy.allowedFromPage(ByteArray(5000) { 0x10 }.also { it[0] = 0xF0.toByte(); it[4999] = 0xF7.toByte() }))
        assertFalse(MidiPolicy.allowedFromPage(ByteArray(0)))
    }
}
