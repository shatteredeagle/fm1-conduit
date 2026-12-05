package fm1.core

import kotlin.test.*

class MidiPolicyTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun f(heads: List<ByteArray> = MidiPolicy.headsFor(null)) = MidiPolicy.OutgoingFilter(heads, { 0L })
    private fun MidiPolicy.OutgoingFilter.pass(vararg v: Int) = filter(b(*v)).toList()
    private val TRIGGER = intArrayOf(0xF0, 0x22, 0x24, 0x35, 0x7F, 0xF7)
    private val INFO_SL = intArrayOf(0xF0, 0x7D, 0x46, 0x4C, 0x01, 0xF7)
    private val INFO_GR = intArrayOf(0xF0, 0x7D, 0x47, 0x52, 0x14, 0xF7)

    @Test fun editorProtocolsAndPlayingPassUnchanged() {
        val x = f()
        assertEquals(b(*INFO_SL).toList(), x.pass(*INFO_SL))
        assertEquals(b(*INFO_GR).toList(), x.pass(*INFO_GR))
        assertEquals(b(0x90, 0x3C, 0x64).toList(), x.pass(0x90, 0x3C, 0x64))
        assertEquals(b(0xB0, 0x4A, 0x40).toList(), x.pass(0xB0, 0x4A, 0x40))
        assertEquals(b(0xC1, 0x05).toList(), x.pass(0xC1, 0x05))
        assertEquals(b(0xE0, 0x00, 0x40).toList(), x.pass(0xE0, 0x00, 0x40))
        assertEquals(0, x.droppedMessages)
    }

    @Test fun theUpdateTriggerIsBlockedWithAnyDeviceId() {
        for (id in listOf(0x7F, 0x00, 0x01, 0x10, 0x7E)) assertEquals(emptyList(), f().pass(0xF0, 0x22, 0x24, 0x35, id, 0xF7))
        assertEquals(emptyList(), f().pass(*TRIGGER))
    }

    @Test fun triggerSplitOverSeveralSendsIsBlocked() {
        val x = f()
        assertEquals(emptyList(), x.pass(0xF0))
        assertEquals(emptyList(), x.pass(0x22, 0x24))
        assertEquals(emptyList(), x.pass(0x35, 0x7F, 0xF7))
        val y = f()
        y.pass(0xF0, 0x22); y.pass(0x24, 0x35, 0x7F)
        assertEquals(emptyList(), y.pass(0xF7))
        assertEquals(b(0x90, 1, 2).toList(), x.pass(0x90, 1, 2))   // idle again afterwards
    }

    @Test fun realtimeBytesInsideTheTriggerDoNotHideIt() {
        assertEquals(emptyList(), f().pass(0xF0, 0xF8, 0x22, 0xFE, 0x24, 0xFF, 0x35, 0xF9, 0x7F, 0xF7))
        assertEquals(b(*INFO_SL).toList(), f().pass(0xF0, 0x7D, 0xF8, 0x46, 0x4C, 0x01, 0xF7))   // legit frame arrives without the tick
        assertEquals(emptyList(), f().pass(0xF8, 0xFA, 0xFF))
    }

    @Test fun baseProtocolAndUniversalSysexAreBlocked() {
        val erase = Frame(FactoryVoices.CMD_ERASE, FactoryVoices.eraseBody(0)).encode()
        assertEquals(emptyList(), f().filter(erase).toList())
        assertEquals(emptyList(), f().filter(Frame(Cmd.IDENTITY, ByteArray(0)).encode()).toList())
        assertEquals(emptyList(), f().pass(0xF0, 0x00, 0x32, 0x45, 0xF7))
        assertEquals(emptyList(), f().pass(0xF0, 0x7E, 0x7F, 0x06, 0x01, 0xF7))
        assertEquals(emptyList(), f().pass(0xF0, 0x7F, 0x7F, 0x04, 0x01, 0x00, 0x40, 0xF7))
    }

    @Test fun headsFollowTheFirmwareIdentity() {
        assertEquals(b(*INFO_GR).toList(), MidiPolicy.OutgoingFilter(MidiPolicy.headsFor("FM-1_966")).pass(*INFO_GR))
        assertEquals(emptyList(), MidiPolicy.OutgoingFilter(MidiPolicy.headsFor("FM-1_966")).pass(*INFO_SL))
        assertEquals(b(*INFO_SL).toList(), MidiPolicy.OutgoingFilter(MidiPolicy.headsFor("FM-1_909")).pass(*INFO_SL))
        assertEquals(b(*INFO_SL).toList(), MidiPolicy.OutgoingFilter(MidiPolicy.headsFor("FM-1_900")).pass(*INFO_SL))
        assertEquals(emptyList(), MidiPolicy.OutgoingFilter(MidiPolicy.headsFor("FM-1_900")).pass(*INFO_GR))
        assertEquals(2, MidiPolicy.headsFor("FM-1_123").size)
    }

    @Test fun aBlockedMessageCannotHideBehindAnAllowedOne() {
        assertEquals(b(0x90, 0x3C, 0x64).toList(), f().pass(0x90, 0x3C, 0x64, *TRIGGER))
        assertEquals(b(*INFO_SL).toList(), f().pass(*INFO_SL, *TRIGGER))
    }

    @Test fun runningStatusAndOrphanDataBytesAreDropped() {
        val x = f()
        assertEquals(b(0x90, 0x3C, 0x64).toList(), x.pass(0x90, 0x3C, 0x64, 0x3E, 0x64))   // continuation not forwarded
        assertEquals(emptyList(), x.pass(0x22, 0x24, 0x35))
        assertEquals(emptyList(), f().pass(0x22, 0x24, 0x35, 0x7F, 0xF7))
    }

    @Test fun unterminatedSysexThenLaterF7IsNotForwardedAsAWhole() {
        val x = f()
        assertEquals(emptyList(), x.pass(0xF0, 0x00, 0x32, 0x05))
        assertEquals(emptyList(), x.pass(0x01, 0x02, 0xF7))
        // an unterminated allowed sysex interrupted by a note: the partial is dropped, the note passes
        val y = f()
        assertEquals(b(0x90, 1, 2).toList(), y.pass(0xF0, 0x7D, 0x46, 0x4C, 0x01, 0x90, 1, 2))
        assertEquals(emptyList(), y.pass(0x05, 0xF7))
        // F0 F0 restarts: only the second counts
        assertEquals(b(*INFO_SL).toList(), f().pass(0xF0, 0x22, 0xF0, 0x7D, 0x46, 0x4C, 0x01, 0xF7))
    }

    @Test fun partialChannelMessagesAreNeverForwarded() {
        val x = f()
        assertEquals(emptyList(), x.pass(0x90, 0x3C))
        assertEquals(emptyList(), x.pass(0xF0, 0x22))
        assertEquals(b(0xB0, 1, 2).toList(), x.pass(0xF7, 0xB0, 1, 2))
        assertEquals(emptyList(), f().pass(0xF1, 0x40, 0xF2, 1, 2, 0xF3, 4, 0xF6, 0xF4, 0xF5))
    }

    @Test fun oversizedSysexIsDropped() {
        fun sx(n: Int) = ByteArray(n) { 0x10 }.also { it[0] = 0xF0.toByte(); it[1] = 0x7D; it[2] = 0x46; it[3] = 0x4C; it[n - 1] = 0xF7.toByte() }
        assertEquals(sx(MidiPolicy.MAX_SYSEX).toList(), f().filter(sx(MidiPolicy.MAX_SYSEX)).toList())
        assertEquals(emptyList(), f().filter(sx(MidiPolicy.MAX_SYSEX + 1)).toList())
        val x = f()
        x.filter(b(0xF0, 0x7D, 0x46, 0x4C)); repeat(50) { x.filter(ByteArray(200) { 0x11 }) }
        assertEquals(emptyList(), x.pass(0xF7))
        assertEquals(b(*INFO_SL).toList(), x.pass(*INFO_SL))
    }

    @Test fun emptyHeadOnlyAndEmptyInputAreDropped() {
        assertEquals(emptyList(), f().filter(ByteArray(0)).toList())
        assertEquals(emptyList(), f().pass(0xF0, 0xF7))
        assertEquals(emptyList(), f().pass(0xF0, 0x7D, 0x46, 0x4C, 0xF7))
    }

    @Test fun misconfiguredHeadsCannotAllowTheDangerousOnes() {
        val x = MidiPolicy.OutgoingFilter(listOf(b(0x22, 0x24, 0x35), b(0x00), b(0x7E)))
        assertEquals(emptyList(), x.pass(*TRIGGER))
        assertEquals(emptyList(), x.pass(0xF0, 0x00, 0x32, 0x05, 0xF7))
    }

    @Test fun rateLimitCapsBytesButAllowsABackupRestoreBurst() {
        var t = 0L
        val x = MidiPolicy.OutgoingFilter(MidiPolicy.headsFor(null), { t })
        val piece = ByteArray(256) { 0x20 }.also { it[0] = 0xF0.toByte(); it[1] = 0x7D; it[2] = 0x46; it[3] = 0x4C; it[255] = 0xF7.toByte() }
        var passed = 0
        repeat(130_000 / 256) { passed += x.filter(piece).size }
        assertEquals(130_000 / 256 * 256, passed)
        var more = 0; repeat(2000) { more += x.filter(piece).size }
        assertTrue(more < 2000 * 256 && x.droppedMessages > 0 && x.lastDrop == "rate limit")
        t += 1_000_000_000L
        assertEquals(256, x.filter(piece).size)
    }

    @Test fun incomingBaseFramesNeverReachThePage() {
        assertEquals(MidiPolicy.Incoming.PASS, MidiPolicy.classifyIncoming(b(*INFO_SL)))
        assertEquals(MidiPolicy.Incoming.PASS, MidiPolicy.classifyIncoming(b(0x90, 1, 2)))
        assertEquals(MidiPolicy.Incoming.DROP, MidiPolicy.classifyIncoming(Frame(Cmd.IDENTITY, ByteArray(0)).encode()))
        assertEquals(MidiPolicy.Incoming.DROP, MidiPolicy.classifyIncoming(b(0xF0, 0x00, 0x32, 0x05, 0xF7)))
        assertEquals(MidiPolicy.Incoming.UPDATE_REQUEST, MidiPolicy.classifyIncoming(Frame(Cmd.READ, ByteArray(8)).encode()))
    }
}
