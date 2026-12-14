package local.nestling

import android.media.MediaCodec
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class SyntheticTrial {
    // Two synthetic 16x16 black frames and stereo silence, without personal footage.
    private fun bytes(hex:String)=hex.chunked(2).map{it.toInt(16).toByte()}.toByteArray()

    @Test fun closesMovieWithDelayedAudioTrack(){
        val key=bytes("000000016742c00ada7b0110000003001000000301e0f1226a"+
            "0000000168ce0fc8000000016588843a2628000902e0")
        val silent=bytes("211004608c1c")
        val file=File.createTempFile("clip",".mp4")
        try{
            file.outputStream().use{out->
                Movie(out,16,16,splitKey(key)).use{movie->
                    movie.video(Packet('K',0,key),0)
                    movie.video(Packet('V',66667,bytes("00000001419a202e94")),66667)
                    movie.audioFormat(byteArrayOf(20,16))
                    repeat(2){index->
                        val data=ByteBuffer.allocateDirect(silent.size)
                        data.put(silent).flip()
                        val info=MediaCodec.BufferInfo().apply{set(0,silent.size,index*64000L,0)}
                        movie.audio(data.asReadOnlyBuffer(),info)
                    }
                    assertEquals(2,movie.frames)
                    assertEquals(2,movie.sounds)
                }
            }
            val contents=file.readBytes().toString(Charsets.ISO_8859_1)
            for(box in listOf("ftyp","mdat","moov","avc1","mp4a"))assertTrue(box,contents.contains(box))
        }finally{file.delete()}
    }
}
