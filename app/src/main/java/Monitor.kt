package local.nestling

import android.app.*
import android.content.*
import android.media.*
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.*
import android.view.Surface
import androidx.compose.runtime.*
import nestling.*

object State {
    var service by mutableStateOf<Monitor?>(null)
    var options by mutableStateOf(Options())
    var status by mutableStateOf("Stopped")
    var detail by mutableStateOf("")
    var quality by mutableStateOf("Auto")
    var alwaysOn by mutableStateOf<Boolean?>(null)
    var meter by mutableStateOf<Float?>(null)
    var image by mutableStateOf(false)
    var testMessage by mutableStateOf("")
    var alertFailed by mutableStateOf(false)
    var warning by mutableStateOf("")
    var diagnostics by mutableStateOf("")
    var wantsPicture=false
    fun video(wanted:Boolean){
        if(wantsPicture==wanted)return
        wantsPicture=wanted
        image=false
        service?.display(if(wanted)screen else null)
    }
    var screen:Surface?=null
    fun attach(surface:Surface?){
        screen=surface
        image=false
        service?.display(if(wantsPicture)surface else null)
    }
    fun change(ctx:Context,o:Options){
        options=o
        Local(ctx).update(o)
        service?.update(o)
    }
}

fun warnings(ctx:Context):String {
    val a=ctx.getSystemService(AudioManager::class.java)
    val n=ctx.getSystemService(NotificationManager::class.java)
    return listOfNotNull(
        if(State.alertFailed)AlertResult.FAILED.message else null,
        if(!n.areNotificationsEnabled() || n.getNotificationChannel("listening")?.importance==0)"Notifications off" else null,
        if(a.getStreamVolume(AudioManager.STREAM_ALARM)==0 || State.options.alert==0f)"Alerts silenced" else null,
        if(a.getStreamVolume(AudioManager.STREAM_MUSIC)==0 || State.options.gain==0f)"Listening volume off" else null,
        if(n.currentInterruptionFilter!=NotificationManager.INTERRUPTION_FILTER_ALL)"Check Do Not Disturb" else null,
        if(a.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any{it.type in listOf(3,4,7,8,22,26)})"Check headset routing" else null
    ).joinToString(" · ")
}

class Monitor:Service(){
    private val main=Handler(Looper.getMainLooper())
    private var health=MonitorHealth(::now)
    private var monitoring=false
    private var client:Camera?=null
    fun capture(video:Boolean){client?.let{Capture.begin(applicationContext,it,video)}}
    private var pair=listOf<String>()
    private val retry=RetryDelay()
    private val picture=Picture()
    private val timing=SessionTiming(now())
    private val reminders=Reminders()
    private var attempts=0
    private var rendered=0L
    private var retryAt=0L
    private var lastStats=0L
    private var failure=""
    private var terminal=false
    private var lastNotification=""
    private var lastAudio=0L
    private var lastSamples=0L
    private var focused=false
    private val retryConnection=Runnable {connect()}
    private val networks by lazy { getSystemService(ConnectivityManager::class.java) }
    private val changes=object:ConnectivityManager.NetworkCallback(){
        private var currentWifi:Network?=null
        override fun onLost(network:Network){
            if(State.service!==this@Monitor)return
            if(currentWifi==network)currentWifi=null
            client?.takeIf{it.network==network}?.let{failed(it,"Wi-Fi disconnected",false)}
        }
        override fun onCapabilitiesChanged(network:Network,caps:NetworkCapabilities){
            if(State.service!==this@Monitor || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || currentWifi==network)return
            currentWifi=network
            if(client==null && !terminal && retryAt>0){
                main.removeCallbacks(retryConnection)
                connect()
            }
        }
    }
    private lateinit var wake:PowerManager.WakeLock
    private val audio by lazy {getSystemService(AudioManager::class.java)}
    private val notifications by lazy {getSystemService(NotificationManager::class.java)}
    private val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({change->
            focused=change==AudioManager.AUDIOFOCUS_GAIN
            client?.focused=focused
        },main).build()

    override fun onBind(i:Intent?)=null
    override fun onStartCommand(i:Intent?,flags:Int,id:Int):Int{
        if(i?.action=="stop"){stopSelf();return START_NOT_STICKY}
        if(State.service!=null)return START_NOT_STICKY
        notifications.createNotificationChannel(NotificationChannel("listening","Monitoring",NotificationManager.IMPORTANCE_LOW))
        startForeground(7,notification("Connecting"))
        val local=Local(this)
        pair=local.pair()?:run {stopSelf();return START_NOT_STICKY}
        State.service=this
        State.options=local.read()
        State.quality="Auto"
        State.status="Connecting"
        wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Nestling:media")
        wake.acquire()
        update(State.options)
        display(if(State.wantsPicture)State.screen else null)
        runCatching { networks.registerDefaultNetworkCallback(changes,main) }
        connect()
        tick()
        return START_NOT_STICKY
    }
    private fun notification(text:String):Notification{
        val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val home=PendingIntent.getActivity(this,0,Intent(this,Home::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),flags)
        val stop=PendingIntent.getService(this,1,Intent(this,Monitor::class.java).setAction("stop"),flags)
        return Notification.Builder(this,"listening").setSmallIcon(R.drawable.nest)
            .setContentTitle("Nestling").setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(home)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,android.R.drawable.ic_media_pause),"Stop",stop).build()).build()
    }
    fun update(o:Options){
        client?.options=o
        health.mode=o.mode
        if(o.mode==Mode.MUTED){
            audio.abandonAudioFocusRequest(focus)
            focused=false
        }else if(!focused)resumeListening()
        client?.focused=focused
    }
    fun resumeListening(){
        if(!focused && State.options.mode!=Mode.MUTED){
            focused=audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            client?.focused=focused
        }
    }
    fun display(s:Surface?){
        val t=now()
        if(picture.wanted!=State.wantsPicture)timing.requestVideo(State.wantsPicture,t)
        picture.request(State.wantsPicture,t)
        if(picture.wanted){
            health.invalidateFrame()
            health.resumeVideo()
            if(monitoring && (picture.returning || State.status=="Live"))State.status="Resuming video"
        }else health.suspendVideo()
        client?.display(s)
    }
    fun frame(pts:Long,at:Long){
        if(health.videoFrame(pts,at)){
            timing.frame(at)
            picture.rendered(at)
            rendered++
        }
    }
    fun restoring(){failure="Restoring camera software"}
    fun requestMode(always:Boolean){client?.requestMode(always)}
    fun profile(hd:Boolean){
        if(!monitoring){
            monitoring=true
            health=MonitorHealth(::now)
            health.mode=State.options.mode
            if(!picture.wanted)health.suspendVideo()
        }
        rendered=0
        State.quality=if(hd)"1080p" else "720p"
        failure=""
    }
    private fun connect(){
        if(State.service!==this || terminal || client!=null)return
        val c=Camera(this,main,this)
        client=c
        c.options=State.options
        c.focused=focused
        retryAt=0L
        attempts++
        c.display(if(picture.wanted)State.screen else null)
        c.start(pair)
    }
    fun failed(c:Camera,reason:String,fatal:Boolean){
        if(client!==c)return
        c.close()
        client=null
        State.alwaysOn=null
        terminal=fatal
        failure=reason
        timing.lost(now())
        health.reconnect()
        State.image=false
        State.meter=null
        State.status=if(fatal)reason else "Reconnecting"
        if(!fatal){
            val wait=retry.take()
            retryAt=now()+wait
            main.postDelayed(retryConnection,wait)
        }
    }
    private fun tick(){
        if(State.service!==this)return
        val t=now()
        val c=client
        State.alwaysOn=c?.alwaysOn
        if(c!=null && c.lastAudio>lastAudio){
            lastAudio=c.lastAudio
            health.audioPacket(lastAudio)
        }
        if(c!=null && c.lastSamples>lastSamples){
            lastSamples=c.lastSamples
            health.decodedSamples(lastSamples)
        }
        val expected=c?.authenticated==true && expectsPlayback(State.options.mode,focused,c.expecting)
        val playing=focused && c!=null && c.lastPlayed>0 && t-c.lastPlayed<750
        health.playback(expected,playing)
        val h=health.poll()
        val video=picture.wanted
        if(monitoring)timing.observe(t,h,video,!expected || playing)
        val staleAudio=Fault.AUDIO_LOST in h.warnings
        val staleVideo=Fault.VIDEO_FROZEN in h.warnings
        State.image=h.showFrame && video && c!=null
        if(!State.image || staleAudio || staleVideo)Capture.stop(c)
        State.meter=if(h.meterAvailable)c?.level else null
        val status=when {
            terminal->failure
            !monitoring && failure=="Restoring camera software"->"Restoring"
            !monitoring && failure.isNotBlank()->"Reconnecting"
            !monitoring->"Connecting"
            staleAudio->"Audio lost"
            Fault.PLAYBACK_INTERRUPTED in h.warnings->"Playback interrupted"
            failure.isNotBlank()->"Reconnecting"
            video && !h.showFrame->picture.label(staleVideo)
            h.live->"Live"
            !video && h.meterAvailable && !expected && State.options.mode==Mode.MUTED->"Muted"
            !video && h.meterAvailable && (!expected || playing)->"Audio only"
            else->"Connecting"
        }
        if(h.live || status=="Audio only" || status=="Muted")retry.reset()
        State.status=status
        State.detail=listOfNotNull(
            if(failure!="" && !terminal)failure else null,
            if(!monitoring)"Monitoring has not started" else null,
            if(retryAt>t)"Retry in ${(retryAt-t+999)/1000}s" else null,
            if(monitoring && staleAudio)age("Audio",minOf(lastAudio,lastSamples),t) else null,
            if(monitoring && staleVideo)picture.detail(t) else null,
            if(status=="Resuming video" && h.meterAvailable && expected && focused && c.lastPlayed>0 && t-c.lastPlayed<750)"Audio playing" else null,
            if(expected && !focused)"Audio focus lost" else null
        ).joinToString(" · ")
        if(monitoring && reminders.due(t,h.alarms,State.options)){
            if(State.options.alert>0f)timing.alertRequested()
            soundAlert(State.options.alert)
        }
        if(c?.authenticated==true && video && staleVideo && State.screen?.isValid==true && picture.needsReset(t)){
            // Rebuild just this decoder and request a fresh sync frame. Do not reset fault timers.
            if(c.outputs>0 && picture.last>0L)c.resetVideo()
        }
        if(t-lastStats>=1000){
            val connection=if(c?.authenticated==true){
                val elapsed=(t-c.streamStart).coerceAtLeast(1)
                val stream=if(video)"${rendered} frames rendered" else "Video paused"
                "Connected ${elapsed/1000}s · ${c.receivedBytes*8/elapsed} kb/s average\n$stream\nVideo packets ${c.pictures} · Sync ${c.syncFrames}\nDecoder output ${c.outputs} · Errors ${c.decoderErrors}\nSurface ${if(c.screen?.isValid==true)"ready" else "absent"}\nSkipped at input · ${c.skippedVideo} pictures, ${c.skippedAudio} audio blocks\nReconnect attempts · ${attempts-1}"
            }else "Reconnect attempts · ${(attempts-1).coerceAtLeast(0)}"
            State.diagnostics=connection+"\n"+timing.summary(t)
            lastStats=t
        }
        val label=(if(State.alertFailed)"Alert playback failed · " else "")+status+" · "+when(State.options.mode){Mode.ALWAYS->"Always";Mode.ON_SOUND->"On sound";Mode.MUTED->"Muted"}
        if(label!=lastNotification){
            notifications.notify(7,notification(label))
            lastNotification=label
        }
        main.postDelayed({tick()},200)
    }
    private fun age(kind:String,last:Long,t:Long)=if(last==0L)"$kind unavailable" else "$kind · ${(t-last)/1000}s ago"
    override fun onDestroy(){
        runCatching { networks.unregisterNetworkCallback(changes) }
        main.removeCallbacksAndMessages(null)
        client?.close()
        audio.abandonAudioFocusRequest(focus)
        if(::wake.isInitialized && wake.isHeld)wake.release()
        State.service=null
        State.alwaysOn=null
        State.image=false
        State.status="Stopped"
        State.detail=""
        State.diagnostics=""
        State.meter=null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
