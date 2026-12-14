package local.nestling

import nestling.*
import org.junit.Assert.*
import org.junit.Test

class ContinuityTest {
    @Test fun lockAndResumeWithDelayedSyncFrame(){
        var t=1000L
        val h=MonitorHealth{t}
        val p=Picture()
        fun audio(){h.audioPacket();h.decodedSamples();h.playback(true,true)}
        p.request(true,t)
        audio()
        assertEquals("Starting video",p.label(false))
        assertTrue(h.videoFrame(1000))
        p.rendered(t)
        assertTrue(h.poll().live)
        h.suspendVideo()
        p.request(false,t)
        repeat(60){
            t+=1000;audio()
            assertTrue(h.poll().warnings.isEmpty())
            assertFalse(h.poll().showFrame)
            assertFalse(p.needsReset(t))
        }
        h.resumeVideo();p.request(true,t)
        repeat(4){
            t+=1000;audio()
            val v=h.poll()
            assertFalse(v.live)
            assertFalse(v.showFrame)
            assertTrue(v.meterAvailable)
            assertTrue(v.alarms.isEmpty())
            assertEquals("Resuming video",p.label(Fault.VIDEO_FROZEN in v.warnings))
        }
        assertTrue(h.videoFrame(2000));p.rendered(t)
        assertTrue(h.poll().live)
        t+=3100;audio()
        assertFalse(h.videoFrame(2000))
        assertEquals("Video frozen",p.label(true))
        assertFalse(h.poll().showFrame)
    }

    @Test fun repeatedSurfaceLossCannotDeferAlerts(){
        var t=1000L
        val h=MonitorHealth{t}
        val p=Picture()
        p.request(true,t)
        repeat(6){ t+=1000;h.audioPacket();h.decodedSamples();h.invalidateFrame();h.resumeVideo();p.request(true,t) }
        assertEquals(setOf(Fault.VIDEO_FROZEN),h.poll().alarms)
        assertTrue(p.needsReset(t))
        assertFalse(p.needsReset(t+1000))
        assertTrue(h.poll().meterAvailable)
        assertFalse(h.poll().live)
    }

    @Test fun delayedSamplesDoNotMasqueradeAsHealthyAudio(){
        var t=10000L
        val h=MonitorHealth{t}
        h.mode=Mode.MUTED
        h.videoFrame(30)
        h.audioPacket(t);h.decodedSamples(t-5100)
        assertEquals(setOf(Fault.AUDIO_LOST),h.poll().alarms)
        assertFalse(h.poll().meterAvailable)
        assertTrue(h.poll().showFrame)
        h.decodedSamples(t)
        assertTrue(h.poll().live)
        h.invalidateFrame()
        assertFalse(h.poll().showFrame)
        assertTrue(h.videoFrame(31,t-3200))
        assertFalse(h.poll().showFrame)
    }

    @Test fun independentRemindersIgnoreListeningGain(){
        val r=Reminders()
        val o=Options(mode=Mode.MUTED,gain=0f)
        val missing=setOf(Fault.AUDIO_LOST)
        assertTrue(r.due(1,missing,o))
        assertFalse(r.due(14999,missing,o))
        assertTrue(r.due(15001,missing,o))
        assertFalse(r.due(16000,emptySet(),o))
        assertFalse(r.due(17000,missing,o.copy(loss=false)))
        assertTrue(r.due(17500,setOf(Fault.VIDEO_FROZEN),o.copy(loss=false)))
        assertFalse(r.due(33000,setOf(Fault.VIDEO_FROZEN),o.copy(frozen=false)))
    }

    @Test fun retriesBoundedUntilFreshMedia(){
        val retry=RetryDelay()
        assertEquals(listOf(1000L,2000L,4000L,8000L,16000L,16000L), List(6){retry.take()})
        retry.reset()
        assertEquals(1000L,retry.take())
    }
}
