package local.nestling

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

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
    @Test fun separateDailyNames(){
        val day=LocalDate.of(2026,12,30)
        val photos=DailyNames(day,false)
        assertEquals("Nursery Dec 30, 001.jpg",photos.next(0,emptySet()).second)
        assertEquals("Nursery Dec 30, 002.jpg",photos.next(1,emptySet()).second)
        assertEquals("Nursery Dec 30, 001.mp4",DailyNames(day,true).next(0,emptySet()).second)
    }
    @Test fun skipCollisionsAndGrowBeyondThreeDigits(){
        val names=DailyNames(LocalDate.of(2027,1,2),false)
        assertEquals(3 to "Nursery Jan 2, 003.jpg",
            names.next(0,setOf("Nursery Jan 2, 001.jpg","Nursery Jan 2, 002.jpg")))
        assertEquals("Nursery Jan 2, 1000.jpg",names.next(999,emptySet()).second)
    }
    @Test fun shortEnglishMonths(){
        "Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec".split(' ').forEachIndexed{i,month->
            val names=DailyNames(LocalDate.of(2026,i+1,1),true)
            assertEquals("Nursery $month 1, 001.mp4",names.next(0,emptySet()).second)
        }
    }
}
