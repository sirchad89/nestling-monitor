package local.nestling

import nestling.*

/** A video subscription starts at a sync frame. Only a previously rendered picture can freeze. */
class Picture {
    var wanted=false
        private set
    var since=0L
        private set
    var last=0L
        private set
    var returning=false
        private set
    private var seen=false
    private var nextReset=0L

    fun request(show:Boolean,at:Long){
        if(wanted==show)return
        wanted=show
        returning=show && seen
        last=0
        since=at
        nextReset=at+6000
    }
    fun rendered(at:Long){
        if(!wanted)return
        last=at
        seen=true
        returning=false
        nextReset=at+6000
    }
    fun needsReset(at:Long):Boolean{
        if(!wanted || at<nextReset)return false
        nextReset=at+12000
        return true
    }
    fun label(warn:Boolean):String {
        if(!wanted)return "Audio only"
        if(last>0L)return if(warn)"Video frozen" else "Connecting"
        if(warn && !returning)return "Waiting for video"
        return if(returning)"Resuming video" else "Starting video"
    }
    fun detail(at:Long):String = if(last>0L)"Last picture ${(at-last)/1000}s ago"
        else "Waiting for a fresh frame · ${(at-since)/1000}s"
}

/** Keep fault reminders separate from the listening gate and its volume. */
class Reminders {
    private var next=0L
    fun due(at:Long,alarms:Set<Fault>,options:Options):Boolean{
        val enabled=alarms.any {if(it==Fault.VIDEO_FROZEN)options.frozen else options.loss}
        if(!enabled){next=0;return false}
        if(at<next)return false
        next=at+15000
        return true
    }
}

class RetryDelay {
    private var seconds=1
    fun take():Long=(seconds*1000L).also{seconds=minOf(16,seconds*2)}
    fun reset(){seconds=1}
}
