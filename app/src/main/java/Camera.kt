package local.nestling

import android.content.Context
import android.media.*
import android.net.*
import android.os.*
import android.view.Surface
import java.io.DataInputStream
import java.net.*
import java.security.cert.*
import java.util.concurrent.*
import javax.net.ssl.*
import kotlin.concurrent.thread

fun now()=SystemClock.elapsedRealtime()

class Camera(private val context:Context, private val main:Handler, private val events:Monitor) {
    private val raw=Socket()
    private data class AudioBlock(val bytes:ByteArray,val arrival:Long)
    private val queue=ArrayBlockingQueue<AudioBlock>(8)
    @Volatile var skippedVideo=0L
    @Volatile var pictures=0L
    @Volatile var syncFrames=0L
    @Volatile var outputs=0L
    @Volatile var decoderErrors=0L
    @Volatile private var resetId=0L
    @Volatile var receivedBytes=0L
    @Volatile var lastSamples=0L
    @Volatile var skippedAudio=0
    @Volatile var streamStart=0L
    @Volatile var network:Network?=null
        private set
    private val controls=LinkedBlockingQueue<Int>()
    @Volatile var running=true
    @Volatile var screen:Surface?=null
    @Volatile var options=Options()
    @Volatile var focused=false
    @Volatile var lastAudio=0L
    @Volatile var lastPlayed=0L
    @Volatile var level=0f
    @Volatile var expecting=false
    @Volatile var authenticated=false
    @Volatile var alwaysOn:Boolean?=null
    fun requestMode(always:Boolean){
        if(authenticated && alwaysOn!=null)controls.offer(if(always)80 else 68)
    }

    internal val history=History()
    fun display(s:Surface?) {
        synchronized(history){
            if(s!==screen){Capture.stop(this);resetId++;history.clear()}
            screen=s
        }
        controls.offer(if(s==null)65 else 86)
    }
    fun resetVideo(){
        synchronized(history){history.clear();resetId++}
        controls.offer(86)
    }
    fun close(){
        Capture.stop(this)
        running=false
        synchronized(history){history.clear()}
        resetId++
        controls.offer(-1)
        thread { runCatching { raw.close() };runCatching{recovery?.close()} }
    }
    private fun fail(message:String, terminal:Boolean=false){
        main.post { if(running) events.failed(this,message,terminal) }
    }
    fun start(pair:List<String>) {
        thread(name="nestling-feed") {
            var decoder:MediaCodec?=null
            var target:Surface?=null
            var generation=-1L

            try {
                val host=pair.first()
                require(validHost(host))
                val cm=context.getSystemService(ConnectivityManager::class.java)
                val wifi=cm.activeNetwork ?: error("Offline")
                require(cm.getNetworkCapabilities(wifi)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true)
                network=wifi
                wifi.bindSocket(raw)
                val leaf=context.assets.open("server.pem").use {
                    CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
                }
                val trust=object:X509TrustManager {
                    override fun getAcceptedIssuers()=arrayOf(leaf)
                    override fun checkClientTrusted(c:Array<X509Certificate>,a:String){throw CertificateException()}
                    override fun checkServerTrusted(c:Array<X509Certificate>,a:String){
                        if(c.size!=1 || !c[0].encoded.contentEquals(leaf.encoded))throw CertificateException()
                        c[0].checkValidity()
                    }
                }
                val ssl=SSLContext.getInstance("TLS")
                ssl.init(null,arrayOf<TrustManager>(trust),null)
                raw.connect(InetSocketAddress(host,8447),4000)
                val tls=ssl.socketFactory.createSocket(raw,host,8447,true) as SSLSocket
                tls.enabledProtocols=tls.supportedProtocols.filter{it=="TLSv1.2"||it=="TLSv1.3"}.toTypedArray()
                tls.soTimeout=6000
                if(Build.VERSION.SDK_INT>=29){
                    tls.sslParameters=tls.sslParameters.apply{
                        applicationProtocols=arrayOf("nestling/1.1","http/1.1")
                    }
                }
                tls.startHandshake()
                val output=tls.outputStream
                output.write("GET /cgi-bin/boot HTTP/1.0\r\nAuthorization: Bearer ${pair.last()}\r\n\r\n".toByteArray())
                val input=DataInputStream(tls.inputStream.buffered())
                val hd=when(input.readInt()){
                    0x4e533031->false
                    0x4e533032->true
                    0x48545450->{
                        val response=ByteArray(4096)
                        var used=0
                        while(used<response.size){
                            val n=input.read(response,used,response.size-used)
                            if(n<0)break
                            used+=n
                        }
                        val body=String(response,0,used,Charsets.US_ASCII)
                        if(!body.startsWith("/1.") || !body.substringBefore("\r\n").contains(" 200 ")){
                            fail("Check pairing code",true)
                            return@thread
                        }
                        val data=context.assets.open("nestling.tgz").use{it.readBytes()}
                        if(!acceptRecovery(body,data)){
                            fail("Recovery package mismatch",true)
                            return@thread
                        }
                        main.post{if(running) events.restoring()}
                        raw.close()
                        val upload=Socket()
                        recovery=upload
                        try {
                            if(!running)return@thread
                            wifi.bindSocket(upload)
                            upload.connect(InetSocketAddress(host,8447),5000)
                            val channel=ssl.socketFactory.createSocket(upload,host,8447,true) as SSLSocket
                            channel.enabledProtocols=channel.supportedProtocols.filter{it=="TLSv1.2"||it=="TLSv1.3"}.toTypedArray()
                            channel.soTimeout=30000
                            channel.startHandshake()
                            val request="POST /cgi-bin/boot HTTP/1.0\r\nAuthorization: Bearer ${pair.last()}\r\nContent-Type: application/octet-stream\r\nContent-Length: ${data.size}\r\n\r\n"
                            channel.outputStream.apply{write(request.toByteArray());write(data);flush()}
                            val result=channel.inputStream.bufferedReader().readLine().orEmpty()
                            fail(if(result.contains(" 200 "))"Starting camera" else "Recovery interrupted")
                        }finally{upload.close()}
                        return@thread
                    }
                    else->error("Unknown profile")
                }
                streamStart=now()
                authenticated=true
                if(Build.VERSION.SDK_INT>=29 && tls.applicationProtocol=="nestling/1.1")controls.offer(81)
                main.post { if(running) events.profile(hd) }
                thread(name="nestling-mode"){
                    try {
                        while(running){
                            val command=controls.take()
                            if(command<0)break
                            output.write(command)
                        }
                    }catch(_:Exception){fail("Control interrupted")}
                }
                thread(name="nestling-sound"){audio()}
                val info=MediaCodec.BufferInfo()
                var retryAt=0L
                var lastPts=Long.MIN_VALUE
                while(running){
                    val kind=input.readUnsignedByte().toChar()
                    val size=input.readInt()
                    val pts=input.readLong()
                    require(size in 1..1100000 && kind in "AKVM")
                    val bytes=ByteArray(size)
                    input.readFully(bytes)
                    receivedBytes+=size+13L
                    if(kind=='M'){
                        require(size==1 && bytes[0].toInt() in 0..1)
                        alwaysOn=bytes[0].toInt()==1
                        continue
                    }
                    if(kind=='A'){
                        require(size==2560)
                        val block=AudioBlock(bytes,now())
                        lastAudio=block.arrival
                        if(!queue.offer(block)){
                            skippedAudio+=queue.size
                            queue.clear()
                            queue.offer(block)
                        }
                    }else{pictures++;if(kind=='K')syncFrames++}
                    Capture.offer(this,kind,pts,bytes)
                    val s=screen
                    if(target!==s || generation!=resetId){
                        generation=resetId
                        runCatching {decoder?.release()}
                        decoder=null
                        target=s
                        retryAt=0
                        lastPts=Long.MIN_VALUE
                    }
                    if(s==null || !s.isValid || now()<retryAt)continue
                    try {
                        if(decoder==null && kind=='K'){
                            val d=MediaCodec.createDecoderByType("video/avc")
                            decoder=d
                            val fmt=MediaFormat.createVideoFormat("video/avc",if(hd)1920 else 1280,if(hd)1080 else 720)
                            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,1100000)
                            d.configure(fmt,s,null,0)
                            val epoch=generation
                            d.setOnFrameRenderedListener({_,time,_ ->
                                if(running && screen===s && s.isValid && decoder===d && epoch==resetId)events.frame(time,now())
                            },main)
                            d.start()
                        }
                        val d=decoder?:continue
                        if(kind!='A' && pts>lastPts){
                            val idx=d.dequeueInputBuffer(8000)
                            if(idx>=0){
                                d.getInputBuffer(idx)!!.apply {clear();put(bytes)}
                                d.queueInputBuffer(idx,0,size,pts,if(kind=='K')1 else 0)
                                lastPts=pts
                            }else skippedVideo++
                        }
                        while(true){
                            val id=d.dequeueOutputBuffer(info,0)
                            if(id<0)break
                            if(screen===s && generation==resetId)outputs++
                            d.releaseOutputBuffer(id,screen===s && generation==resetId)
                        }
                    }catch(_:Exception){
                        decoderErrors++
                        runCatching { decoder?.release() }
                        decoder=null
                        retryAt=now()+1000
                    }
                }
            }catch(_:SSLHandshakeException){fail("Identity check failed",true)}
            catch(_:Exception){fail(if(authenticated)"Connection lost" else "Check Wi-Fi, address or code")}
            finally {runCatching{decoder?.release()};runCatching{raw.close()}}
        }
    }
    @Volatile private var recovery:Socket?=null
    private fun audio(){
        var player:AudioTrack?=null
        try {
            val fmt=AudioFormat.Builder().setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
            val track=AudioTrack.Builder().setAudioFormat(fmt).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setBufferSizeInBytes(maxOf(20480,AudioTrack.getMinBufferSize(16000,fmt.channelMask,fmt.encoding))).build()
            player=track
            val gate=SoundGate()
            var head=0
            while(running){
                val block=queue.poll(200,TimeUnit.MILLISECONDS)?:continue
                val o=options
                if(now()-block.arrival>400){skippedAudio++;continue}
                val chunks=gate.accept(block.bytes,block.arrival,o)
                lastSamples=block.arrival
                level=gate.level
                expecting=chunks.isNotEmpty()
                if(!expecting || !focused){
                    if(track.playState==AudioTrack.PLAYSTATE_PLAYING){track.pause();track.flush()}
                    continue
                }
                track.setVolume(o.gain)
                if(track.playState!=AudioTrack.PLAYSTATE_PLAYING) track.play()
                for(chunk in chunks)if(running && track.write(chunk,0,chunk.size)!=chunk.size)error("Output")
                val pos=track.playbackHeadPosition
                if(pos!=head && track.playState==AudioTrack.PLAYSTATE_PLAYING)lastPlayed=now()
                head=pos
            }
        }catch(_:Exception){fail("Playback failed")}
        finally {player?.release()}
    }
}
