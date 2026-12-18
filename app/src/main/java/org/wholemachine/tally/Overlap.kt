package org.wholemachine.tally

import android.os.SystemClock
import kotlin.math.*
import java.util.concurrent.atomic.AtomicBoolean

private fun normalized(s:String)=s.lowercase().replace(Regex("[^\\p{L}\\p{N}']+")," ").trim()
private val pauseCue=Regex("""^(?:(?:oh|hey|tally|but|uh|um|ok|okay|please|no) )*(?:wait|hold on|hang on|one second|pause|stop|let me|actually|sorry to interrupt|just a second|can i interrupt)\b""")
private val fillers=setOf("mm","mhm","mhmm","mm hm","mm hmm","hmm","uh huh","yeah","yes","ok","okay","right","i see","got it","sure","ah","oh","um","uh")
// Nothing but acknowledgments, however many: "Yeah, okay" and "Mm-hmm. Right. Yeah."
private val acknowledged=Regex("(?:(?:"+fillers.sortedByDescending{it.length}.joinToString("|")+")(?: |$))+")
fun pauseOnly(text:String)=normalized(text).replace(Regex("""\b(?:oh|hey|tally|but|uh|um|ok|okay|please|wait|hold on|hang on|one second|pause|stop|just a second)\b"""),"").isBlank()

// One Nova socket hears the whole reply, so its text still carries every acknowledgment already let pass.
// Only the words after those are being said now: "Yeah." then "Okay." then "Right." is three acknowledgments,
// not three words of interruption, and a "wait" after a "yeah" is still a "wait".
fun spokenAfter(text:String,passed:String):String {
    val all=normalized(text)
    val old=normalized(passed)
    return if(old.isNotEmpty() && (all==old || all.startsWith("$old ")))all.drop(old.length).trim() else all
}

enum class Floor { IGNORE, MAYBE, GIVE }
fun floor(words:String,reply:String):Floor {
    val s=normalized(words)
    if(s.isBlank() || acknowledged.matches(s))return Floor.IGNORE
    val spoken=normalized(reply)
    val parts=s.split(" ")
    val cue=pauseCue.containsMatchIn(s)
    if(spoken.isNotEmpty() && " $spoken ".contains(" $s "))return Floor.IGNORE
    if(cue || s=="no" || s=="excuse me") return Floor.GIVE
    if(parts.size>=3){
        // A few recognition substitutions should not let TTS talk to itself.
        val known=spoken.split(" ").toSet()
        if(parts.count{it in known} >= parts.size*.80)return Floor.IGNORE
        return Floor.GIVE
    }
    return Floor.MAYBE
}

/** Optional overlap. This mic + Nova socket only starts within an explicitly
 * enabled spoken exchange. It has a finite listening tail, never runs in the
 * ordinary wake detector, and cannot by itself append model input. */
class Overlap(
    private val app:TallyApp,private val key:String,private val speaker:LiveSpeaker,
    private val pause:Double,private val display:(String)->Unit
) {
    @Volatile private var monitor:Mic?=null
    @Volatile private var listen:LiveAsr?=null
    @Volatile private var cancelled=false
    @Volatile private var endAt=Long.MAX_VALUE
    @Volatile private var answer=""
    @Volatile private var heard=""
    @Volatile private var passed=""
    @Volatile private var lastChange=0L
    @Volatile private var captured:String?=null
    @Volatile var failure=false
        private set
    private val interrupted=AtomicBoolean(false)
    private val asked=AtomicBoolean(false)
    private val judge=SpeechApi(app)
    @Volatile private var checking=true
    // Ambiguity gets at most one overlapping JEV call per reply. Clear stops
    // take the local path. Stale classifications cannot stop a later turn.
    private fun checkShortPhrase(partial:String) {
        if(partial.length<3 || cut || cancelled || !app.allows(Module.SPOKEN_CHECK) ||
            !asked.compareAndSet(false,true))return
        val start=SystemClock.elapsedRealtime()
        Thread({
            val wants=runCatching {judge.wantsFloor(partial)}.getOrDefault(false)
            if(wants && !cancelled && checking && !cut && heard==partial && app.allows(Module.SPOKEN_CHECK)
                && SystemClock.elapsedRealtime()-start<=1400L)yieldNow()
        },"TallyIntent").start()
    }
    val cut get()=interrupted.get()
    private val thread=Thread({run()},"TallyOverlap")
    fun start(){thread.start()}
    fun answering(full:String){answer=full}
    fun yieldNow() {
        if (interrupted.compareAndSet(false,true)) {
            speaker.cancel()
            lastChange=SystemClock.elapsedRealtime()
            display(heard)
        }
    }
    fun finish():String? {
        endAt=SystemClock.elapsedRealtime()+if(cut)8000 else 5500
        thread.join(106000L)
        if (thread.isAlive)cancel()
        return captured
    }
    fun cancel(){
        cancelled=true
        judge.cancel()
        listen?.cancel()
        runCatching {monitor?.stop()}
        thread.interrupt()
    }
    private fun run() {
        val began=SystemClock.elapsedRealtime()
        try {
            val input=app.microphone(true)
            monitor=input
            if(cancelled)return
            input.start()
            val stream=LiveAsr(app,key){ text ->
                if(!cancelled){
                    val now=SystemClock.elapsedRealtime()
                    val said=spokenAfter(text,passed)
                    val pick=floor(said,answer)
                    if(pick==Floor.IGNORE && !cut) {if(said.isEmpty() || acknowledged.matches(said))passed=text;heard="";speaker.duck(false)}
                    else {
                        heard=text;lastChange=now
                        if(pick==Floor.MAYBE && endAt==Long.MAX_VALUE)checkShortPhrase(text)
                        if(pick==Floor.GIVE || (endAt!=Long.MAX_VALUE && pick!=Floor.IGNORE))yieldNow()
                        if(cut)display(text)
                    }
                }
            }
            listen=stream
            var noise=160.0
            var loud=0
            var quiet=0
            var lowered=0L
            var lastLower=0L
            val s=ShortArray(640)
            while(!cancelled){
                val n=input.read(s)
                if(n<=0)break
                val now=SystemClock.elapsedRealtime()
                val rms=sqrt((0 until n).sumOf{ s[it].toDouble()*s[it] }/n)
                val voiced=rms>max(240.0,noise*2.5)
                noise=.989*noise+.011*min(rms,1350.0)
                loud=if(voiced)loud+n else 0
                quiet=if(voiced)0 else quiet+n
                if(!cut && speaker.started && loud>=RATE*.10 && now-lastLower>1300){
                    // Local energy gets first say. No remote call is required to attenuate.
                    speaker.duck(true)
                    lowered=now
                    lastLower=now
                }
                if(lowered!=0L && now-lowered>650){speaker.duck(false);lowered=0L}
                stream.feed(s,n)
                val elapsed=now-lastChange
                if(cut && heard.isNotBlank() && !pauseOnly(spokenAfter(heard,passed)) &&
                    quiet>=RATE*pause && elapsed>=420)break
                if(now>=endAt && (!cut || elapsed>maxOf(2000L,(pause*1000).toLong())) &&
                    (quiet>=RATE*.7 || heard.isBlank() || now>=endAt+6000)) break
                if (now-began>180000L)break
            }
            if(cancelled)return
            input.stop()
            val line=removeWake(stream.finish())
            val fresh=spokenAfter(line,passed)
            if(!cancelled && fresh.isNotBlank() && !pauseOnly(fresh) &&
                (cut || floor(fresh,answer)!=Floor.IGNORE)) captured=line
        }catch(_:Exception) { if(!cancelled) failure=true }
        finally {
            checking=false
            judge.cancel()
            runCatching {monitor?.stop()};runCatching {monitor?.release()}
            listen?.release()
            if(!cut)speaker.duck(false)
        }
    }
}
