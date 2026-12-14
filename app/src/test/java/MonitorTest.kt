package local.nestling
import org.junit.Test
import org.junit.Assert.*
import nestling.*

class MonitorTest {
    @Test fun recoveryDigest(){
        val reply="/1.0 200 OK\r\n\r\nNESTLING1 ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad\n"
        assertTrue(acceptRecovery(reply,"abc".toByteArray()))
        assertFalse(acceptRecovery(reply,"abcd".toByteArray()))
        assertFalse(acceptRecovery("","abc".toByteArray()))
    }
    @Test fun timing(){
        var t=0L
        val h=MonitorHealth{t}
        fun fresh(){h.audioPacket();h.decodedSamples();h.videoFrame(t*1000)}
        fresh()
        assertTrue(h.poll().live)
        t=3000
        h.audioPacket();h.decodedSamples();h.videoFrame(0)
        assertFalse(h.poll().showFrame)
        assertEquals(setOf(Fault.VIDEO_FROZEN),h.poll().warnings)
        t=5000
        assertEquals(setOf(Fault.VIDEO_FROZEN),h.poll().newlyRaised)
        h.reconnect()
        assertTrue(h.poll().newlyRaised.isEmpty())
        h.suspendVideo()
        assertTrue(h.poll().warnings.isEmpty())
        t=8000
        assertEquals(setOf(Fault.AUDIO_LOST),h.poll().alarms)
        h.resumeVideo()
        fresh()
        assertTrue(h.poll().live)
        h.playback(true,false)
        t+=5000;fresh()
        assertEquals(setOf(Fault.PLAYBACK_INTERRUPTED),h.poll().alarms)
        h.playback(false,false)
        assertTrue(h.poll().live)
    }
    @Test fun gate(){
        val g=SoundGate()
        val silent=ByteArray(2560)
        val loud=ByteArray(2560){80}
        val o=Options(mode=Mode.ON_SOUND)
        repeat(10){assertTrue(g.accept(silent,it*40L,o).isEmpty())}
        assertEquals(6,g.accept(loud,400,o).size)
        assertEquals(1,g.accept(silent,5399,o).size)
        assertTrue(g.accept(silent,5400,o).isEmpty())
        assertTrue(g.accept(loud,5440,o.copy(mode=Mode.MUTED)).isEmpty())
        assertTrue(g.level>.5f)
        assertEquals(1,g.accept(silent,5480,Options()).size)
    }
    @Test fun homeOnly(){
        assertTrue(validHost("192.168.1.42"))
        listOf("192.168.1.255","192.168.1.01","127.0.0.1","example.com","192.168.1.1:8447").forEach{assertFalse(validHost(it))}
    }
}
