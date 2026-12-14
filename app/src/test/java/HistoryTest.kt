package local.nestling

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class HistoryTest {
    private fun p(kind:Char,ms:Long)=Packet(kind,ms*1000,byteArrayOf(1))

    @Test fun midGroupStartIncludesSoundAndFramesWithoutWaiting(){
        val h=History()
        h.add(p('A',0))
        h.add(p('V',1))
        assertTrue(h.snapshot().isEmpty())
        h.add(p('K',100))
        h.add(p('A',140))
        h.add(p('V',14000))
        val clip=h.snapshot()
        h.add(p('K',15000))
        h.add(p('A',15040))
        assertEquals("KAVKA",h.snapshot().map{it.kind}.joinToString(""))
        h.add(p('V',16000))
        assertEquals("KAV",h.snapshot().map{it.kind}.joinToString(""))
        assertEquals(15000000L,h.snapshot().first().time)
        h.clear()
        assertTrue(h.snapshot().isEmpty())
        assertEquals(100000L,clip.first().time)
        assertEquals(3,clip.size)
    }
    @Test fun limitsNeverLeaveUndecodableTail(){
        val h=History(3)
        for(k in "KAKV")h.add(p(k,0))
        assertEquals("KV",h.snapshot().map{it.kind}.joinToString(""))
        h.add(p('V',20))
        h.add(p('V',40))
        assertTrue(h.snapshot().isEmpty())
        h.add(p('K',50))
        h.add(p('A',26000))
        assertTrue(h.snapshot().isEmpty())
    }
    @Test fun localNamesUse24HourClockAndSafeSeparators(){
        val t=LocalDateTime.of(2026,12,30,0,5)
        assertEquals("Nursery 12／30, 00：05.jpg",captureName(t,false))
        assertEquals("Nursery 12／30, 17：05.mp4",captureName(t.plusHours(17),true))
    }
}
