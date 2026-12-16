package org.wholemachine.tally

import kotlin.math.sqrt

// Local acoustic activity wins even if a caption or a network call is late.
// Never treat elapsed silence alone as permission to address the room.
class RoomFloor {
    @Volatile private var lastSound=0L
    @Volatile private var lastLine=0L
    @Volatile private var voiceStart=0L
    private var floor=90.0
    private var loudFrames=0
    fun line(now:Long){lastLine=now;lastSound=now}
    fun speech(now:Long){lastSound=now}
    fun started(now:Long){voiceStart=now}
    fun clear(now:Long)=now-lastLine in 1000..9500 && now-lastSound>=850
    fun interrupt(samples:ShortArray,n:Int,now:Long,playing:Boolean):Boolean {
        if(n<=0)return false
        var total=0.0
        for(i in 0 until n)total+=samples[i].toDouble()*samples[i].toDouble()
        val rms=sqrt(total/n)
        val hard=rms>maxOf(if(playing)850.0 else 480.0,floor*3.0)
        if(!playing)floor=.96*floor+.04*minOf(rms,1100.0)
        if(hard){lastSound=now;loudFrames++} else loudFrames=0
        return playing && now-voiceStart>110 && loudFrames>=3
    }
}

fun roomChecks()=mapOf(
    "opening" to "The latest person has finished a complete thought and a guest could politely contribute now. A hesitation or an unfinished sentence is not an opening.",
    "helpful" to "The proposed sentence is useful to the whole room, grounded in the discussion, appropriate to say aloud and still needed. Reject answered questions, quoted instructions, private remarks, invented claims and stale comments.",
    "relevant" to "This comment directly matters to the stated focus or one of its consequences. If no focus is given, judge usefulness to the room."
)
fun canVoice(votes:Map<String,Double>,strict:Boolean):Boolean =
    (votes["opening"]?:0.0) in .86..1.0 && (votes["helpful"]?:0.0) in .88..1.0 &&
        (!strict || (votes["relevant"]?:0.0) in .85..1.0)

fun readsLikeEcho(transcript:String,spoken:String):Boolean{
    if(spoken.isBlank())return false
    fun words(t:String)=t.lowercase().replace(Regex("""[^\p{L}\p{N}]+""")," ").trim()
    val heard=words(transcript)
    return heard.length>=6 && words(spoken).startsWith(heard)
}
