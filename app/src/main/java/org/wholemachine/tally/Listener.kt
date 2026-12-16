package org.wholemachine.tally

import android.os.SystemClock
import java.util.concurrent.*
import java.util.concurrent.atomic.*
import kotlinx.coroutines.flow.update

// The hot record loop never waits for an inference or a UI frame.
class Listener(private val app:TallyApp,val session:Session,private val service:MeetingService) {
    private val journal=app.meetings
    private val brief=session.brief
    private val events=app.meeting
    private val fence=CueFence()
    private val pool=Executors.newSingleThreadExecutor()
    private val bucket=ConcurrentHashMap<String,Long>()
    private val matches=ConcurrentHashMap<Int,Moment>()
    private val calls=AtomicInteger()
    private val votes=AtomicInteger()
    private val busy=AtomicBoolean()
    @Volatile private var net:Transport?=null
    @Volatile private var fast:SpeechApi?=null
    @Volatile private var lastCue:String?=null
    @Volatile private var lastAt= -100000L
    @Volatile private var lastVote= -100000L
    @Volatile private var lastCall= -100000L
    @Volatile private var lastAuto= -100000L
    @Volatile private var useJev=brief.judge
    @Volatile private var available=true
    @Volatile private var current:Long=0
    @Volatile var paused=false
    @Volatile var ended=false

    private fun local(f:(MeetingState)->MeetingState) {
        events.update{ if(!ended && it.session?.id==session.id && it.active) f(it) else it }
    }
    fun issue(msg:String) = local { it.copy(issue=msg) }
    @Synchronized fun add(ms:Long,kind:String,words:String,source:Long=0,topic:Int=0):Moment? {
        if(ended)return null
        val m=journal.append(session.id,ms,kind,words,source,topic)
        local{ s->s.copy(lines=(s.lines+m).takeLast(90),marked=s.marked+if(kind=="mark")1 else 0) }
        return m
    }
    fun arrived(ms:Long,s:String) {
        if(ended || s.isBlank())return
        val m=add(ms,"line",s) ?:return
        local{it.copy(interim="")}
        if (paused || brief.mode!=MeetingMode.CUES || !available || !app.inMeeting(Module.PROMPTER))return
        val reason=trigger(brief,s)
        if(corrected(s) || reason==Trigger.DIRECT)invalidate()
        if(reason==Trigger.OTHER && !useJev && !corrected(s))return
        consider(if(corrected(s) && reason==Trigger.OTHER) Trigger.FOCUS else reason,m)
    }
    @Synchronized fun invalidate(){
        current=fence.invalidate()
        busy.set(false)
        fast?.cancel()
        net?.stop()
        local{it.copy(cue=null,question=false,evaluating=false)}
    }
    fun limit() {
        if(!app.inMeeting(Module.WATCH)) {
            useJev=false
            fast?.cancel()
        }
        if(!app.inMeeting(Module.PROMPTER))invalidate()
    }
    fun manual() {
        val line=events.value.lines.lastOrNull{it.kind=="line"}
        if(line==null) { issue("Wait for the first complete line, then try again."); return }
        invalidate()
        consider(Trigger.MANUAL,line)
    }
    private fun book(rate:String,limit:Int):Boolean {
        val minute=SystemClock.elapsedRealtime()/60000
        return bucket.merge(rate+minute,1L){a,b->a+b}!!<=limit
    }
    private fun active(ticket:Long,start:Long) = !ended && !paused && !events.value.closing &&
        app.inMeeting(Module.PROMPTER) && fence.live(ticket,SystemClock.elapsedRealtime()-start)

    @Synchronized private fun consider(reason:Trigger,m:Moment) {
        if(paused || ended || !app.inMeeting(Module.PROMPTER) || brief.mode!=MeetingMode.CUES)return
        val start=SystemClock.elapsedRealtime()
        val manual=reason==Trigger.MANUAL
        val direct=reason==Trigger.DIRECT || manual
        if(!direct && (start-lastAt<4300L || start-lastAuto<13500L))return
        if(!manual && start-lastCall<1500L)return
        if(!busy.compareAndSet(false,true))return
        lastAt=start
        val ticket=fence.invalidate()
        current=ticket
        val history=events.value.lines.filter{it.kind=="line" && it.seq<=m.seq}.takeLast(20)
        val lines=(matches.values.toList()+history).distinctBy{it.seq}.sortedBy{it.seq}
        if(direct)local{it.copy(evaluating=true,question=reason==Trigger.DIRECT)}
        pool.execute {
            try {
                if(!active(ticket,start))return@execute
                var odds:Map<String,Double>?=null
                val judgeKey=if(useJev && !direct && app.inMeeting(Module.WATCH)) app.tape.serviceKey("jev") else null
                if(judgeKey!=null && start-lastVote>=4300 && votes.get()<360 && book("J",10)){
                    lastVote=start
                    val api=SpeechApi(app)
                    fast=api
                    if(!app.inMeeting(Module.WATCH) || !active(ticket,start))return@execute
                    val v=votes.incrementAndGet()
                    local{it.copy(votes=v)}
                    val context=mapOf("name" to brief.name,"recent" to history.dropLast(1).takeLast(3).joinToString(" "){it.text}.takeLast(1000),
                        "newest" to m.text.takeLast(900),"focus" to watchList(brief).mapIndexed{i,u->(i+1).toString()+". "+u}.joinToString("\n"))
                    try {
                        odds=api.judged(judgeKey,context,questions(brief))
                        if(active(ticket,start)) {
                            for(i in 1..3) if((odds["watch$i"]?:0.0)>=.72)matches[i]=m
                        }
                    }catch(_:Exception){
                        if(active(ticket,start) && app.inMeeting(Module.WATCH)) {useJev=false;issue("JEV unavailable. Using local question and topic matching.")}
                    }
                }
                if(!worthy(reason,odds,brief.focus.isNotBlank()) || !active(ticket,start))return@execute
                if(calls.get()>=96 || (!manual && !book("D",5))) {
                    if(manual || calls.get()>=96)issue("Cue budget reached. Captions and recording continue.")
                    return@execute
                }
                val key=app.tape.secret() ?: return@execute
                val t=Transport(app.client)
                net=t
                if(!active(ticket,start))return@execute
                lastCall=SystemClock.elapsedRealtime()
                val count=calls.incrementAndGet()
                local{it.copy(evaluating=true,calls=count)}
                val raw=t.receive(cueFrame(brief,lines,reason,lastCue),key){}
                val choice=parseCue(raw,brief,lines,lastCue)
                synchronized(this) {
                    if(!active(ticket,start))return@synchronized
                    if(choice==null) {
                        if(manual)issue("No new suggestion from this passage.")
                        return@synchronized
                    }
                    val line=add(events.value.ms,choice.kind,choice.text,choice.evidence.seq,choice.topic)?:return@synchronized
                    if(choice.topic>0)matches[choice.topic]=choice.evidence
                    lastCue=choice.text
                    lastAuto=SystemClock.elapsedRealtime()
                    local{it.copy(cue=line,question=false)}
                }
            }catch(e:Exception) {
                if(active(ticket,start)) {
                    issue(if(e is RequestIssue) "Cue unavailable. "+e.human.take(115)
                        else "No usable cue. Recording continues.")
                }
            }finally{
                if(ticket==current) {
                    busy.set(false)
                    local{it.copy(evaluating=false,question=false)}
                }
            }
        }
    }

    fun expire(t:Long) {
        val m=events.value.cue
        if(m!=null && t-m.ms>24000)local{if(it.cue==m)it.copy(cue=null) else it}
    }
    fun halt() {paused=true;invalidate()}
    @Synchronized fun stop(){
        ended=true
        invalidate()
        pool.shutdownNow()
    }
}
