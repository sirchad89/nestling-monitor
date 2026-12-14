package local.nestling

import nestling.*
import org.junit.Assert.*
import org.junit.Test

class AlertTest {
    @Test fun outputFailuresAreVisible(){
        assertEquals(AlertResult.FAILED,attemptAlert(.5f){throw IllegalStateException()})
        assertEquals(AlertResult.FAILED,attemptAlert(.5f){false})
        assertEquals(AlertResult.ADVANCED,attemptAlert(.5f){true})
        assertEquals(AlertResult.SILENT,attemptAlert(0f){error("Must not open audio output")})
    }

    @Test fun alertHasTwoTonesAndIndependentVolume(){
        val full=alertSamples(1f)
        val half=alertSamples(.5f)
        assertEquals(16000,full.size)
        for(offset in listOf(0,8000)){
            assertTrue((offset until offset+5600).any{full[it]>25000})
            assertTrue((offset+5600 until offset+8000).all{full[it].toInt()==0})
        }
        assertTrue(half.all{it in -13000..13000})
    }

    @Test fun quietGateDoesNotMaskLostFocus(){
        var t=0L
        val h=MonitorHealth{t}
        h.mode=Mode.ON_SOUND
        for(focused in listOf(true,false,false,true)){
            h.audioPacket()
            h.decodedSamples()
            h.videoFrame(t)
            h.playback(expectsPlayback(h.mode,focused,false),false)
            val v=h.poll()
            assertEquals(focused,v.live)
            assertEquals(t==10000L,Fault.PLAYBACK_INTERRUPTED in v.alarms)
            t+=5000
        }
        assertTrue(expectsPlayback(Mode.ON_SOUND,true,true))
        assertFalse(expectsPlayback(Mode.MUTED,false,true))
    }
}
