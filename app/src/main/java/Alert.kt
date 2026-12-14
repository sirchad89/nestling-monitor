package local.nestling

import android.media.*
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread
import kotlin.math.*
import nestling.Mode

fun expectsPlayback(mode:Mode, focused:Boolean, gateOpen:Boolean)=when(mode){
    Mode.ALWAYS -> true
    Mode.ON_SOUND -> !focused || gateOpen
    Mode.MUTED -> false
}

enum class AlertResult(val message:String){
    SILENT("Alert volume is off"),
    FAILED("Alert playback failed. Check sound settings and test again."),
    ADVANCED("Did you hear both tones?")
}

fun alertSamples(volume:Float)=ShortArray(16000){i->
    val t=i%8000
    val fade=min(1.0,min(t,5600-t).coerceAtLeast(0)/300.0)
    (26000*volume*fade*sin(2*PI*(if(i<8000)740 else 988)*i/16000)).toInt().toShort()
}

// Advancing playback is evidence of output progress only. The listener checks audibility.
fun attemptAlert(volume:Float,play:(ShortArray)->Boolean):AlertResult {
    if(volume<=0f)return AlertResult.SILENT
    return try {
        if(play(alertSamples(volume)))AlertResult.ADVANCED else AlertResult.FAILED
    }catch(_:Exception){AlertResult.FAILED}
}

private fun playTones(samples:ShortArray):Boolean{
    val tone=AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        .setAudioFormat(AudioFormat.Builder().setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(16000).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size*2).build()
    try {
        if(tone.write(samples,0,samples.size)!=samples.size)return false
        tone.play()
        repeat(30){
            Thread.sleep(50)
            if(tone.playbackHeadPosition>=13600){
                Thread.sleep(250)
                return true
            }
        }
        return false
    }finally{tone.release()}
}

// Called on the main thread. Block new tests during playback. A real fault always takes priority.
private var activeAlerts=0
fun soundAlert(volume:Float,test:Boolean=false){
    if(test && activeAlerts>0)return
    if(test)State.testMessage="Testing alert…"
    activeAlerts++
    val handler=Handler(Looper.getMainLooper())
    thread(name="nestling-alert"){
        val result=attemptAlert(volume,::playTones)
        handler.post {
            activeAlerts--
            if(test)State.testMessage=result.message
            if(result!=AlertResult.SILENT)State.alertFailed=result==AlertResult.FAILED
        }
    }
}
