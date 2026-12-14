package local.nestling

import nestling.*
import org.junit.Assert.*
import org.junit.Test

class FaultMatrixTest {
    private var t=1000L
    private fun fresh(h:MonitorHealth){
        h.audioPacket()
        h.decodedSamples()
        h.videoFrame(t*1000)
    }

    @Test fun retriesOnOneViewerDoNotDelayAlarmsOrAffectOtherViewer(){
        val a=MonitorHealth{t}
        val b=MonitorHealth{t}
        fresh(a)
        fresh(b)
        val both=setOf(Fault.AUDIO_LOST,Fault.VIDEO_FROZEN)
        for(age in listOf(1L,2999,3000,4999,5000,20000)){
            t=1000+age
            a.reconnect()
            fresh(b)
            val v=a.poll()
            assertFalse(v.live || v.showFrame || v.meterAvailable)
            assertEquals(if(age>=3000)both else emptySet(),v.warnings)
            assertEquals(if(age>=5000)both else emptySet(),v.alarms)
            assertEquals(if(age==5000L)both else emptySet(),v.newlyRaised)
            assertTrue(b.poll().live)
        }
        a.audioPacket()
        a.decodedSamples()
        assertEquals(setOf(Fault.VIDEO_FROZEN),a.poll().alarms)
        assertTrue(a.videoFrame(0))
        assertTrue(a.poll().live)
    }

    @Test fun lockedMutedViewerStillDetectsAudioLoss(){
        val h=MonitorHealth{t}
        val r=Reminders()
        val o=Options(mode=Mode.MUTED,gain=0f,frozen=false,loss=true)
        h.mode=o.mode
        fresh(h)
        h.suspendVideo()
        for(age in listOf(4999L,5000,19999,20000)){
            t=1000+age
            assertFalse(h.videoFrame(t))
            val v=h.poll()
            assertFalse(Fault.VIDEO_FROZEN in v.warnings)
            assertEquals(age==5000L || age==20000L,r.due(t,v.alarms,o))
        }
        fresh(h)
        assertTrue(h.poll().alarms.isEmpty())
        h.resumeVideo()
        assertFalse(h.poll().live)
        t+=5000
        h.audioPacket()
        h.decodedSamples()
        val alarms=h.poll().alarms
        assertEquals(setOf(Fault.VIDEO_FROZEN),alarms)
        assertFalse(r.due(t,alarms,o))
        assertTrue(r.due(t,alarms,o.copy(frozen=true,loss=false)))
    }

    @Test fun freshMediaCannotClearPlaybackInterruption(){
        val h=MonitorHealth{t}
        repeat(6){
            fresh(h)
            h.playback(true,false)
            val v=h.poll()
            assertFalse(v.live)
            assertTrue(v.showFrame && v.meterAvailable)
            assertEquals(it>=3,Fault.PLAYBACK_INTERRUPTED in v.warnings)
            assertEquals(it>=5,Fault.PLAYBACK_INTERRUPTED in v.alarms)
            t+=1000
        }
        h.playback(true,true)
        assertTrue(h.poll().live)
    }
}
