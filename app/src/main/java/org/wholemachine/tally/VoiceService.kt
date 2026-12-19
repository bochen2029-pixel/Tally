package org.wholemachine.tally

import android.app.*
import android.content.*
import android.media.*
import android.os.*
import java.util.UUID
import kotlin.math.*

/**
 * User-started microphone service. Waiting runs KWS locally. Audio is never
 * persisted here. A short tail bridges trigger recognition latency. Streaming
 * input can overlap speech output in opt-in conversation mode.
 */
class VoiceService: Service() {
    private val app get()=application as TallyApp
    private val db get()=app.tape
    private val speech by lazy { SpeechApi(app) }
    private val api by lazy { Transport(app.client) }
    private val interpreter by lazy { InvitationReader(app) }
    private var task:Thread?=null
    private var wake:PowerManager.WakeLock?=null
    @Volatile private var closing=false
    @Volatile private var endPhrase=false
    @Volatile private var recorder:Mic?=null
    @Volatile private var aura:Aura?=null
    @Volatile private var live:LiveSpeaker?=null
    @Volatile private var asr:LiveAsr?=null
    @Volatile private var overlap:Overlap?=null
    private var mode=""
    private fun restoreHearing(text:String) {
        if(!closing)app.voice.value=app.voice.value.copy(status="Your turn…",hearing=text)
    }

    override fun onBind(intent:Intent?)=null
    companion object {
        const val HOT="listen"
        const val PHOTOS="listenPhotos"
        const val ONCE="dictate"
        const val STOP="off"
        const val FINISH="finish"
        const val QUIET="quiet"
        private const val ID=9108
        private const val CHANNEL="microphone"
        // Every start comes from the visible app, so a plain start is enough. After startForegroundService, a start
        // declined below before startForeground ends the whole app, and one is declined while a waiting reply is written.
        fun start(ctx:Context,mode:String) {
            ctx.startService(Intent(ctx,VoiceService::class.java).setAction(mode))
        }
    }
    private fun notification(s:String):Notification {
        val tap=PendingIntent.getActivity(this,1,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop=PendingIntent.getService(this,2,Intent(this,VoiceService::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notification).setContentTitle("Tally · Microphone")
            .setContentText(s).setContentIntent(tap).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setForegroundServiceBehaviorCompat()
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,"Stop",stop).build()).build()
    }
    private fun Notification.Builder.setForegroundServiceBehaviorCompat():Notification.Builder {
        if(Build.VERSION.SDK_INT>=31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return this
    }
    private fun status(s:String,capture:Boolean=false) {
        if (closing) return
        app.voice.value=VoiceState(mode,s,capture)
        runCatching { getSystemService(NotificationManager::class.java).notify(ID,notification(s)) }
    }
    override fun onStartCommand(intent:Intent?, flags:Int, startId:Int):Int {
        val action=intent?.action
        if(action==STOP || action==null) {
            closing=true
            app.reviewer.interrupt()
            speech.cancel(); api.stop()
            runCatching { recorder?.stop() }
            aura?.cancel()
            asr?.cancel(); live?.cancel()
            overlap?.cancel()
            task?.interrupt()
            app.voice.value=VoiceState()
            stopSelf()
            return START_NOT_STICKY
        }
        if(action==FINISH) {
            endPhrase=true
            if(task==null) stopSelf()
            return START_NOT_STICKY
        }
        if(action==QUIET) {
            overlap?.yieldNow()
            if (task==null) stopSelf()
            return START_NOT_STICKY
        }
        if(task!=null) return START_NOT_STICKY
        if(app.meeting.value.active || app.delayedTurn.value!=null || !app.allows(Module.INPUT) ||
            (action!=ONCE && !app.allows(Module.HOT)) ||
            (action==PHOTOS && app.visibleChat?.let{app.cameraArmed(it) || app.briefsArmed(it)}!=true)) {
            stopSelf()
            return START_NOT_STICKY
        }
        mode=action
        try {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL,"Voice listening",NotificationManager.IMPORTANCE_LOW))
            startForeground(ID,notification("Starting…"))
            wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Tally:voice")
                .also { it.setReferenceCounted(false);it.acquire(8L*60*60*1000) }
        } catch(_:Exception) {
            app.voice.value=VoiceState(status="Allow microphone access while using Tally, then start listening again.")
            stopSelf()
            return START_NOT_STICKY
        }
        // The open-chat listener holds nothing up while it loads, so typing goes on (Chat.writable reads "Hey Tally").
        // It restarts after every exchange and after a reply read aloud, and "Starting…" switched the message box off mid-letter.
        app.voice.value=VoiceState(mode,if(mode==PHOTOS)"Hey Tally · starting…" else "Starting…")
        task=Thread({runSession()},"TallyVoice").apply{start()}
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        closing=true
        runCatching { recorder?.stop() }
        if(task?.isAlive==true) {speech.cancel();api.stop();task?.interrupt()}
        wake?.let {if(it.isHeld)it.release()}
        overlap?.cancel();asr?.cancel();live?.cancel();aura?.cancel()
        interpreter.stop()
        if(app.voice.value.mode==mode)app.voice.value=VoiceState()
        super.onDestroy()
    }
    private fun runSession() {
        val handsFree=mode==HOT || mode==PHOTOS
        var engine:KeywordEngine?=null
        var outcome=VoiceState()
        val started=SystemClock.elapsedRealtime()
        try {
            check(db.serviceKey("deepgram")!=null){"Missing key"}
            if(handsFree)engine=KeywordEngine(assets)
            var nextTurn:String?=null
            while(!closing && SystemClock.elapsedRealtime()-started<8L*60*60*1000) {
                val id=db.currentId() ?: break
                if(mode==PHOTOS && app.visibleChat!=id)break
                val continuation=nextTurn!=null
                val line=nextTurn ?: record(engine,started) ?: break
                nextTurn=null
                if (closing) break
                val text=if(handsFree) removeWake(line) else line
                if(text.isBlank()) {
                    if(handsFree)continue
                    outcome=VoiceState(status="I couldn’t hear any words.")
                    break
                }
                if(!handsFree) {
                    outcome=VoiceState(status="Transcribed",draft=text,book=id)
                    break
                }
                // A profile of another time (Era.kt): no browser, records, web lookup or meeting of the present, only letters.
                val era=app.era(id)
                val inviteBrowser=if(mode==HOT && app.visibleChat==id && app.allows(Module.BROWSER) && era==null)browserInvitation(text) else null
                if(inviteBrowser!=null){
                    app.command.compareAndSet(null,Shortcut(profile=id,browser=inviteBrowser.url))
                    break
                }
                // The board opens, and the words still go to Tally below as a letter like any other (GoTalk.kt).
                if(mode==HOT && app.allows(Module.GO) && wantsGo(text) && app.visibleChat==id)
                    app.command.compareAndSet(null,Shortcut(profile=id,go=true))
                val photo=photoOrder(text)
                if(photo!=null){
                    if(mode==PHOTOS && !app.cameraArmed(id))continue
                    outcome=when {
                        continuation -> VoiceState(status="Say Hey Tally again to take a photo.")
                        !app.allows(Module.CAMERA) -> VoiceState(status="Camera is off in Circuit breakers.")
                        app.visibleChat!=id || db.currentId()!=id -> VoiceState(status="Open chat and repeat the photo request.")
                        !app.command.compareAndSet(null,Shortcut(photo=photo,profile=id)) -> VoiceState(status="Finish the previous request first.")
                        else -> VoiceState()
                    }
                    break
                }
                val armed=era==null && app.briefsArmed(id)
                if(mode==HOT && app.allows(Module.RECORDS) && era==null && recordQuestion(text)){
                    outcome=VoiceState(status="Review records",draft=text,book=id)
                    break
                }
                val explicit=if(mode==HOT)app.requestedWebIn(id,text) else null
                val access=app.webAccess(id)
                if(explicit!=null){
                    val issue=explicit.blocked(access,db.accounts().entries.containsKey(ModelHost.DEEPSEEK))
                    if(issue!=null){
                        outcome=VoiceState(status=issue,draft=text,book=id)
                        break
                    }
                }
                val meetingShortcut=briefFor(text)
                val recallRequest=app.listenForRecall(id) && runCatching{archiveQuery(text).explicit}.getOrDefault(false)
                if(explicit==null && !continuation && app.command.value==null && app.visibleChat==id && app.allows(Module.INVITES) && era==null &&
                    (mode!=PHOTOS || armed) && !invitationBlocked(text) && secondsFor(text)==null &&
                    !recallRequest && (armed || potentialInvitation(text)) && meetingShortcut!=""){
                    status("Listening for a meeting brief…")
                    val invite=interpreter.parse(text)
                    if(closing || app.visibleChat!=id || db.currentId()!=id)break
                    if(invite!=null && app.allows(Module.INVITES)){
                        app.command.compareAndSet(null,Shortcut(profile=id,invite=invite))
                        break
                    }
                }
                if(mode==PHOTOS && armed && !continuation && meetingShortcut!=null){
                    app.command.compareAndSet(null,Shortcut(profile=id,meetingFocus=meetingShortcut))
                    break
                }
                if(mode==PHOTOS && !recallRequest)continue
                if(mode!=PHOTOS && !continuation && app.command.value==null) {
                    val seconds=secondsFor(text)
                    val brief=meetingShortcut
                    if(seconds!=null && app.allows(Module.CLOCK)){
                        app.command.value=Shortcut(seconds)
                        break
                    }
                    if(brief!=null && app.allows(Module.MEETING) && era==null){
                        app.command.value=Shortcut(meetingFocus=brief,profile=id)
                        break
                    }
                }
                status("Checking the turn…")
                if(app.allows(Module.SPOKEN_CHECK) && db.serviceKey("jev")!=null) {
                    val pass=try { speech.addressed(line,continuation) } catch (_:Exception) {
                        outcome=VoiceState(status="JEV unavailable. Review the transcript.",draft=text,book=id)
                        break
                    }
                    if(!pass) {
                        outcome=VoiceState(status="JEV held this turn for review.",draft=text,book=id)
                        break
                    }
                }
                val b=db.load(id)
                val secret=app.connection(id)
                if(closing) break
                if(b.pending!=null || secret==null || db.currentId()!=id || b.draft.isNotBlank() || b.queued.isNotEmpty()) {
                    outcome=VoiceState(status="Transcript ready to review.",draft=text,book=id)
                    break
                }
                val turn=UUID.randomUUID().toString()
                try {db.begin(id,turn,text,false)}
                catch(_:Exception) {
                    outcome=VoiceState(status="Transcript ready to review.",draft=text,book=id)
                    break
                }
                status("Waiting for a reply…")
                app.changed()
                val speakNow=app.allows(Module.OUTPUT) && db.setting("speak")=="1"
                val speaker=if(speakNow)
                    db.serviceKey("deepgram")?.let { LiveSpeaker(app,it,b.replies) } else null
                live=speaker
                val monitor=if(speaker!=null && mode!=PHOTOS && app.allows(Module.OVERLAP) && db.setting("interrupt")=="1") {
                    db.serviceKey("deepgram")?.let{ key ->
                        Overlap(app,key,speaker,db.setting("pause")?.toDoubleOrNull() ?: 1.5,::restoreHearing)
                    }
                }else null
                overlap=monitor
                var monitoring=false
                app.historyLane.prepare(b.takeIf{app.allows(Module.MEMORY)})
                val result=try {
                    val base=conversation(b,text,app.allows(Module.MEMORY),lane=app.historyLane)
                    val web=if(mode==HOT && explicit==null && canCheckSearch(text,access)){
                        status("Checking whether to search…")
                        api.judgeSearch(app,id,text,secret)
                    }else explicit
                    if(web!=null)status(if(web.fetch)"Reading the page…" else "Searching the web…")
                    val request=app.webTurn(id,base,text,web,explicit==null,api)
                    speaker?.webReply=request.webRefs.isNotEmpty()
                    if(web!=null)status("Writing a reply…")
                    api.progress={if(!closing && app.voice.value.answer.isBlank())
                        app.voice.value=app.voice.value.copy(status=it)}
                    val draft=StringBuilder()
                    ReplyFeed{words->
                        if(!closing)app.voice.value=app.voice.value.copy(
                            status=if(monitor?.cut==true)"Your turn…" else "Replying…",answer=words)
                    }.use{feed->
                        app.reviewer.deliver(b,turn,request,api,secret,true,{status(it)}){delta->
                            if(monitor!=null) {
                                if(!monitoring){monitor.start();monitoring=true}
                                monitor.answering(draft.append(delta).toString())
                            }
                            speaker?.write(delta)
                            feed.add(delta)
                        }
                    }.also {
                        if(!closing)app.voice.value=app.voice.value.copy(answer=it.text)
                        speaker?.end();api.progress=null
                    }
                } catch(e:Exception) {
                    speaker?.cancel()
                    monitor?.cancel()
                    api.progress=null
                    val reason=if(e is RequestIssue) e.human else "Voice reply interrupted."
                    db.finish(id,turn,false,reason)
                    app.changed()
                    throw RequestIssue(reason)
                }
                db.finish(id,turn,true,result.text,result.frame.recalled,result.note,result.frame.recordingRefs,result.frame.webRefs)
                result.observe?.invoke()
                if(app.allows(Module.FIRST) && db.awake(id)) Wakes.consider(app,id,db.latest(id),System.currentTimeMillis())
                app.changed()
                if(closing)break
                if(speakNow) {
                    if(monitor==null)status("Reading aloud…")
                    else if(!monitor.cut)status("Reading aloud · you can interrupt")
                    if(speaker==null) Wakes.notify(app,Plan.manual(id,"Letter",null,"wake").copy(id=turn),true)
                    else if(!speaker.waitForAudio() && !speaker.started && !closing && monitor?.cut!=true) {
                        monitor?.cancel()
                        monitoring=false
                        val output=Aura(app)
                        aura=output
                        try { output.play(b.replies.forReader(if(result.frame.webRefs.isEmpty())result.text else spokenWeb(result.text))) }
                        catch(_:Exception) {
                            if(!closing && !output.started) {
                                status("Speech unavailable · reply saved as text")
                                Wakes.notify(app,Plan.manual(id,"Letter",null,"wake").copy(id=turn),true)
                            }
                        } finally { aura=null }
                    }
                    if(monitor!=null && monitoring && !closing) {
                        if(!monitor.cut)status("Your turn · listening briefly…")
                        nextTurn=monitor.finish()
                        if(monitor.failure && !closing) {
                            outcome=VoiceState(status="Live interruption paused. Check the connection, or switch off conversation mode.")
                            break
                        }
                    }
                    overlap=null
                    live=null
                    if(!closing) Thread.sleep(350)
                } else Wakes.notify(app,Plan.manual(id,"Letter",null,"wake").copy(id=turn),true)
            }
        } catch(e:Throwable) {
            if(!closing) outcome=VoiceState(status=when(e) {
                is RequestIssue ->e.human
                is SecurityException ->"Microphone permission is required."
                is java.io.IOException ->"Voice connection failed. Try again."
                else ->"Voice paused. Check microphone access and service keys."
            })
        } finally {
            overlap?.cancel()
            live?.cancel()
            engine?.close()
            if (!closing) app.voice.value=outcome
            stopSelf()
        }
    }

    @Suppress("MissingPermission")
    private fun record(engine:KeywordEngine?,started:Long):String? {
        val key=db.serviceKey("deepgram") ?: throw RequestIssue("Deepgram key unavailable.")
        val pause=db.setting("pause")?.toDoubleOrNull()?.coerceIn(.8,3.0) ?: 1.5
        fun listen()=LiveAsr(app,key) { preview->
            if(!closing && app.voice.value.capturing)app.voice.value=app.voice.value.copy(hearing=preview)
        }
        val rec=app.microphone()
        recorder=rec
        val samples=ShortArray(640)
        // A Finish tapped as the last utterance ended by itself must not end this one on its first frame.
        endPhrase=false
        try {
            rec.start()
            var segment=if(engine==null) SpeechSegment(false) else null
            val tail=Preroll()
            var noise=80.0
            engine?.reset()
            if(engine==null){status("Dictating · tap to finish",true); asr=listen()}
            else status(when{
                mode!=PHOTOS->"Listening for Hey Tally or Hi Tally"
                app.visibleChat?.let{app.briefsArmed(it)}==true->"Hey Tally · meeting invitations"+(if(app.visibleChat?.let{app.cameraArmed(it)}==true)" and photos" else "")
                app.visibleChat?.let{app.listenForRecall(it)}==true->"Hey Tally · photos and recall"
                else->"Hey Tally · photos only"
            })
            while(!closing && SystemClock.elapsedRealtime()-started<8L*60*60*1000) {
                val n=rec.read(samples)
                if(n<=0) error("Audio stream unavailable")
                if(segment==null) {
                    tail.push(samples,n)
                    val rms=sqrt((0 until n).sumOf { samples[it].toDouble()*samples[it] }/n)
                    noise=.985*noise+.015*minOf(650.0,rms)
                    if(engine!!.push(samples,n)!=null) {
                        segment=SpeechSegment(true,(noise*1.8).coerceIn(150.0,950.0),pause)
                        status("Listening to you…",true)
                        asr=listen()
                        val preroll=tail.tail()
                        asr!!.feed(preroll,preroll.size)
                    }
                } else {
                    val voice=asr!!
                    voice.feed(samples,n)
                    if(segment.push(samples,n,voice.boundary) || endPhrase) {
                        endPhrase=false
                        rec.stop()
                        status("Finishing the transcript…")
                        return voice.finish()
                    }
                }
            }
            return null
        } finally {
            asr?.release()
            asr=null
            recorder=null
            runCatching {rec.stop()}
            rec.release()
        }
    }
}

interface Mic {
    fun start()
    fun read(into:ShortArray):Int
    fun stop()
    fun release()
}

@Suppress("MissingPermission")
class DeviceMic(overlap:Boolean):Mic {
    private val size=AudioRecord.getMinBufferSize(RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
    private val rec=AudioRecord(if(overlap)MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION,RATE,
        AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,maxOf(16000,size*3))
    private val echo=if (overlap && android.media.audiofx.AcousticEchoCanceler.isAvailable()) runCatching {
        android.media.audiofx.AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled=true }
    }.getOrNull() else null
    override fun start() {
        check(rec.state==AudioRecord.STATE_INITIALIZED)
        rec.startRecording()
        check(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING)
    }
    override fun read(into:ShortArray) = rec.read(into,0,into.size)
    override fun stop()=rec.stop()
    override fun release(){ echo?.release();rec.release() }
}
