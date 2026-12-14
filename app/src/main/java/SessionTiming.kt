package local.nestling

import nestling.Health

/** Main-thread, elapsed realtime only. One fixed-size summary per monitoring session. */
class SessionTiming(private val start:Long){
    private var firstAudio:Long?=null
    private var firstPicture:Long?=null
    private var resumedAt:Long?=null
    private var resumeDelay:Long?=null
    private var disconnected:Long?=null
    private var recoveryDelay:Long?=null
    private var recoveryLabel=""
    private var wasHealthy=false
    private var alerts=0

    fun requestVideo(wanted:Boolean,at:Long){
        if(!wanted)resumedAt=null
        else if(firstPicture!=null && resumedAt==null)resumedAt=at
    }

    fun frame(at:Long){
        if(firstPicture==null)firstPicture=at-start
        resumedAt?.let{resumeDelay=at-it}
        resumedAt=null
    }

    fun lost(at:Long){
        if(wasHealthy && disconnected==null)disconnected=at
    }

    fun observe(at:Long,h:Health,video:Boolean,playbackReady:Boolean){
        if(firstAudio==null && h.meterAvailable)firstAudio=at-start
        val ready=if(video)h.live else h.meterAvailable && playbackReady && h.warnings.isEmpty()
        if(!ready)return
        wasHealthy=true
        disconnected?.let{
            recoveryDelay=at-it
            recoveryLabel=if(video)"Feed restored" else "Audio data restored"
            disconnected=null
        }
    }

    fun alertRequested(){alerts++}
    private fun duration(ms:Long)="${ms/1000}.${ms%1000/100} s"

    fun summary(at:Long)=listOfNotNull(
        firstAudio?.let{"First audio data · ${duration(it)}"},
        firstPicture?.let{"First picture · ${duration(it)}"},
        resumeDelay?.let{"Last video resume · ${duration(it)}"},
        disconnected?.let{"Recovery pending · ${duration(at-it)}"}
            ?:recoveryDelay?.let{"$recoveryLabel in ${duration(it)}"},
        "Fault tones requested · $alerts"
    ).joinToString("\n")
}
