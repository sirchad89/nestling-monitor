package nestling

enum class Mode { ALWAYS, ON_SOUND, MUTED }
enum class Fault { AUDIO_LOST, VIDEO_FROZEN, PLAYBACK_INTERRUPTED }
data class Health(
    val live: Boolean, val showFrame: Boolean, val meterAvailable: Boolean,
    val audioAgeMs: Long?, val videoAgeMs: Long?, val mode: Mode,
    val warnings: Set<Fault>, val alarms: Set<Fault>, val newlyRaised: Set<Fault>
)

/** Single-threaded. Supply elapsed realtime in ms. Create a new instance on explicit start.
 * Feed only current-session packets and decoded samples. Poll even during network outages.
 * Playback callbacks describe actual output when requested, independent of incoming audio.
 */
class MonitorHealth(private val now: () -> Long) {
    var mode = Mode.ALWAYS
    private val start = now()
    private var packet: Long? = null
    private var samples: Long? = null
    private var frame: Long? = null
    private var pts: Long? = null
    private var videoSince: Long? = start
    private var interrupted: Long? = null
    private var active = emptySet<Fault>()

    fun audioPacket(at:Long = now()) { packet = at }
    fun decodedSamples(at:Long = now()) { samples = at } // zero amplitude still counts
    fun playback(expected: Boolean, playing: Boolean) {
        interrupted = if (expected && !playing) interrupted ?: now() else null
    }
    fun videoFrame(presentationUs: Long, at:Long = now()):Boolean {
        if (videoSince != null && presentationUs > (pts ?: Long.MIN_VALUE)) {
            pts = presentationUs
            frame = at
            return true
        }
        return false
    }
    // A replacement or invalid Surface must not postpone an ongoing video outage.
    fun invalidateFrame() {
        videoSince = frame ?: videoSince
        frame = null
        pts = null
    }
    fun suspendVideo() {
        videoSince = null
        frame = null
        pts = null
        active = active - Fault.VIDEO_FROZEN
    }
    fun resumeVideo() { if (videoSince == null) videoSince = now() }

    // Drop stale data immediately. Preserve outage deadlines and alarms across retries.
    fun reconnect() {
        packetDeadline = packet ?: packetDeadline
        sampleDeadline = samples ?: sampleDeadline
        invalidateFrame()
        packet = null
        samples = null
    }
    private var packetDeadline = start
    private var sampleDeadline = start

    fun poll(): Health {
        val t = now()
        val audioAge = packet?.let { p -> samples?.let { t - minOf(p, it) } }
        val videoAge = frame?.let { t - it }
        val ages = mutableMapOf(
            Fault.AUDIO_LOST to (t - minOf(packet ?: packetDeadline, samples ?: sampleDeadline))
        )
        videoSince?.let { ages[Fault.VIDEO_FROZEN] = t - (frame ?: it) }
        interrupted?.let { ages[Fault.PLAYBACK_INTERRUPTED] = t - it }
        val warnings = ages.filterValues { it >= 3000 }.keys.toSet()
        val alarms = ages.filterValues { it >= 5000 }.keys.toSet()
        val freshAudio = audioAge != null && audioAge < 3000
        val freshVideo = videoAge != null && videoAge < 3000
        val result = Health(freshAudio && freshVideo && interrupted == null,
            freshVideo, freshAudio, audioAge, videoAge, mode, warnings, alarms, alarms - active)
        active = alarms
        return result
    }
}
