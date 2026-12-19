package org.wholemachine.tally

import android.os.SystemClock
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.*
import java.util.concurrent.atomic.*

data class Delivered(val text:String,val frame:Frame,val note:ReplyNote,val observe:(()->Unit)?=null)
private data class Judgment(val choice:Verdict?,val elapsed:Long)

// Optional stylistic review is independent of meeting capture, the wake
// detector and consent to transmit a spoken turn. A draft is never an action.
class ReplyReviewer(private val app:TallyApp) {
    private val db get()=app.tape
    private val active=AtomicReference<Call?>()
    private val epoch=AtomicLong(0)
    private val cooldown=AtomicLong(0)
    private val observationPool=ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,ArrayBlockingQueue(1),
        ThreadFactory{task->Thread(task,"TallyObserve").apply{isDaemon=true}},ThreadPoolExecutor.DiscardOldestPolicy())
        .apply{allowCoreThreadTimeOut(true)}
    fun reset(){
        epoch.incrementAndGet()
        cooldown.set(0)
        active.getAndSet(null)?.cancel()
        observationPool.queue.clear()
    }
    fun interrupt(){
        epoch.incrementAndGet()
        active.getAndSet(null)?.cancel()
    }

    private fun review(data:ReviewInput,draft:String,key:String,deadline:Int,stamp:Long):Judgment {
        val start=SystemClock.elapsedRealtime()
        val denied=AtomicBoolean(false)
        val callRef=AtomicReference<Call?>()
        val task=FutureTask<Verdict?> {
            val req=Request.Builder().url("https://api.typesafe.ai/v1/systemone")
                .header("Authorization","Bearer "+key)
                .post(data.payload(draft).toRequestBody("application/json".toMediaType())).build()
            val call=app.client.newCall(req)
            call.timeout().timeout(deadline.toLong(),TimeUnit.MILLISECONDS)
            callRef.set(call)
            if(epoch.get()!=stamp || !app.allows(Module.REVIEW) || Thread.currentThread().isInterrupted)return@FutureTask null
            active.getAndSet(call)?.cancel()
            try {
                if(epoch.get()!=stamp || Thread.currentThread().isInterrupted)return@FutureTask null
                call.execute().use { res->
                    if(res.code in listOf(401,402,403))denied.set(true)
                    if(!res.isSuccessful || res.body.contentLength()>65536)return@use null
                    verdict(res.peekBody(65537).string())
                }
            } finally { active.compareAndSet(call,null) }
        }
        Thread(task,"TallyReview").apply{isDaemon=true;start()}
        val result=try{
            task.get(deadline.toLong(),TimeUnit.MILLISECONDS)
        }catch(e:Exception){
            task.cancel(true);callRef.get()?.cancel()
            if(e is InterruptedException)Thread.currentThread().interrupt()
            null
        }
        val elapsed=SystemClock.elapsedRealtime()-start
        val usable=result.takeIf{elapsed<=deadline}
        if(usable==null && stamp==epoch.get()){
            cooldown.set(SystemClock.elapsedRealtime()+if(denied.get())600000L else 30000L)
        }
        return Judgment(usable,elapsed)
    }

    fun deliver(book:LetterBook,turn:String,undated:Frame,api:Transport,secret:ChatAccount,spoke:Boolean,
                stage:(String)->Unit,emit:(String)->Unit):Delivered {
        // Around the letter, Tally's world (World.kt): a note from every live source (an open Go game, a bet due…), at
        // most one picture and markers on earlier letters. Its news counts as told once the reply is saved: every caller
        // runs observe right then, and a failed letter leaves it for the next one.
        val era=app.era(book.id)
        if(era!=null){
            val historical=undated.copy(era=era).wordsOnly().stamped()
            val letter=api.written(historical,secret,emit)
            return Delivered(letter.text,historical.copy(webRefs=letter.webRefs),ReplyNote(turn,Pace.FREE,Outcome.SKIP,null))
        }
        val base=app.worldly(book,turn,undated,secret.route,spoke).dated(book,book.replies.dateline && app.allows(Module.DATELINE))
        val done=written(book,turn,base,api,secret,spoke,stage,emit)
        val view=base.world ?:return done
        return done.copy(observe={app.worldTold(view);done.observe?.invoke()})
    }

    private fun written(book:LetterBook,turn:String,base:Frame,api:Transport,secret:ChatAccount,spoke:Boolean,
                        stage:(String)->Unit,emit:(String)->Unit):Delivered {
        val opts=book.replies
        val mode=if(app.allows(Module.STYLE))opts.length else LengthMode.ORIGINAL
        val style=runCatching{chooseStyle(book,base,mode,spoke,app.allows(Module.MEMORY))}
            .getOrDefault(StyleDecision(Pace.FREE,""))
        val first=base.withCue(style.pace.cue)
        val stamp=epoch.get()
        val pacing=style.pace
        fun note(outcome:Outcome,pick:Verdict?=null)=ReplyNote(turn,pacing,outcome,pick)
        // A letter of another time: its era's writer writes it, without the optional review, and the pages it read go
        // with the reply as its web sources (Era.kt).
        if(first.era!=null)return api.written(first,secret,emit).let{w->
            Delivered(w.text,if(w.webRefs.isEmpty())first else first.copy(webRefs=w.webRefs),note(Outcome.SKIP))
        }
        fun streamed(outcome:Outcome)=Delivered(api.letter(turn,first,secret,emit),first,note(outcome))
        if(base.archiveNote.isNotEmpty())return streamed(Outcome.SKIP)
        if(opts.review==ReviewMode.OFF || !app.allows(Module.REVIEW) || (spoke && !opts.speech))
            return streamed(Outcome.STREAM)
        // A note with any line but an ambient one, or a picture, skips the optional review: the review can't see the note
        // and would doubt what she says of it (an open game, a bet due).
        if(base.jpeg!=null || base.jsonOnly || base.world?.blind==true || base.fresh.length>4000 || privateText(base.fresh))
            return streamed(Outcome.SKIP)
        val key=runCatching{db.serviceKey("jev")}.getOrNull() ?:return streamed(Outcome.MISSING)
        if(SystemClock.elapsedRealtime()<cooldown.get())return streamed(Outcome.PAUSED)
        val data=runCatching{reviewInput(book,base,style,app.allows(Module.MEMORY),app.historyLane.read(book))}
            .getOrNull() ?:return streamed(Outcome.SKIP)
        val observing=opts.review==ReviewMode.OBSERVE
        if(!observing)stage("Writing a draft…")
        val draft=api.receive(first,secret){delta->if(observing)emit(delta)}
        fun current(done:Boolean):Boolean = stamp==epoch.get() && app.allows(Module.REVIEW) &&
            (data.clue==null || app.allows(Module.MEMORY)) && db.activeTurn(book.id,turn,done)
        fun deliverFirst(status:Outcome,choice:Verdict?=null):Delivered{
            if(api.stopped)throw RequestIssue("Reply stopped.")
            if(!observing)emit(draft)
            return Delivered(draft,first,note(status,choice))
        }
        if(api.stopped)throw RequestIssue("Reply stopped.")
        if(!data.eligible(draft) || !current(false))return deliverFirst(Outcome.SKIP)
        if(observing){
            return Delivered(draft,first,note(Outcome.WAIT)) {
                observationPool.execute{
                    runCatching {
                        if(!current(true))return@runCatching
                        val j=review(data,draft,key,opts.deadline,stamp)
                        if(!current(true))return@runCatching
                        db.observation(book.id,note(if(j.choice==null)Outcome.UNAVAILABLE else Outcome.OBSERVED,j.choice))
                        app.changed()
                    }
                }
            }
        }
        stage("Checking the draft…")
        val assessment=runCatching{review(data,draft,key,opts.deadline,stamp)}.getOrNull()
        val v=assessment?.choice ?:return deliverFirst(Outcome.UNAVAILABLE)
        if(v.repair==Repair.KEEP)return deliverFirst(Outcome.ORIGINAL,v)
        if(!retryPermitted(v,opts.threshold,assessment.elapsed,opts.deadline,false,false))
            return deliverFirst(Outcome.LOW,v)
        if(!current(false) || api.stopped)return deliverFirst(Outcome.SKIP)
        val revised=data.repaired(v.repair) ?:return deliverFirst(Outcome.UNSUITABLE,v)
        stage("Trying one revision…")
        val replacement=try{api.receive(revised,secret){}}
            catch(_:Exception){return deliverFirst(Outcome.FALLBACK,v)}
        if(api.stopped)throw RequestIssue("Reply stopped.")
        if(!current(false) || replacement.isBlank())return deliverFirst(Outcome.FALLBACK,v)
        emit(replacement)
        return Delivered(replacement,revised,note(Outcome.REVISED,v))
    }
}
