package org.wholemachine.tally

import android.content.Context
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

// Check-ins at work (design-checkin §2.3): the facts read from the tape and the settings, the armed minute through OnTime
// (unique work checkin-<book>, an exact alarm from Android 12) and CheckinWorker, the free decision at that minute. A Go
// hands the letter to the feature that writes letters of hers (Features.writeFirst), which writes it on its own path: its
// gates, quiet hours and the budget, the note, [PASS], L3 and its notice. Nothing here makes a request or needs a
// network. Write first is reached only through the registry and core Tape calls.

// The unique work of one profile's armed minute.
private fun checkinWork(book:String)=CHECKIN_ID+book
// Write first's log of the letters it held back (first/drops/<book>), read as stored: {at, plan, reason, text}.
private fun checkinDropsKey(book:String)="first/drops/"+book

// One profile's settings, facts and log at now, as the verdict and the scheduler read them.
class CheckinState(val plan:CheckinPlan,val facts:CheckinFacts,val log:List<CheckinEntry>,val outcomes:Map<String,String>,
                   val quietUntil:(Long)->Long?)

fun checkinPlanOf(app:TallyApp,book:String):CheckinPlan=CheckinPlan.read(runCatching{app.tape.setting(checkinKey(book))}.getOrNull())

// The owner's letters in this profile, by when they went on the tape.
private fun checkinAsks(app:TallyApp,book:String):List<Long> = app.tape.readableDatabase.rawQuery(
    "SELECT stamped_ms FROM tape WHERE book=? AND kind='ask' ORDER BY seq",arrayOf(book)).use{c->
    buildList{while(c.moveToNext())add(c.getLong(0))}
}

// The check-ins handed over that count against her (§2.3): a letter written, one being written, her [PASS] ("quiet") or a
// letter held back ("held"). Failed, superseded or expired plans wrote nothing she chose.
private val checkinCounted=setOf("open","written","quiet","held")

// The facts (§2.3) from the profile's letters and its agenda. book: the profile as loaded from the tape; asks: when the
// owner wrote; agenda: the profile's plans, where each check-in handed over is a plan due at its minute, and which tell
// the letters she wrote first (a plan of hers) from an errand's or the year's. Misses since the owner's last letter: her
// unanswered letters, and the check-ins that ended in her [PASS], were held back or are being written. Pure.
fun checkinFacts(now:Long,book:LetterBook,asks:List<Long>,agenda:List<Plan>,zone:ZoneId=ZoneId.systemDefault()):CheckinFacts{
    val ownerLast=asks.maxOrNull()
    val hers=book.letters.filter{it.outgoing}
    val plans=agenda.mapTo(hashSetOf()){it.id}
    val handed=agenda.filter{isCheckin(it.id) && it.state in checkinCounted && it.due!=null}
    val unanswered=book.letters.takeLastWhile{it.outgoing}.size
    val missed=handed.count{it.state!="written" && (ownerLast==null || it.due!!>ownerLast)}
    val herLast=(hers.map{it.posted}.filter{it>0L}+handed.map{it.due!!}).maxOrNull()
    val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun isToday(t:Long)=t>0L && Instant.ofEpochMilli(t).atZone(zone).toLocalDate()==today
    val firstToday=hers.count{it.id in plans && isToday(it.posted)}+handed.count{it.state=="open" && isToday(it.due!!)}
    val answered=book.letters.count{!it.outgoing && it.answer!=null && it.generation==book.versions.size}
    return CheckinFacts(now=now,ownerLast=ownerLast,herLast=herLast,unanswered=unanswered,misses=unanswered+missed,
        firstToday=firstToday,answered=answered,ownerLetters=asks,openToALetter=book.openToALetter())
}

fun checkinState(app:TallyApp,book:String,now:Long=System.currentTimeMillis()):CheckinState{
    val tape=app.tape
    val plan=checkinPlanOf(app,book)
    val b=tape.load(book)
    val agenda=tape.agenda(book)
    val outcomes=agenda.associate{it.id to it.state}
    val log=checkinLog(tape.setting(checkinLogKey(book)))
    val quiet=runCatching{Unattended.plan(app)}.getOrNull()
    val budget=quiet?.limit.let{it==null || runCatching{Unattended.used(app,now)}.getOrDefault(0)<it}
    val facts=checkinFacts(now,b,checkinAsks(app,book),agenda).copy(
        breaker=app.allows(Module.CHECKIN),writeFirst=tape.awake(book),key=runCatching{app.connection(book)!=null}.getOrDefault(false),
        openProfile=tape.currentId()==book,onScreen=Unattended.present(),
        planned=agenda.any{it.state=="open" && it.mode=="wake"},
        quiet=quiet?.until(now)!=null,budget=budget)
    return CheckinState(plan,facts,log,outcomes){t->quiet?.until(t)}
}

// The armed minute in checkin/next/<book>: at|window start|window end|the event's reason, if an event pulled it.
fun checkinPacked(s:CheckinSlot)=listOf(s.at,s.windowStart,s.windowEnd,s.event.orEmpty().replace('|','/')).joinToString("|")
fun checkinSlot(v:String?):CheckinSlot?=runCatching{
    val p=v!!.split('|',limit=4)
    CheckinSlot(p[0].toLong(),p[1].toLong(),p[2].toLong(),p.getOrNull(3)?.takeIf{it.isNotBlank()})
}.getOrNull()
fun checkinArmed(app:TallyApp,book:String):CheckinSlot?=checkinSlot(runCatching{app.tape.setting(checkinNextKey(book))}.getOrNull())

// Arms book's next minute from the facts at now, or clears it when nothing should be armed: the breaker off, Off, Write
// first off for the profile, three letters of hers unanswered or too few exchanges. after: the end of the window that
// just went (a Go or a Pass lets its window pass). event: one the sweep scored, which may pull its window's slot earlier.
fun checkinArm(app:TallyApp,book:String,now:Long=System.currentTimeMillis(),after:Long=now,event:CheckinEvent?=null):CheckinSlot?{
    val s=checkinState(app,book,now)
    val from=maxOf(now,after,checkinDecided(s.plan,s.log) ?:0L)
    val slot=if(!s.facts.breaker || !s.facts.writeFirst)null
        else nextCheckin(s.plan,book,s.facts.copy(now=from),quietUntil=s.quietUntil,event=event)
    if(slot==null){
        checkinClear(app,book)
        return null
    }
    // The same minute, still waiting: nothing to change.
    if(slot==checkinArmed(app,book) && checkinWaiting(app,book))return slot
    app.tape.configure(checkinNextKey(book),checkinPacked(slot))
    OnTime.enqueue(app,Timed(checkinWork(book),CheckinWorker::class.java,workDataOf("book" to book),slot.at))
    return slot
}

// Whether book's minute has work waiting (enqueued or running).
private fun checkinWaiting(app:TallyApp,book:String)=runCatching{
    WorkManager.getInstance(app).getWorkInfosForUniqueWork(checkinWork(book)).get().any{!it.state.isFinished}
}.getOrDefault(false)

// The end of the window last decided at its minute (Go, Pass or Stop), read from the log: a window is decided once, so
// nothing armed later (after the owner's letter, an event) falls in it again. Null when the hours changed since.
fun checkinDecided(plan:CheckinPlan,log:List<CheckinEntry>,zone:ZoneId=ZoneId.systemDefault()):Long?{
    val start=log.lastOrNull()?.windowStart ?:return null
    val day=Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    fun at(minutes:Int)=day.atTime(minutes/60,minutes%60).atZone(zone).toInstant().toEpochMilli()
    return plan.windows().firstOrNull{at(it.first)==start}?.let{at(it.second)}
}

// Nothing armed. Already so (the sweep asks again every quarter of an hour while a stop lasts), it writes nothing.
fun checkinClear(app:TallyApp,book:String){
    if(checkinWaiting(app,book))runCatching{OnTime.cancel(app,checkinWork(book))}
    runCatching{if(!app.tape.setting(checkinNextKey(book)).isNullOrEmpty())app.tape.configure(checkinNextKey(book),"")}
}

// The owner chose a rhythm or hours: saved, and armed (or cleared) at once.
fun checkinChoose(app:TallyApp,book:String,plan:CheckinPlan):CheckinSlot?{
    app.tape.configure(checkinKey(book),plan.clamped().packed)
    if(plan.on && app.allows(Module.CHECKIN)){
        checkinSweepInstall(app)
        return checkinArm(app,book)
    }
    checkinClear(app,book)
    if(checkinBooks(app).isEmpty())checkinSweepCancel(app)
    return null
}

// One more line in the log, the last 12 kept.
fun checkinNote(app:TallyApp,book:String,e:CheckinEntry)=synchronized(checkinLock){
    val k=checkinLogKey(book)
    app.tape.configure(k,checkinLogged(app.tape.setting(k),e))
}
private val checkinLock=Any()

// What the log says of a verdict: a Go is the plan's id (its outcome is read later from the agenda), a Pass says why the
// window went, a Stop why nothing is armed.
fun checkinWhat(v:CheckinVerdict,id:String?):String=when(v.outcome){
    CheckinOutcome.GO -> id ?:"Write first couldn’t take it"
    CheckinOutcome.PASS -> "Passed: "+v.why.replaceFirstChar{it.lowercase()}
    CheckinOutcome.STOP -> v.why
}

// The armed minute came (§2.3): the verdict, the letter handed over on a Go, a line in the log, and the next minute armed
// unless the verdict was Stop. Its window passes either way.
fun checkinNow(app:TallyApp,book:String,now:Long=System.currentTimeMillis()){
    val slot=checkinArmed(app,book)
    val s=checkinState(app,book,now)
    val v=checkinVerdict(s.plan,s.facts,event=slot?.event)
    var id:String?=null
    if(v.outcome==CheckinOutcome.GO){
        val plan=CHECKIN_ID+UUID.randomUUID()
        val topic=v.topic.orEmpty()
        if(Features.on(app).any{runCatching{it.writeFirst(app,book,plan,topic,now)}.getOrDefault(false)})id=plan
    }
    checkinNote(app,book,CheckinEntry(now,checkinWhat(v,id),if(slot?.event!=null)"event" else "window",slot?.windowStart))
    if(v.outcome==CheckinOutcome.STOP)checkinClear(app,book)
    else checkinArm(app,book,now,after=if(slot!=null && now>=slot.at)slot.windowEnd else now)
    app.changed()
}

// At its minute; no network needed, since it makes no request.
class CheckinWorker(ctx:Context,params:WorkerParameters):Worker(ctx,params){
    private val app=ctx.applicationContext as TallyApp
    override fun doWork():Result{
        val book=inputData.getString("book") ?:return Result.success()
        // A decision that broke still arms the next minute (the sweep would, later).
        runCatching{checkinNow(app,book)}.onFailure{runCatching{checkinArm(app,book)}}
        return Result.success()
    }
}

// Every profile that has a rhythm.
private fun checkinBooks(app:TallyApp):List<String> =
    runCatching{app.tape.library().map{it.id}}.getOrDefault(emptyList()).filter{checkinPlanOf(app,it).on}

// At start, after a restore and with the breaker back on: each profile with a rhythm and no work waiting gets its stored
// minute back while that is still ahead, else the next one. Work already queued stays as it is.
fun checkinRecover(app:TallyApp){
    val now=System.currentTimeMillis()
    val books=checkinBooks(app)
    if(books.isNotEmpty())checkinSweepInstall(app)
    for(book in books){
        if(checkinWaiting(app,book))continue
        val slot=checkinArmed(app,book)
        if(slot!=null && slot.at>now)OnTime.enqueue(app,Timed(checkinWork(book),CheckinWorker::class.java,workDataOf("book" to book),slot.at))
        else runCatching{checkinArm(app,book,now)}
    }
}

// The breaker off (or Write first's): every armed minute is cancelled. The settings stay.
fun checkinDisarm(app:TallyApp){
    checkinSweepCancel(app)
    for(book in runCatching{app.tape.library().map{it.id}}.getOrDefault(emptyList()))runCatching{OnTime.cancel(app,checkinWork(book))}
}

// An exchange ended: the owner wrote and she answered. The facts changed (the idle time starts again, misses reset, and
// three unanswered letters lift), so the minute is armed again.
fun checkinChatFree(app:TallyApp,book:String){
    if(checkinPlanOf(app,book).on)checkinArm(app,book)
}

// Tally came to the front: the open profile gets its minute if it has none ahead (Write first was turned on since).
fun checkinResumed(app:TallyApp){
    val book=runCatching{app.tape.currentId()}.getOrNull() ?:return
    if(!app.allows(Module.CHECKIN) || !checkinPlanOf(app,book).on)return
    val slot=checkinArmed(app,book)
    if(slot==null || slot.at<=System.currentTimeMillis())checkinArm(app,book)
}

// One line under Lately: when, what happened, and the letter's text when it was held back (shown on tap).
data class CheckinLine(val at:Long,val label:String,val text:String?=null)

// The last six decisions, newest first, with each Go read through its plan's outcome and Write first's drop log.
fun checkinLately(log:List<CheckinEntry>,outcomes:Map<String,String>,drops:Map<String,Pair<String,String>>,
                  zone:ZoneId=ZoneId.systemDefault(),locale:Locale=Locale.getDefault(),count:Int=6):List<CheckinLine> =
    log.takeLast(count).reversed().map{e->
        val what=if(!isCheckin(e.what))e.what else when(outcomes[e.what]){
            "open" -> "Asked to write"
            "written" -> "Written"
            "quiet" -> "Tally chose not to write"
            "held" -> "Not sent: "+(drops[e.what]?.first ?:"it was held back")
            "failed" -> "Couldn’t be written"
            "expired","interrupted" -> "Not written in time"
            "superseded" -> "Not sent: a letter came first"
            "paused" -> "Not sent: Write first was turned off"
            "cancelled" -> "Cancelled"
            else -> "Asked to write"
        }
        val held=if(isCheckin(e.what) && outcomes[e.what]=="held")drops[e.what]?.second else null
        CheckinLine(e.at,checkinStamp(e.at,zone,locale)+" · "+what,held)
    }

fun checkinStamp(t:Long,zone:ZoneId=ZoneId.systemDefault(),locale:Locale=Locale.getDefault()):String=
    DateTimeFormatter.ofPattern("EEE h:mm a",locale).format(Instant.ofEpochMilli(t).atZone(zone))

// Write first's drops by plan: why, and the letter's text.
fun checkinDrops(app:TallyApp,book:String):Map<String,Pair<String,String>> =
    checkinDropsRead(runCatching{app.tape.setting(checkinDropsKey(book))}.getOrNull())
fun checkinDropsRead(v:String?):Map<String,Pair<String,String>> = if(v.isNullOrBlank())emptyMap() else runCatching{
    Json.parseToJsonElement(v).jsonArray.mapNotNull{e->
        val o=e as? JsonObject ?:return@mapNotNull null
        fun s(k:String)=(o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        s("plan").takeIf{it.isNotEmpty()}?.let{it to (s("reason") to s("text"))}
    }.toMap()
}.getOrDefault(emptyMap())

// "Next" on the page: the window, never the minute, so the surprise stays.
fun checkinNext(slot:CheckinSlot?,facts:CheckinFacts,plan:CheckinPlan,zone:ZoneId=ZoneId.systemDefault()):String{
    if(!plan.on)return "Off"
    if(facts.unanswered>=CHECKIN_UNANSWERED)return "Waiting for your letter."
    if(facts.answered<CHECKIN_EXCHANGES)return "After a few more letters between you."
    if(slot==null)return "Nothing planned yet."
    val at=Instant.ofEpochMilli(slot.at).atZone(zone)
    val days=ChronoUnit.DAYS.between(Instant.ofEpochMilli(facts.now).atZone(zone).toLocalDate(),at.toLocalDate())
    val part=when{at.hour<12->"morning";at.hour<17->"afternoon";else->"evening"}
    val day=when(days){
        0L -> "this $part"
        1L -> "tomorrow $part"
        else -> at.dayOfWeek.getDisplayName(TextStyle.FULL,Locale.ENGLISH)+" "+part
    }
    return "Sometime $day, if nothing else is going on."
}
