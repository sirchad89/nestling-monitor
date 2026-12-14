package local.nestling

// One per camera connection. Access under the same lock as live queue handoff.
internal class History(private val limit:Int=16*1024*1024){
    private val packets=ArrayDeque<Packet>()
    private var bytes=0
    private var nextKey=-1
    fun clear(){
        packets.clear()
        nextKey=-1
        bytes=0
    }
    private fun advance(){
        if(nextKey<0){clear();return}
        repeat(nextKey){bytes-=packets.removeFirst().data.size}
        nextKey=-1
    }
    fun add(p:Packet){
        if(p.kind=='K' && packets.isNotEmpty()){
            if(nextKey>=0)advance()
            nextKey=packets.size
        }
        if(packets.isEmpty() && p.kind!='K')return
        packets.addLast(p)
        bytes+=p.data.size
        // Retain a short overlap so tapping just after a sync frame still gets a lead-in.
        if(nextKey>=0 && p.time-packets[nextKey].time>=1_000_000L)advance()
        while(packets.isNotEmpty() && (bytes>limit || packets.size>1600 ||
                p.time-packets.first().time>25_000_000L))advance()
    }
    fun snapshot()=ArrayDeque(packets)
}
