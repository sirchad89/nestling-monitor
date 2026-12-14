package local.nestling

import org.junit.Assert.*
import org.junit.Test

class ClipTest {
    private val sps=byteArrayOf(0,0,0,1,103,66,0,0,3,1)
    private val pps=byteArrayOf(0,0,0,1,104,33)
    private val slices=byteArrayOf(0,0,0,1,101,12,0,0,0,1,101,6)
    @Test fun keepsAllPictureSlicesAndEmulationPreventionBytes(){
        val config=splitKey(sps+pps+slices)
        assertArrayEquals(sps,config[0])
        assertArrayEquals(pps,config[1])
        assertArrayEquals(slices,config[2])
    }
    @Test fun rejectsMissingOrReversedHeadersAndNonSyncPicture(){
        for(bad in listOf(pps+sps+slices,slices,sps+pps,sps+pps+byteArrayOf(0,0,0,1,65,1))){
            assertTrue(runCatching{splitKey(bad)}.isFailure)
        }
    }
}
