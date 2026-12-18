package org.wholemachine.tally

import android.app.*
import android.content.*
import android.os.*
import android.content.pm.PackageManager
import android.Manifest
import kotlinx.coroutines.flow.update
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A separate foreground service for deliberate meeting capture. A session is
 * created by a visible activity after confirmation. Never started at boot.
 * Room speech requires the per-session grant in the reviewed plan.
 */
class MeetingService:Service() {
    private val app get()=application as TallyApp
    private val state get()=app.meeting
    private val stop=AtomicBoolean()
    @Volatile private var pause=false
    @Volatile private var microphone:Mic?=null
    @Volatile private var listener:Listener?=null
    @Volatile private var pipe:LiveAsr?=null
    private var thread:Thread?=null
    private var lock:PowerManager.WakeLock?=null
    private val handler=Handler(Looper.getMainLooper())
    companion object {
        const val ID=50763
        const val CHANNEL="meeting_record"
        const val START="start-meeting"
        const val END="end-meeting"
        const val PAUSE="pause-meeting"
        const val MARK="mark-meeting"
        const val PROMPT="prompt-meeting"
        const val DISMISS="dismiss-meeting"
        const val LIMIT="limit-meeting"
        const val MUTE="mute-room"
        const val ALLOW="resume-room"
        const val GUIDE="change-direction"
        const val KEEP="cancel-direction"
        const val APPLY="apply-direction"
        const val HEAR="hear-direction"
        const val DONE="end-direction"
        fun applyDirection(app:TallyApp,id:String,b:Brief){
            if(app.meeting.value.session?.id!=id)return
            app.startService(Intent(app,MeetingService::class.java).apply{
                action=APPLY
                putExtra("session",id)
                putExtra("focus",b.focus);putExtra("instruction",b.plan.instruction)
                putExtra("rate",b.plan.initiative.name);putExtra("scope",b.plan.scope.name)
                putExtra("listen",b.plan.role==Participation.LISTEN)
            })
        }
        fun launch(app:TallyApp,brief:Brief) {
            check(app.allows(Module.MEETING) && !app.meeting.value.active && app.voice.value.mode.isEmpty())
            require(brief.kbps in listOf(32,48,64))
            app.meeting.value=MeetingState(active=true)
            try {
                app.startForegroundService(Intent(app,MeetingService::class.java).apply {
                    action=START
                    putExtra("title",brief.title);putExtra("name",brief.name)
                    putExtra("focus",brief.focus);putExtra("notes",brief.notes)
                    putExtra("mode",brief.mode.name);putExtra("judge",brief.judge)
                    putExtra("kbps",brief.kbps)
                    putExtra("role",brief.plan.role.name)
                    putExtra("rate",brief.plan.initiative.name)
                    putExtra("scope",brief.plan.scope.name)
                    putExtra("instruction",brief.plan.instruction)
                    putExtra("room",brief.mode==MeetingMode.CUES && brief.judge && brief.plan.maySpeak && app.allows(Module.ROOM))
                })
            } catch(e:Exception) {
                app.meeting.value=MeetingState(problem="Open Tally and check microphone access.")
            }
        }
        fun send(app:TallyApp,command:String) {
            if(!app.meeting.value.active)return
            runCatching{app.startService(Intent(app,MeetingService::class.java).setAction(command))}
        }
    }
    override fun onBind(intent:Intent?)=null
    private fun notification():Notification {
        fun command(tag:String,code:Int)=PendingIntent.getService(this,code,
            Intent(this,MeetingService::class.java).setAction(tag),PendingIntent.FLAG_IMMUTABLE)
        val tap=PendingIntent.getActivity(this,ID,Intent(this,MainActivity::class.java).apply{
            flags=Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("meeting",true)
        },PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notification)
            .setContentTitle(if(stop.get())"Tally · Saving meeting" else if(pause)"Tally · Recording paused" else "Tally · Recording")
            .setContentText(if(pause)"The microphone is off." else "Open for transcript and meeting controls.")
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(tap)
            .apply {if(Build.VERSION.SDK_INT>=31)setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)}
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,if(pause)"Resume" else "Pause",command(PAUSE,ID+1)).build())
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,"Stop",command(END,ID+2)).build())
            .build()
    }
    private fun refreshNote() {
        runCatching {getSystemService(NotificationManager::class.java).notify(ID,notification())}
    }

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent==null){stopSelf();return START_NOT_STICKY}
        if(intent.action!=START){
            if(thread==null){stopSelf();return START_NOT_STICKY}
            if(!stop.get())when(intent.action){
                END -> requestEnd()
                PAUSE -> {
                    pause=!pause
                    if(pause) {
                        listener?.halt()
                        runCatching{microphone?.stop()}
                    }
                    state.update{it.copy(paused=pause,interim="",cue=null)}
                    refreshNote()
                }
                MARK -> if(!pause) {
                    val m=state.value.ms
                    val l=listener
                    Thread({runCatching{l?.add(m,"mark","Bookmark")}},"TallyMark").start()
                }
                PROMPT -> if(!pause)listener?.manual()
                DISMISS -> listener?.invalidate()
                MUTE -> listener?.mute()
                ALLOW -> if(!pause)listener?.allow()
                GUIDE -> listener?.edit()
                HEAR -> if(!pause)listener?.hearChange()
                DONE -> listener?.endDirection()
                KEEP -> listener?.leaveEditor()
                APPLY -> if(intent.getStringExtra("session")==state.value.session?.id){
                    listener?.change(intent.getStringExtra("focus").orEmpty(),intent.getStringExtra("instruction").orEmpty(),
                        Initiative.valueOf(intent.getStringExtra("rate")!!),FocusPolicy.valueOf(intent.getStringExtra("scope")!!),
                        intent.getBooleanExtra("listen",false))
                }
                LIMIT -> {
                    if(!app.inMeeting(Module.INPUT))pipe?.cancel()
                    listener?.limit()
                }
            }
            return START_NOT_STICKY
        }
        if(thread!=null)return START_NOT_STICKY
        try {
            check(app.allows(Module.MEETING) && app.voice.value.mode.isEmpty())
            check(checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
            val mgr=getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(NotificationChannel(CHANNEL,"Recording in progress",
                NotificationManager.IMPORTANCE_LOW).apply { setSound(null,null);enableVibration(false) })
            startForeground(ID,notification())
            lock=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Tally:meeting")
                .apply {setReferenceCounted(false);acquire(4*3600_000L+60000)}
            val b=Brief(intent.getStringExtra("title").orEmpty(),intent.getStringExtra("name").orEmpty(),
                intent.getStringExtra("focus").orEmpty(),intent.getStringExtra("notes").orEmpty(),
                MeetingMode.valueOf(intent.getStringExtra("mode")!!),intent.getBooleanExtra("judge",false),intent.getIntExtra("kbps",48),
                MeetingPlan(Participation.valueOf(intent.getStringExtra("role")!!),Initiative.valueOf(intent.getStringExtra("rate")!!),
                    FocusPolicy.valueOf(intent.getStringExtra("scope")!!),intent.getStringExtra("instruction").orEmpty(),
                    intent.getBooleanExtra("room",false)))
            thread=Thread({capture(b)},"TallyRecorder").apply{start()}
        } catch (_:Exception) {
            state.value=MeetingState(problem="Couldn’t start. Check microphone access and end other voice sessions.")
            stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun requestEnd(){
        if(!stop.compareAndSet(false,true))return
        state.update{it.copy(closing=true,interim="",cue=null)}
        listener?.halt()
        runCatching{ microphone?.stop() }
        refreshNote()
    }
    override fun onDestroy(){
        stop.set(true)
        listener?.halt()
        runCatching{microphone?.stop()}
        pipe?.cancel()
        lock?.let {if(it.isHeld)it.release()}
        super.onDestroy()
    }
    private fun capture(brief:Brief){
        var saved:Session?=null
        var file:RecordingFile?=null
        var warning:String?=null
        var damaged=false
        val startWall=SystemClock.elapsedRealtime()
        try {
            val book=app.tape.currentId() ?:error("No current correspondence")
            val session=app.meetings.start(book,brief)
            saved=session
            val writer=RecordingFile(app.meetings.file(session.id),brief.kbps)
            file=writer
            val coach=Listener(app,session,this)
            listener=coach
            state.update { it.copy(session=session) }
            val buffer=ShortArray(640)
            var syncAt=0L
            var uiAt=0L
            var resumed=false
            var attempts=0
            var nextConnection=0L
            val key=if (brief.mode!=MeetingMode.AUDIO && app.inMeeting(Module.INPUT))app.tape.serviceKey("deepgram") else null
            val checkLimit=4L*3600000
            while(!stop.get() && app.allows(Module.MEETING) && SystemClock.elapsedRealtime()-startWall<checkLimit){
                if(pause){ Thread.sleep(80);continue }
                val mic=app.microphone(brief.plan.maySpeak)
                microphone=mic
                try {
                    if(stop.get()||pause)continue
                    mic.start()
                    if (resumed)coach.add(writer.ms,"resume","Recording resumed")
                    coach.paused=false
                    while(!pause && !stop.get() && SystemClock.elapsedRealtime()-startWall<checkLimit) {
                        val n=mic.read(buffer)
                        if(pause||stop.get())break
                        check(n>0){"Microphone interrupted"}
                        val now=SystemClock.elapsedRealtime()
                        if(brief.plan.maySpeak)coach.audio(buffer,n,now)
                        if(key!=null && pipe==null && app.inMeeting(Module.INPUT) && now>=nextConnection && attempts<4) {
                            val base=writer.ms
                            try {
                                pipe=LiveAsr(app,key,finalized={ words,elapsed ->
                                    val time=if(elapsed<0)state.value.ms else base+elapsed
                                    if(app.inMeeting(Module.INPUT))coach.arrived(time,words)
                                }){ text-> if(!pause && !stop.get()){
                                    coach.partial(text)
                                    state.update{if(Module.INPUT in it.disabled)it else it.copy(interim=text.takeLast(600),connected=true)}
                                } }
                            }catch(_:Exception){ attempts++;nextConnection=now+15000
                                coach.add(writer.ms,"gap","Could not open transcription.")
                                coach.issue("Caption service unavailable. Local audio continues.") }
                        }
                        writer.write(buffer,n)
                        val stream=pipe
                        if(stream!=null && !app.inMeeting(Module.INPUT)) {
                            stream.cancel();pipe=null
                            coach.add(writer.ms,"gap","Captions turned off. Local recording continues.")
                        }else if(stream!=null) {
                            try {
                                stream.feed(buffer,n)
                                // A reconnected stream that has carried a minute of audio has recovered.
                                // Four drops in a row end captions, not four across a long meeting.
                                if(attempts>0 && now-nextConnection>=60000)attempts=0
                            }
                            catch(_:Exception){
                                stream.cancel();pipe=null;attempts++;nextConnection=now+15000
                                coach.invalidate()
                                state.update{it.copy(connected=false,interim="")}
                                val note=if(attempts>=4 || !app.inMeeting(Module.INPUT))"Captions offline. Recording continues." else "Caption gap. Reconnecting in 15 seconds."
                                coach.add(writer.ms,"gap",note)
                                coach.issue(note)
                            }
                        }
                        if(writer.ms>=uiAt) {
                            uiAt=writer.ms+240
                            state.update{it.copy(ms=writer.ms)}
                            coach.expire(writer.ms)
                        }
                        if(writer.ms>=syncAt) {
                            syncAt=writer.ms+5000
                            writer.force()
                            app.meetings.tick(session.id,writer.ms)
                            if(filesDir.usableSpace<32L*1024*1024){ warning="Storage low. Recording saved.";break }
                        }
                    }
                } catch(e:Exception) {
                    if(!stop.get() && !pause)throw e
                } finally {
                    runCatching {mic.stop()};runCatching{mic.release()};microphone=null
                }
                coach.halt()
                writer.force()
                val stream=pipe
                pipe=null
                if(stream!=null) {
                    try {stream.finish()}catch(_:Exception){coach.add(writer.ms,"gap","Final caption may be incomplete.")}
                    finally {stream.release()}
                }
                state.update{it.copy(connected=false,interim="",ms=writer.ms)}
                if (warning!=null)break
                // The time limit also ends the inner loop. That is not a pause.
                if(!stop.get() && SystemClock.elapsedRealtime()-startWall<checkLimit) {
                    resumed=true
                    coach.add(writer.ms,"pause","Recording paused")
                    attempts=0;nextConnection=0L
                }
            }
            // Switching Meetings off while paused also ends the loop. Only the clock is the limit.
            if(!stop.get() && warning==null && SystemClock.elapsedRealtime()-startWall>=checkLimit)warning="Four-hour session limit reached."
        }catch(_:Throwable){
            damaged=true
            warning="Recording interrupted. Check microphone access and available space."
        }finally{
            stop.set(true)
            pipe?.cancel()
            listener?.stop()
            val ms=file?.ms ?:0
            try {file?.close()}catch(_:Exception){damaged=true;warning="File incomplete. Check available storage."}
            saved?.let{ s-> runCatching {app.meetings.tick(s.id,ms,if(damaged)"interrupted" else "saved")} }
            handler.post {
                stopForeground(STOP_FOREGROUND_REMOVE)
                state.value=MeetingState(stoppedId=saved?.id,problem=warning,interrupted=damaged)
                app.meetingChanged()
                stopSelf()
            }
        }
    }
}
