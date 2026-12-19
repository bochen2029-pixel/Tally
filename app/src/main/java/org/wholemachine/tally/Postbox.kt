package org.wholemachine.tally

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.work.*
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

// Lane postbox: Post it later. The owner finishes a letter now and Tally posts it at a time they choose.
// Waiting letters are kept per profile in the local key/values (option/outbox/<book>, a JSON list), so they travel
// in a copy. Nothing is on the tape until a letter is posted. Then its ask carries the waiting letter's id as its
// turn, which the tape accepts once.
// This file: the time choices, the order and the claim as plain functions, the store, the one attempt at posting
// and its worker. The composer entry, the chat card and the page are in PostLater.kt.

private const val MINUTE=60_000L
private const val HOUR=3_600_000L
// Letters that can wait in one profile.
const val POST_WAITING=12
// A letter more than three days late no longer posts by itself. It waits for Post now or Edit.
const val POST_LATE=72*HOUR
const val POST_PICKED="picked"
private const val POST_WORK="postbox-"
const val POST_OFF="Post it later is off in Circuit breakers. This letter waits until it is back on."
const val POST_NO_KEY="No AI provider key is saved. This letter waits until you add one in Settings."
const val POST_TOO_LATE="Its time passed more than three days ago, so it wasn’t posted. Post now, or edit it."
const val POST_AFTER="Waiting for the letter before it."
const val POST_REPLYING="Waiting for a reply that is being written."
private const val POST_OPENED="Waiting for the exchange in progress to finish."

// claimed: when a runner took this letter to post it, or 0. why and next: the reason it is still waiting after
// its time, and the next try. asked: its owner tapped Post now. It goes ahead of the others and doesn't wait while
// they write, on every try until it posts. box: written in the reply box of a notification (Notices.kt), sent now.
data class Waiting(val id:String,val text:String,val due:Long,val created:Long,
                   val claimed:Long=0L,val why:String="",val next:Long=0L,val asked:Boolean=false,val box:Boolean=false)

// The words are kept as the tape keeps them (tapeText): SQLite joins half of an emoji to the next character, here
// the quote that ends the words, and the whole list would no longer read.
fun encodeOutbox(list:List<Waiting>):String=buildJsonArray{
    for(w in list)addJsonObject{
        put("id",w.id);put("text",tapeText(w.text));put("due",w.due);put("created",w.created)
        if(w.claimed>0L)put("claimed",w.claimed)
        if(w.why.isNotEmpty())put("why",w.why)
        if(w.next>0L)put("next",w.next)
        if(w.asked)put("asked",true)
        if(w.box)put("box",true)
    }
}.toString()
// A value that isn't a list throws, so a change never writes over letters it couldn't read.
fun decodeOutbox(raw:String?):List<Waiting>{
    if(raw.isNullOrBlank())return emptyList()
    return Json.parseToJsonElement(raw).jsonArray.mapNotNull{v->
        val o=v as? JsonObject ?:return@mapNotNull null
        fun number(k:String)=(o[k] as? JsonPrimitive)?.longOrNull ?:0L
        val id=o.stringAt("id").orEmpty()
        val text=o.stringAt("text").orEmpty()
        if(id.isEmpty() || text.isBlank() || number("due")<=0L)null
        else Waiting(id,text,number("due"),number("created"),number("claimed"),o.stringAt("why").orEmpty(),number("next"),
            (o["asked"] as? JsonPrimitive)?.booleanOrNull==true,(o["box"] as? JsonPrimitive)?.booleanOrNull==true)
    }
}

private fun moment(day:LocalDate,hour:Int,zone:ZoneId)=day.atTime(hour,0).atZone(zone).toInstant().toEpochMilli()
// In an hour, this morning at 8 in the small hours, tonight at 8 while that is still ahead, and tomorrow at 8.
// The hours are wall-clock times, so the morning after a daylight-saving change is still 8 on the clock.
fun postTimes(now:Long,zone:ZoneId=ZoneId.systemDefault()):List<Pair<String,Long>>{
    val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return listOfNotNull("In an hour" to now+HOUR,
        ("This morning 8 AM" to moment(today,8,zone)).takeIf{it.second>now},
        ("Tonight 8 PM" to moment(today,20,zone)).takeIf{it.second>now},
        "Tomorrow 8 AM" to moment(today.plusDays(1),8,zone))
}
// A date and time from the pickers as an instant, or null when it isn't ahead of now. A time a daylight-saving
// change skips moves forward by the gap. One it repeats is the first of the two that is still ahead.
fun pickedTime(day:LocalDate,hour:Int,minute:Int,now:Long,zone:ZoneId=ZoneId.systemDefault()):Long?{
    val local=day.atTime(hour,minute).atZone(zone)
    val first=local.withEarlierOffsetAtOverlap().toInstant().toEpochMilli()
    return (if(first>now)first else local.withLaterOffsetAtOverlap().toInstant().toEpochMilli()).takeIf{it>now}
}

// "today 9:15 PM", "tomorrow 8 AM", "Friday 8 AM" or "Dec 24, 8 AM".
fun postWhen(t:Long,now:Long,zone:ZoneId=ZoneId.systemDefault(),locale:Locale=Locale.getDefault()):String{
    val d=Instant.ofEpochMilli(t).atZone(zone)
    val today=Instant.ofEpochMilli(now).atZone(zone)
    val clock=d.format(DateTimeFormatter.ofPattern(if(d.minute==0)"h a" else "h:mm a",locale))
    return when(val days=ChronoUnit.DAYS.between(today.toLocalDate(),d.toLocalDate())){
        0L -> "today $clock"
        1L -> "tomorrow $clock"
        -1L -> "yesterday $clock"
        else -> if(days in 2L..6L)d.format(DateTimeFormatter.ofPattern("EEEE",locale))+" "+clock
            else d.format(DateTimeFormatter.ofPattern(if(d.year==today.year)"MMM d" else "MMM d, yyyy",locale))+", "+clock
    }
}
// The line on a waiting letter's card. One from a notification's reply box was never set to post: it goes now.
fun postStatus(w:Waiting,now:Long,zone:ZoneId=ZoneId.systemDefault(),locale:Locale=Locale.getDefault()):String=when{
    w.claimed>0L -> "Posting…"
    w.box -> "Written in the notification · sending as soon as it can"
    w.due<=now -> "Waiting to be posted · due "+postWhen(w.due,now,zone,locale)
    else -> "Waiting to be posted · "+postWhen(w.due,now,zone,locale)
}

// Letters post in the order of their times. Two with one time go in the order they were written. A letter its
// owner tapped Post now for goes first.
fun List<Waiting>.inPostOrder():List<Waiting> = sortedWith(compareBy<Waiting>({!it.asked},{it.due},{it.created},{it.id}))
fun Waiting.tooLate(now:Long)=now-due>POST_LATE
// The letter whose turn it is at now: the earliest one that is due and still posts by itself.
fun nextToPost(list:List<Waiting>,now:Long):Waiting? = list.inPostOrder().firstOrNull{it.due<=now && !it.tooLate(now)}

// A few minutes at first, then less often the longer a letter has waited.
fun postRetry(w:Waiting,now:Long):Long=((now-w.due)/6).coerceIn(5*MINUTE,30*MINUTE)

// Why a waiting letter isn't posted at now, and when to look again (0: when its owner acts). Null: post it.
// on: the circuit breaker. key: a chat key is saved. busy: what keeps a letter from being sent in this profile.
data class PostHold(val why:String,val retry:Long)
fun postHold(w:Waiting,all:List<Waiting>,now:Long,on:Boolean,key:Boolean,busy:String?):PostHold?=when{
    now<w.due -> PostHold("",w.due)
    !on -> PostHold(POST_OFF,now+HOUR)
    w.tooLate(now) -> PostHold(POST_TOO_LATE,0L)
    !key -> PostHold(POST_NO_KEY,now+HOUR)
    nextToPost(all,now)?.id!=w.id -> PostHold(POST_AFTER,now+postRetry(w,now))
    busy!=null -> PostHold(busy,now+postRetry(w,now))
    else -> null
}

// The claim. Only a letter that is due, unclaimed and first in line can be claimed, and only an unclaimed letter
// can be edited or cancelled. So one runner at most posts a letter, and never after it left the outbox.
fun claimWaiting(list:List<Waiting>,id:String,now:Long):List<Waiting>?{
    val w=list.firstOrNull{it.id==id} ?:return null
    if(w.claimed>0L || now<w.due || nextToPost(list,now)?.id!=id)return null
    return list.map{if(it.id==id)it.copy(claimed=now,why="",next=0L) else it}
}
fun releaseWaiting(list:List<Waiting>,id:String,why:String="",next:Long=0L):List<Waiting> =
    list.map{if(it.id==id)it.copy(claimed=0L,why=why,next=next) else it}
// The outbox without this letter, or null when it isn't there or is being posted.
fun removeWaiting(list:List<Waiting>,id:String):List<Waiting>?{
    val w=list.firstOrNull{it.id==id} ?:return null
    return if(w.claimed>0L)null else list.filterNot{it.id==id}
}
// After a crash: a claim that no runner in this process holds. A letter that reached the tape was posted and
// leaves the outbox, so it is never posted again. One that didn't is waiting again, so it is never lost.
fun settleWaiting(list:List<Waiting>,held:Set<String>,posted:(String)->Boolean):List<Waiting> = list.mapNotNull{w->
    when{
        w.id in held -> w
        posted(w.id) -> null
        w.claimed>0L -> w.copy(claimed=0L)
        else -> w
    }
}

// Post it later is for a plain text letter. Null when this draft can wait, or the reason it can't: Send would
// open something else for it, as HomeModel.submitText and send decide. enclosed: an enclosure (lane enclose)
// waits in the composer with this draft, which makes it no plain text letter either. claimed: what Send would do
// instead (Features.claim's what, "open the Go board"), or null.
fun postLaterBlock(draft:String,photo:Boolean,parts:Boolean,enclosed:Boolean=false,claimed:String?=null):String?=when{
    photo -> "Post it later is for text letters. Remove the photo to use it."
    enclosed -> "Post it later is for text letters. Remove the enclosure to use it."
    parts -> "Send or edit the waiting parts first. Then the whole letter can be posted later."
    draft.isBlank() -> "Write the letter first."
    draft.length>MAX_LETTER -> "A complete letter can be up to 100,000 characters."
    claimed!=null -> "This draft would $claimed, so it can’t be posted later."
    else -> when(requestedWeb(draft)?.fetch){
        true -> "This draft asks to read a web page, so it can’t be posted later."
        false -> "This draft asks for a web search, so it can’t be posted later."
        null -> null
    }
}

// What the tape says about sending a letter in this profile right now: an exchange that is still open keeps a
// waiting letter back. A return later than its grace is never sent by itself, so it no longer does.
fun postBlocked(b:LetterBook,now:Long):String?=when{
    b.pending?.failure!=null -> "Waiting for the letter that failed. Retry it or edit it first."
    b.pending!=null -> "Waiting for the letter before it to be answered."
    b.resting?.pause?.let{it.live && now<=it.due+it.grace}==true -> "Waiting for "+b.displayName+"’s reply to your last letter."
    b.queued.isNotEmpty() -> "Waiting for the parts in the message box to be sent."
    else -> null
}
// The rest of what keeps the owner from sending by hand (HomeModel.canDispatch), which keeps a waiting letter back
// too. A letter also waits while its owner is writing in that chat, unless they tapped Post now.
fun postBusy(app:TallyApp,b:LetterBook,now:Long,owner:Boolean=false):String?{
    postBlocked(b,now)?.let{return it}
    val voice=app.voice.value
    return when{
        app.delayedTurn.value!=null -> POST_REPLYING
        app.meeting.value.active -> "Waiting for the meeting to end."
        // The idle open-chat listener isn't a voice session (VoiceState.busy), as for a letter sent by hand.
        voice.busy() -> "Waiting for hands-free listening to finish."
        !owner && app.visibleChat==b.id && app.writingIn==b.id ->
            "Waiting while you write. It is posted after your next letter, or when you leave the chat."
        else -> null
    }
}

// The letter add() puts in the outbox, or null when the outbox is full. box: the owner wrote it in the reply box of a
// notification (Notices.kt), outside the app. It is due now and asked for, so it goes ahead of letters set to post and
// never waits while its owner writes, on every try until it posts (postBusy's owner). It never came from the composer,
// so the saved draft stays. Like every letter the owner sends, it never asks quiet hours or the budget.
fun outboxEntry(list:List<Waiting>,text:String,due:Long,now:Long,box:Boolean=false,id:String=UUID.randomUUID().toString()):Waiting? =
    if(list.size>=POST_WAITING)null else Waiting(id,text,if(box)now else due,now,asked=box,box=box)

// The outbox of each profile. Every change is one transaction on the tape's database, so two runners never lose
// each other's change and a change that moves a letter (to the tape, to the draft) can't be half done.
class PostStore(private val app:TallyApp){
    private val tape get()=app.tape
    private fun key(book:String)="outbox/"+book
    fun list(book:String):List<Waiting> = runCatching{decodeOutbox(tape.setting(key(book)))}.getOrDefault(emptyList())
    fun get(book:String,id:String)=list(book).firstOrNull{it.id==id}
    private fun write(db:SQLiteDatabase,book:String,list:List<Waiting>){
        if(list.isEmpty())db.execSQL("DELETE FROM local WHERE k=?",arrayOf("option/"+key(book)))
        else tape.configure(key(book),encodeOutbox(list))
    }
    // block returns the new list (null: no change) and a result.
    private fun <T> change(book:String,block:(List<Waiting>)->Pair<List<Waiting>?,T>):T{
        val db=tape.writableDatabase
        db.beginTransaction()
        try{
            val (next,result)=block(decodeOutbox(tape.setting(key(book))))
            if(next!=null)write(db,book,next)
            db.setTransactionSuccessful()
            return result
        }finally{db.endTransaction()}
    }

    // The letter leaves the composer: it joins the outbox and the saved draft empties in one transaction. One from a
    // notification's reply box (box) is posted now and leaves the saved draft as it is.
    fun add(book:String,text:String,due:Long,now:Long=System.currentTimeMillis(),box:Boolean=false):Waiting?{
        require(text.isNotBlank() && text.length<=MAX_LETTER && (box || due>now))
        val w=change(book){list->
            val w=outboxEntry(list,text,due,now,box)
            if(w!=null && !w.box)tape.putDraft(book,"")
            (if(w==null)null else list+w) to w
        } ?:return null
        arm(book,w,owner=w.box)
        app.changed()
        return w
    }
    // An answer from the reply box of a notification (PostboxFeature.sendNow): the owner's own letter, posted now as any
    // letter of theirs. A blank text only asks whether one could be taken. False: Post it later is off, no key is
    // saved, or the outbox is full.
    fun reply(book:String,text:String,now:Long=System.currentTimeMillis()):Boolean{
        if(!app.allows(Module.POSTBOX) || runCatching{app.connection(book)}.getOrNull()==null || text.length>MAX_LETTER)return false
        if(text.isBlank())return list(book).size<POST_WAITING
        return add(book,text.trim(),now,now,box=true)!=null
    }
    fun cancel(book:String,id:String):Boolean{
        val ok=change(book){list->removeWaiting(list,id).let{it to (it!=null)}}
        if(ok){disarm(id);app.changed()}
        return ok
    }
    // Edit: the letter leaves the outbox and becomes the saved draft in one transaction.
    fun takeBack(book:String,id:String):String?{
        val text=change(book){list->
            val rest=removeWaiting(list,id)
            val w=list.firstOrNull{it.id==id}
            if(rest==null || w==null)null to null
            else{tape.putDraft(book,w.text);rest to w.text}
        } ?:return null
        disarm(id)
        app.changed()
        return text
    }
    // Post now: its time is now and it goes first. The worker posts it as it does any letter whose time has come.
    fun postNow(book:String,id:String,now:Long=System.currentTimeMillis()):Boolean{
        val w=change(book){list->
            val w=list.firstOrNull{it.id==id && it.claimed==0L}?.copy(due=now,why="",next=0L,asked=true)
            if(w==null)null to null else list.map{if(it.id==id)w else it} to w
        } ?:return false
        arm(book,w,now,owner=true)
        app.changed()
        return true
    }

    fun claim(book:String,id:String,now:Long):Waiting?{
        held.add(id)
        val w=runCatching{change(book){list->claimWaiting(list,id,now).let{next->next to next?.firstOrNull{it.id==id}}}}.getOrNull()
        if(w==null)held.remove(id)
        return w
    }
    fun release(book:String,w:Waiting,why:String,next:Long){
        runCatching{change(book){list->releaseWaiting(list,w.id,why,next) to Unit}}
        held.remove(w.id)
        if(next>0L)arm(book,w,next)
        app.changed()
    }
    // The claimed letter goes on the tape as its owner's ask and leaves the outbox in one transaction, after one
    // more look at the profile under the write lock. The draft in the composer stays as it is. False: an
    // exchange opened in between, and nothing changed.
    fun post(book:String,w:Waiting,now:Long):Boolean{
        val db=tape.writableDatabase
        db.beginTransaction()
        try{
            val list=decodeOutbox(tape.setting(key(book)))
            val before=tape.load(book)
            if(list.none{it.id==w.id && it.claimed>0L} || postBlocked(before,now)!=null)return false
            tape.begin(book,w.id,w.text,false,keepDraft=before.draft)
            write(db,book,list.filterNot{it.id==w.id})
            // Tally's world says when the writer wrote it and when they set it to post (PostboxWorld.kt).
            tape.configure(POSTED_RECEIPT+w.id,postedReceipt(w))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
        held.remove(w.id)
        return true
    }
    // A letter that stays waiting says why on its card and is tried again at retry.
    fun hold(book:String,w:Waiting,h:PostHold){
        val changed=runCatching{change(book){list->
            val next=list.map{if(it.id==w.id && it.claimed==0L)it.copy(why=h.why,next=h.retry) else it}
            (if(next==list)null else next) to (next!=list)
        }}.getOrDefault(false)
        if(h.retry>0L)arm(book,w,h.retry)
        if(changed)app.changed()
    }
    fun settle(book:String){
        val changed=change(book){list->
            val next=settleWaiting(list,held){id->onTape(book,id)}
            (if(next==list)null else next) to (next!=list)
        }
        if(changed)app.changed()
    }
    private fun onTape(book:String,id:String)=tape.readableDatabase.rawQuery(
        "SELECT 1 FROM tape WHERE book=? AND turn_id=? AND kind='ask' LIMIT 1",arrayOf(book,id)).use{it.moveToFirst()}

    // One unique work per letter, with a connection. Arming again replaces it. A worker that is replaced while it
    // runs still finishes what it began (PostWorker), and the work that replaced it finds the letter gone.
    fun arm(book:String,w:Waiting,at:Long=w.due,keep:Boolean=false,owner:Boolean=false){
        runCatching{
            OnTime.enqueue(app,Timed(Postbox.work(w.id),PostWorker::class.java,workDataOf("book" to book,"letter" to w.id,"owner" to owner),
                at,network=true,tags=setOf(TAG)),if(keep)ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE)
        }
    }
    fun disarm(id:String){runCatching{OnTime.cancel(app,Postbox.work(id))}}
    // After a letter is posted, the next one that is due follows without waiting out its retry.
    fun follow(book:String,now:Long){
        nextToPost(list(book),now)?.takeIf{it.claimed==0L}?.let{arm(book,it,now)}
    }
    // After a restore from a copy, a restart or a crash: a claim left behind is settled and every waiting
    // letter has its work again. Work that is already queued stays.
    fun recover(){
        val books=tape.readableDatabase.rawQuery("SELECT k FROM local WHERE k LIKE 'option/outbox/%'",null).use{c->
            buildList{while(c.moveToNext())add(c.getString(0).removePrefix("option/outbox/"))}
        }
        for(book in books){
            runCatching{settle(book)}
            for(w in list(book))arm(book,w,maxOf(w.due,w.next),keep=true)
        }
    }
    companion object{
        const val TAG="postbox"
        // The letters a runner in this process has claimed and is posting.
        private val held:MutableSet<String> = ConcurrentHashMap.newKeySet()
    }
}

object Postbox{
    private class Run(val api:Transport){@Volatile var picker:TurnTaking?=null}
    private val running=ConcurrentHashMap<String,Run>()
    fun work(id:String)=POST_WORK+id
    // Stop in chat ends the request for a letter that is being posted, as it does for one sent by hand.
    fun stop(turn:String){running[turn]?.let{it.api.stop();it.picker?.cancel()}}

    /** The worker's whole attempt at [now]: posted, resting, failed, waiting, posting, gone or stopped.
     * The owner scheduled this letter, so it never asks the quiet-hours gate and isn't counted in the budget. */
    fun attempt(app:TallyApp,book:String,id:String,now:Long,api:Transport,owner:Boolean=false,stopped:()->Boolean):String{
        val store=PostStore(app)
        runCatching{store.settle(book)}
        val w=store.get(book,id) ?:return "gone"
        if(w.claimed>0L)return "posting"
        if(now<w.due){store.arm(book,w);return "waiting"}
        val db=app.tape
        val key=runCatching{app.connection(book)}.getOrNull()
        val before=runCatching{db.load(book)}.getOrNull()
        val queue=store.list(book)
        val hold=if(before==null)PostHold("Couldn’t read this profile’s letters. It will be tried again.",now+HOUR)
            else postHold(w,queue,now,app.allows(Module.POSTBOX),key!=null,postBusy(app,before,now,owner || w.asked))
        if(hold!=null){
            // The letter ahead of this one always has work of its own.
            if(hold.why==POST_AFTER)nextToPost(queue,now)?.let{store.arm(book,it,maxOf(it.due,it.next),keep=true)}
            store.hold(book,w,hold)
            return "waiting"
        }
        if(key==null || before==null)return "waiting"
        if(stopped())return "stopped"
        // One background reply at a time, as for a delayed reply: chat shows it being written and can't send meanwhile.
        if(!app.delayedTurn.compareAndSet(null,id)){
            store.hold(book,w,PostHold(POST_REPLYING,now+postRetry(w,now)))
            return "waiting"
        }
        val run=Run(api)
        var outcome="waiting"
        try{
            // Edited, cancelled or taken by another runner in the meantime: nothing to post.
            val letter=store.claim(book,id,now) ?:return "waiting"
            if(!runCatching{store.post(book,letter,now)}.getOrDefault(false)){
                store.release(book,letter,POST_OPENED,now+postRetry(w,now))
                return "waiting"
            }
            running[id]=run
            outcome=answer(app,book,letter,key,before,run)
        }finally{
            running.remove(id)
            app.delayedTurn.compareAndSet(id,null)
            app.changed()
        }
        // A letter that fell due while this one was answered follows now, not at its next try.
        store.follow(book,maxOf(now,System.currentTimeMillis()))
        return outcome
    }

    // The ask is on the tape. From here it is a letter like one sent by hand: Room for quiet may choose a pause,
    // otherwise the reply is written. The outcome is recorded on that exchange and nothing is requested twice.
    // Android stopping or replacing the work doesn't end it. Only Stop in chat does.
    private fun answer(app:TallyApp,book:String,w:Waiting,key:ChatAccount,before:LetterBook,run:Run):String{
        val db=app.tape
        val api=run.api
        var outcome="failed"
        try{
            before.resting?.let{Delayed.cancel(app,it.id)}
            app.changed()
            val live=db.load(book)
            if(db.currentId()==book && app.allows(Module.TURNS) && live.replies.chooseTurn){
                val pause=when(turnPath(live,w.text,later=app.allows(Module.LATER))){
                    TurnPath.NORMAL -> null
                    TurnPath.REQUESTED_QUIET -> Pause(Move.QUIET,Basis.REQUEST,System.currentTimeMillis())
                    TurnPath.ASK -> TurnTaking(app).also{run.picker=it}.choose(live,w.text,key)
                }
                run.picker=null
                if(api.stopped)throw RequestIssue("Reply stopped.")
                // A short wait is for a writer still adding to a thought. A letter finished and set to post has no more
                // coming, so it is answered now. Left quiet, or by post, it rests as one sent by hand would.
                if(pause!=null && pause.move!=Move.WAIT && app.allows(Module.TURNS) && db.rest(book,w.id,pause)){
                    outcome="resting"
                    if(pause.live && runCatching{Delayed.schedule(app,book,w.id,pause.due,pause.move==Move.LATER)}.isFailure)
                        db.pauseReturn(book,w.id)
                    return outcome
                }
            }
            if(api.stopped)throw RequestIssue("Reply stopped.")
            val request=app.webTurn(book,conversation(live,w.text,app.allows(Module.MEMORY),lane=app.historyLane),w.text,null,true,api)
            val result=app.reviewer.deliver(live,w.id,request,api,key,false,{},{})
            if(api.stopped)throw RequestIssue("Reply stopped.")
            db.finish(book,w.id,true,result.text,result.frame.recalled,result.note,result.frame.recordingRefs,result.frame.webRefs)
            outcome="posted"
            result.observe?.invoke()
            if(app.allows(Module.FIRST) && db.awake(book))
                runCatching{Wakes.consider(app,book,db.latest(book),System.currentTimeMillis())}
            if(app.visibleChat!=book)notifyPosted(app,book,w.id,live.displayName)
        }catch(e:Exception){
            if(outcome=="failed")runCatching{
                db.finish(book,w.id,false,when{
                    api.stopped -> "Reply stopped."
                    e is RequestIssue -> e.human
                    e is SocketTimeoutException -> "The connection timed out. Your letter is saved."
                    e is IOException -> "Couldn’t reach your AI provider. Your letter is saved."
                    else -> "Couldn’t finish the exchange. Please try again."
                })
            }
        }
        return outcome
    }
}

// Runs at the letter's time with a connection, also after a restart of the phone. It doesn't stop a request for a
// letter it has posted when Android stops or replaces the work: the reply or the failure is still recorded, and
// the work that runs next finds the letter gone.
class PostWorker(ctx:Context,params:WorkerParameters):Worker(ctx,params){
    private val app=ctx.applicationContext as TallyApp
    override fun doWork():Result{
        val book=inputData.getString("book") ?:return Result.success()
        val id=inputData.getString("letter") ?:return Result.success()
        val owner=inputData.getBoolean("owner",false)
        return if(runCatching{Postbox.attempt(app,book,id,System.currentTimeMillis(),Transport(app.client),owner){isStopped}}.isSuccess)
            Result.success() else Result.retry()
    }
}

// Her reply, postmarked as every letter from her is (Notices.kt): silent during quiet hours, and none while that chat is
// on screen. The tap opens the letter's own profile (core openBook, MainActivity.kt, reads that extra for any profile's chat).
fun notifyPosted(app:TallyApp,book:String,turn:String,name:String)=postmark(app,book,turn,name)
