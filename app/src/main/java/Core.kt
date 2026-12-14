package local.nestling

import nestling.Mode
import kotlin.math.*

fun acceptRecovery(response:String, data:ByteArray):Boolean{
    val challenge=response.substringAfter("\r\n\r\n","").trim()
    val digest=java.security.MessageDigest.getInstance("SHA-256").digest(data)
        .joinToString(""){"%02x".format(it.toInt() and 255)}
    return challenge=="NESTLING1 $digest"
}

data class Options(
    val name:String="Nursery", val mode:Mode=Mode.ALWAYS, val gain:Float=.63f,
    val background:Boolean=true, val awake:Boolean=false, val sensitivity:Float=.5f,
    val loss:Boolean=true, val frozen:Boolean=true, val alert:Float=.63f
)

fun validHost(s:String):Boolean {
    val suffix=s.removePrefix("192.168.1.")
    return s.startsWith("192.168.1.") && suffix.toIntOrNull() in 1..254 &&
        suffix.toIntOrNull().toString()==suffix
}

class SoundGate {
    var level=0f
        private set
    private var until=0L
    private var mode=Mode.ALWAYS
    private val lead=ArrayDeque<ByteArray>()
    fun accept(block:ByteArray, at:Long, options:Options):List<ByteArray> {
        require(block.size==2560)
        var energy=0.0
        for (i in block.indices step 2) {
            val sample=(block[i+1].toInt() shl 8) or (block[i].toInt() and 255)
            energy+=sample.toDouble()*sample
        }
        val db=10*log10(max(energy/1280,1.0)/(32768.0*32768))
        level=((db+72)/65).toFloat().coerceIn(0f,1f)
        if(mode!=options.mode){mode=options.mode;until=0;lead.clear()}
        if(mode==Mode.MUTED) return emptyList()
        if(mode==Mode.ALWAYS) return listOf(block)
        if(db>= -28-36*options.sensitivity) until=at+5000
        if(at>=until){
            if(lead.size==5)lead.removeFirst()
            lead.addLast(block)
            return emptyList()
        }
        if(lead.isEmpty())return listOf(block)
        return (lead.toList()+listOf(block)).also { lead.clear() }
    }
}
