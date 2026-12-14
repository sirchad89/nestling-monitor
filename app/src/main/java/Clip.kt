package local.nestling

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import androidx.media3.common.Format
import androidx.media3.muxer.Mp4Muxer
import java.io.FileOutputStream
import java.nio.ByteBuffer

internal data class Packet(val kind:Char,val time:Long,val data:ByteArray)

// The relay emits a four-byte Annex B prefix for every parameter set and slice.
internal fun splitKey(data:ByteArray):List<ByteArray>{
    fun prefix(i:Int)=i+4<data.size && data[i]==0.toByte() && data[i+1]==0.toByte() &&
        data[i+2]==0.toByte() && data[i+3]==1.toByte()
    fun next(i:Int)=(i+5 until data.size-4).first{prefix(it)}
    require(prefix(0) && data[4].toInt() and 31==7)
    val p=next(0)
    val k=next(p)
    require(data[p+4].toInt() and 31==8 && data[k+4].toInt() and 31==5)
    return listOf(data.copyOfRange(0,p),data.copyOfRange(p,k),data.copyOfRange(k,data.size))
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class Movie(out:FileOutputStream,width:Int,height:Int,private val config:List<ByteArray>):java.io.Closeable {
    private val mux=Mp4Muxer.Builder(out).setSampleCopyEnabled(true).build()
    private val video=mux.addTrack(Format.Builder().setSampleMimeType("video/avc")
        .setWidth(width).setHeight(height).setInitializationData(config.take(2)).build())
    private var audio:androidx.media3.muxer.Muxer.TrackToken?=null
    private var last=-1L
    var frames=0
        private set
    var sounds=0
        private set
    fun video(packet:Packet,us:Long){
        val key=packet.kind=='K'
        val data=if(key){
            val parts=splitKey(packet.data)
            require(parts[0].contentEquals(config[0]) && parts[1].contentEquals(config[1]))
            parts[2]
        }else packet.data
        last=maxOf(last+1,us)
        val info=MediaCodec.BufferInfo().apply{set(0,data.size,last,if(key)MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)}
        mux.writeSampleData(video,ByteBuffer.wrap(data),info)
        frames++
    }
    fun audioFormat(csd:ByteArray){
        check(audio==null)
        audio=mux.addTrack(Format.Builder().setSampleMimeType("audio/mp4a-latm")
            .setSampleRate(16000).setChannelCount(2).setInitializationData(listOf(csd)).build())
    }
    fun audio(data:ByteBuffer,info:MediaCodec.BufferInfo){
        mux.writeSampleData(checkNotNull(audio),data,info)
        sounds++
    }
    override fun close()=mux.close()
}

internal class SoundEncoder(private val movie:Movie):java.io.Closeable {
    private val codec=MediaCodec.createEncoderByType("audio/mp4a-latm")
    private val info=MediaCodec.BufferInfo()
    private var samples=0L
    private var ended=false
    private var first=-1L
    fun start(){
        val format=MediaFormat.createAudioFormat("audio/mp4a-latm",16000,2).apply{
            setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE,64000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,2560)
        }
        codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }
    private fun drain(wait:Long){
        val id=codec.dequeueOutputBuffer(info,wait)
        ended=id>=0 && info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0
        if(id==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
            val csd=checkNotNull(codec.outputFormat.getByteBuffer("csd-0"))
            movie.audioFormat(ByteArray(csd.remaining()).also{csd.get(it)})
        }else if(id>=0){
            try {
                if(info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0){
                    val b=checkNotNull(codec.getOutputBuffer(id)).slice()
                    // AAC-LC frames carry 1024 samples per channel. Ignore encoder priming timestamps.
                    info.set(0,b.remaining(),first+movie.sounds*64000L,0)
                    movie.audio(b,info)
                }
            }finally{codec.releaseOutputBuffer(id,false)}
        }
    }
    fun submit(data:ByteArray?,time:Long=0){
        if(first<0)first=(time-40000).coerceIn(0,40000)
        val deadline=now()+3000
        while(true){
            check(now()<deadline)
            drain(0)
            val id=codec.dequeueInputBuffer(10000)
            if(id<0)continue
            val pts=samples*1000000/16000
            if(data==null){
                codec.queueInputBuffer(id,0,0,pts,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                while(!ended){check(now()<deadline);drain(10000)}
            }else{
                check(data.size==2560)
                codec.getInputBuffer(id)!!.apply{clear();put(data)}
                codec.queueInputBuffer(id,0,data.size,pts,0)
                samples+=data.size/4
            }
            return
        }
    }
    override fun close()=codec.release()
}
