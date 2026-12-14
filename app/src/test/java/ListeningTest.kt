package local.nestling

import nestling.Mode
import org.junit.Assert.*
import org.junit.Test

class ListeningTest {
    // Stereo little-endian PCM, one channel active. No microphone or stored audio.
    private fun block(sample:Int,right:Boolean=false)=ByteArray(2560).also { bytes ->
        for(i in (if(right)2 else 0) until bytes.size step 4){
            bytes[i]=sample.toByte()
            bytes[i+1]=(sample shr 8).toByte()
        }
    }

    @Test fun independentSensitivityAndGainOnSameStereoSamples(){
        val sensitive=Options(mode=Mode.ON_SOUND,sensitivity=.85f,gain=0f)
        val low=sensitive.copy(sensitivity=.15f,gain=1f)
        for(right in listOf(true,false)){
            val a=SoundGate()
            val b=SoundGate()
            val quiet=block(-150,right)
            assertSame(quiet,a.accept(quiet,0,sensitive).single())
            assertTrue(b.accept(quiet,0,low).isEmpty())
            assertEquals(a.level,b.level,0f)
            assertTrue(a.level>0f)
            val loud=block(14000,right)
            assertEquals(listOf(quiet,loud),b.accept(loud,40,low))
        }
    }

    @Test fun muteAndNewSessionDiscardOldPreroll(){
        val gate=SoundGate()
        val listen=Options(mode=Mode.ON_SOUND)
        val muted=listen.copy(mode=Mode.MUTED)
        val loud=block(-32768)
        repeat(8){assertTrue(gate.accept(block(it),it*40L,listen).isEmpty())}
        assertTrue(gate.accept(loud,320,muted).isEmpty())
        assertTrue(gate.level>.9f)
        assertSame(loud,gate.accept(loud,360,listen).single())
        val reconnected=SoundGate()
        val lead=List(7){block(it)}
        lead.forEachIndexed{i,b->assertTrue(reconnected.accept(b,400+i*40L,listen).isEmpty())}
        assertEquals(lead.takeLast(5)+listOf(loud),reconnected.accept(loud,680,listen))
    }

    @Test fun repeatedSoundsExtendHoldFromLastTrigger(){
        val gate=SoundGate()
        val listen=Options(mode=Mode.ON_SOUND)
        for(t in 0L..10000L step 40){
            val trigger=t==0L || t==4960L
            val chunks=gate.accept(block(if(trigger)12000 else 0),t,listen)
            assertEquals("time $t",t<9960,chunks.isNotEmpty())
        }
    }
}
