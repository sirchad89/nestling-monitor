package local.nestling

import nestling.MonitorHealth
import org.junit.Assert.*
import org.junit.Test

class SessionTimingTest {
    private var t=1000L
    private val h=MonitorHealth{t}
    private val timing=SessionTiming(t)
    private fun audio(){h.audioPacket();h.decodedSamples()}
    private fun picture(){assertTrue(h.videoFrame(t));timing.frame(t)}

    @Test fun retriesCannotShortenRecoveryOrCountStartupAsOutage(){
        timing.lost(t)
        t+=400
        audio()
        timing.observe(t,h.poll(),true,true)
        assertFalse(timing.summary(t).contains("Recovery"))
        t+=1500
        picture()
        timing.observe(t,h.poll(),true,true)
        assertTrue(timing.summary(t).contains("First audio data · 0.4 s"))
        assertTrue(timing.summary(t).contains("First picture · 1.9 s"))
        h.reconnect()
        timing.lost(t)
        t+=6000
        timing.lost(t)
        timing.alertRequested()
        audio()
        timing.observe(t,h.poll(),true,true)
        assertTrue(timing.summary(t).contains("Recovery pending · 6.0 s"))
        t+=1200
        picture()
        timing.observe(t,h.poll(),true,true)
        assertTrue(timing.summary(t).contains("Feed restored in 7.2 s"))
        assertTrue(timing.summary(t).contains("Fault tones requested · 1"))
    }

    @Test fun pauseIsExcludedFromResumeAndNoPictureRequiredWhileLocked(){
        audio()
        picture()
        timing.observe(t,h.poll(),true,true)
        h.suspendVideo()
        timing.requestVideo(false,t)
        timing.lost(t)
        h.reconnect()
        t+=5500
        audio()
        timing.observe(t,h.poll(),false,false)
        assertTrue(timing.summary(t).contains("Recovery pending"))
        t+=200
        timing.observe(t,h.poll(),false,true)
        assertTrue(timing.summary(t).contains("Audio data restored in 5.7 s"))
        t+=60000
        h.resumeVideo()
        timing.requestVideo(true,t)
        t+=2500
        picture()
        t+=100
        picture()
        assertTrue(timing.summary(t).contains("Last video resume · 2.5 s"))
        assertFalse(SessionTiming(t).summary(t).contains("restored"))
    }
}
