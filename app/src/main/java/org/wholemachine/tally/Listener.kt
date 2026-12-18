package org.wholemachine.tally

import android.os.SystemClock
import java.util.concurrent.*
import java.util.concurrent.atomic.*
import kotlinx.coroutines.flow.update

// The hot record loop never waits for an inference or a UI frame.
class Listener(private val app:TallyApp,val session:Session,private val service:MeetingService) {
    private val journal=app.meetings
    @Volatile private var brief=session.brief
    private val floor=RoomFloor()
    @Volatile private var speaker:Aura?=null
    @Volatile private var lastSpoken=""
    @Volatile private var echoUntil=0L
    @Volatile private var heardChangeUntil=0L
    @Volatile private var roomAfter=0L
    @Volatile private var speakingTicket=0L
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
    fun partial(s:String){
        if(s.isBlank() || ended || paused)return
        val now=SystemClock.elapsedRealtime()
        if(now<echoUntil && readsLikeEcho(s,lastSpoken))return
        floor.speech(now)
        if(speaker!=null)invalidate()
    }
    fun audio(buffer:ShortArray,n:Int,now:Long){
        if(floor.interrupt(buffer,n,now,events.value.speaking))invalidate()
    }
    @Synchronized fun arrived(ms:Long,s:String) {
        if(ended || s.isBlank())return
        val now=SystemClock.elapsedRealtime()
        if(now<echoUntil && readsLikeEcho(s,lastSpoken))return
        floor.line(now)
        if(events.value.changing && now<heardChangeUntil){
            local{it.copy(direction=(it.direction+" "+s).trim().take(750),interim="")}
            return
        }
        if(busy.get() || speaker!=null)invalidate()
        if(brief.plan.maySpeak && (asksForPrivacy(s) || s.contains("stop talking",true)))mute()
        val m=add(ms,"line",s) ?:return
        local{it.copy(interim="")}
        if(settled(s) && roomReady(brief)){invalidate();return}
        if (paused || events.value.changing || brief.mode!=MeetingMode.CUES || brief.plan.role==Participation.LISTEN ||
            !available || !app.inMeeting(Module.PROMPTER))return
        val reason=trigger(brief,s)
        if(corrected(s) || reason==Trigger.DIRECT)invalidate()
        if(reason==Trigger.OTHER && !useJev && !corrected(s) && brief.focus.isBlank() && brief.plan.initiative!=Initiative.OUTSPOKEN)return
        consider(if(corrected(s) && reason==Trigger.OTHER) Trigger.FOCUS else reason,m)
    }
    @Synchronized fun invalidate(){
        current=fence.invalidate()
        busy.set(false)
        speaker?.cancel()
        speaker=null
        speakingTicket=0L
        fast?.cancel()
        net?.stop()
        local{it.copy(cue=null,question=false,evaluating=false,speaking=false)}
    }
    @Synchronized fun mute(){
        local{it.copy(muted=true)}
        invalidate()
    }
    @Synchronized fun allow(){
        if(!session.brief.plan.maySpeak || !brief.plan.maySpeak || !app.inMeeting(Module.ROOM) ||
            !useJev || app.visibleMeeting!=session.id || events.value.changing)return
        roomAfter=events.value.lines.lastOrNull()?.seq ?:0L
        invalidate()
        local{it.copy(muted=false)}
    }
    @Synchronized fun edit(){
        if(brief.mode!=MeetingMode.CUES)return
        mute()
        heardChangeUntil=0L
        local{it.copy(changing=true,direction="")}
    }
    @Synchronized fun hearChange(){
        if(!events.value.changing || !app.inMeeting(Module.INPUT))return
        heardChangeUntil=SystemClock.elapsedRealtime()+15000L
        local{it.copy(direction="")}
    }
    // A caption is final about a second after its words. Closing at once sent a sentence spoken
    // just before Finish listening to the transcript instead of the change.
    fun endDirection(){heardChangeUntil=minOf(heardChangeUntil,SystemClock.elapsedRealtime()+2000L)}
    @Synchronized fun leaveEditor(){
        heardChangeUntil=0L
        local{it.copy(changing=false,direction="")}
    }
    @Synchronized fun change(focus:String,instruction:String,rate:Initiative,policy:FocusPolicy,listen:Boolean){
        if(!events.value.changing || ended || !app.inMeeting(Module.PROMPTER))return
        if(policy==FocusPolicy.STRICT && focus.isBlank())return
        invalidate()
        matches.clear()
        lastCue=null;lastAt= -100000L;lastAuto= -100000L
        val next=brief.copy(focus=focus.take(750),plan=brief.plan.copy(
            role=if(listen)Participation.LISTEN else if(session.brief.plan.maySpeak)Participation.JOIN else Participation.WHISPER,
            instruction=instruction.take(2500),initiative=rate,scope=policy))
        brief=next
        local{it.copy(session=session.copy(brief=next),muted=true,issue=null)}
        leaveEditor()
        pool.execute {runCatching{journal.reviseFocus(session.id,next.focus)}}
    }
    fun limit() {
        if(!app.inMeeting(Module.WATCH)) {
            useJev=false
            fast?.cancel()
        }
        if(!app.inMeeting(Module.PROMPTER))invalidate()
        if(!app.inMeeting(Module.ROOM) && brief.plan.maySpeak)mute()
    }
    fun manual() {
        if(brief.plan.role==Participation.LISTEN)return
        val line=events.value.lines.lastOrNull{it.kind=="line"}
        if(line==null) { issue("Wait for the first complete line, then try again."); return }
        invalidate()
        consider(Trigger.MANUAL,line)
    }
    private fun book(rate:String,limit:Int):Boolean {
        val minute=SystemClock.elapsedRealtime()/60000
        return bucket.merge(rate+minute,1L){a,b->a+b}!!<=limit
    }
    private fun active(ticket:Long,start:Long) = !ended && !paused && !events.value.closing && !events.value.changing &&
        app.inMeeting(Module.PROMPTER) && fence.live(ticket,SystemClock.elapsedRealtime()-start)

    @Synchronized private fun consider(reason:Trigger,m:Moment) {
        val brief=this.brief
        if(paused || ended || events.value.changing || !app.inMeeting(Module.PROMPTER) || brief.mode!=MeetingMode.CUES)return
        val start=SystemClock.elapsedRealtime()
        val manual=reason==Trigger.MANUAL
        val direct=reason==Trigger.DIRECT || manual
        if(!direct && (start-lastAt<4300L || start-lastAuto<brief.plan.interval))return
        // Model calls stay 1.5 seconds apart. A direct question that comes sooner waits for its turn.
        // Its arrival has already cancelled the earlier call, so dropping it too left no cue at all.
        val due=if(manual)0L else lastCall+1500L
        if(!direct && start<due)return
        if(!busy.compareAndSet(false,true))return
        lastAt=start
        val ticket=fence.invalidate()
        current=ticket
        val history=events.value.lines.filter{it.kind=="line" && it.seq<=m.seq}.takeLast(20)
        val lines=(matches.values.toList()+history).distinctBy{it.seq}.sortedBy{it.seq}
        if(direct)local{it.copy(evaluating=true,question=reason==Trigger.DIRECT)}
        pool.execute {
            try {
                while(SystemClock.elapsedRealtime()<due && active(ticket,start))Thread.sleep(30)
                if(!active(ticket,start))return@execute
                var odds:Map<String,Double>?=null
                val judgeKey=if(useJev && app.inMeeting(Module.WATCH)) app.tape.serviceKey("jev") else null
                val strict=brief.plan.scope==FocusPolicy.STRICT
                if(judgeKey!=null && (!direct || strict) && (strict || start-lastVote>=4300) && votes.get()<360 && book("J",10)){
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
                        if(active(ticket,start) && app.inMeeting(Module.WATCH)) {
                            useJev=false
                            local{it.copy(muted=true,disabled=it.disabled+Module.WATCH+Module.ROOM)}
                            issue("JEV unavailable. Suggestions will stay on the screen.")
                        }
                    }
                }
                if(!candidate(brief,reason,odds) || !active(ticket,start))return@execute
                if(strict && odds==null && watchList(brief).none{focusOverlap(it,m.text)})return@execute
                if(calls.get()>=96 || (!manual && !book("D",5))) {
                    if(manual || calls.get()>=96)issue("Cue budget reached. Captions and recording continue.")
                    return@execute
                }
                val key=app.tape.account() ?: return@execute
                val t=Transport(app.client)
                net=t
                if(!active(ticket,start))return@execute
                lastCall=SystemClock.elapsedRealtime()
                val count=calls.incrementAndGet()
                local{it.copy(evaluating=true,calls=count)}
                val room=!manual && judgeKey!=null && roomReady(brief) && m.seq>roomAfter
                val evidence=if(room)lines.filter{it.seq>roomAfter}.takeLast(12) else lines
                val raw=t.receive(cueFrame(brief,evidence,reason,lastCue,room),key){}
                val choice=parseCue(raw,brief,evidence,lastCue,room)
                if(strict && choice!=null && odds!=null && (odds["watch"+choice.topic] ?:0.0) !in .72..1.0)return@execute
                if(room && choice!=null){
                    contribute(brief,choice,evidence,requireNotNull(judgeKey),ticket,start)
                    return@execute
                }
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

    private fun roomReady(b:Brief):Boolean{
        val s=events.value
        return b.plan.maySpeak && useJev && app.inMeeting(Module.ROOM) && app.inMeeting(Module.WATCH) &&
            app.inMeeting(Module.OUTPUT) && app.visibleMeeting==session.id && s.active && !s.muted &&
            !s.changing && !s.paused && !s.closing && s.session?.id==session.id
    }
    private fun contribute(b:Brief,c:CueChoice,lines:List<Moment>,key:String,ticket:Long,start:Long){
        fun valid()=active(ticket,start) && roomReady(b) &&
            events.value.lines.lastOrNull{it.kind=="line"}?.seq==c.evidence.seq &&
            SystemClock.elapsedRealtime()-start<=9500
        if(!valid() || c.kind!="speak" || votes.get()>=360 || !book("J",10))return
        val api=SpeechApi(app)
        fast=api
        val total=votes.incrementAndGet()
        local{it.copy(votes=total)}
        val result=try{
            api.judged(key,mapOf("recent" to lines.takeLast(4).joinToString("\n"){it.text}.takeLast(1600),
                "proposal" to c.text,"focus" to b.focus),roomChecks())
        }catch(_:Exception){
            if(valid()){
                mute()
                issue("Room check unavailable. Continuing privately.")
            }
            return
        }
        if(!valid() || !canVoice(result,b.plan.scope==FocusPolicy.STRICT))return
        while(valid() && !floor.clear(SystemClock.elapsedRealtime())){
            if(SystemClock.elapsedRealtime()-start>3500)return
            Thread.sleep(60)
        }
        val audio=Aura(app)
        synchronized(this){
            if(!valid())return
            speaker=audio
            speakingTicket=ticket
        }
        try{
            audio.play(c.text){
                synchronized(this){
                    val now=SystemClock.elapsedRealtime()
                    if(!valid() || speakingTicket!=ticket || !floor.clear(now) || events.value.interim.isNotBlank())false
                    else{
                        floor.started(now)
                        lastSpoken=c.text
                        echoUntil=now+17000
                        lastCue=c.text;lastAuto=now
                        val m=add(events.value.ms,"speak",c.text,c.evidence.seq,c.topic)
                        local{it.copy(cue=m,speaking=true,evaluating=false)}
                        true
                    }
                }
            }
        }catch(_:Exception){
            if(valid()){mute();issue("Speech unavailable. Continuing privately.")}
        }finally{
            synchronized(this){
                if(speaker===audio){
                    speaker=null; speakingTicket=0L
                    echoUntil=SystemClock.elapsedRealtime()+1100
                    local{it.copy(speaking=false)}
                }
            }
        }
    }
    fun expire(t:Long) {
        val m=events.value.cue
        if(m!=null && t-m.ms>24000)local{if(it.cue==m)it.copy(cue=null) else it}
    }
    fun halt() {paused=true;heardChangeUntil=0L;invalidate()}
    @Synchronized fun stop(){
        ended=true
        invalidate()
        pool.shutdownNow()
    }
}
