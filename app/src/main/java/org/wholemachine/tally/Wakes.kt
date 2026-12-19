package org.wholemachine.tally

import android.app.*
import android.content.*
import android.os.Build
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object Wakes {
    private const val CHANNEL="letters"
    private const val SWEEP="tally-sweep"
    fun install(app:Context) {
        val m=app.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(CHANNEL,"Agenda and letters",NotificationManager.IMPORTANCE_DEFAULT))
        val periodic=PeriodicWorkRequestBuilder<AgendaWorker>(15,TimeUnit.MINUTES)
            .setInitialDelay(15,TimeUnit.MINUTES).build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(SWEEP,ExistingPeriodicWorkPolicy.KEEP,periodic)
    }
    fun schedule(app:Context,p:Plan, at:Long?=p.due) {
        if (at==null) return
        OnTime.enqueue(app,Timed("tally-due-"+p.id,AgendaWorker::class.java,workDataOf("item" to p.id),at,network=p.mode=="wake"))
    }
    fun cancel(app:Context,id:String) {
        OnTime.cancel(app,"tally-due-"+id)
    }
    // held: the time quiet hours or the daily budget moved this plan to. It runs then, still about the letter at at.
    fun consider(app:Context,book:String,seq:Long,at:Long,held:Long=0L) {
        OnTime.enqueue(app,Timed("plan-$book",ConsiderWorker::class.java,
            workDataOf("book" to book,"seq" to seq,"at" to at,"held" to held),held,network=true))
    }
    fun notify(app:Context,p:Plan,letter:Boolean) {
        // Her letters (hands-free replies, delayed replies and Write first letters) are postmarked (Notices.kt): her
        // opening lines under her name, with a reply box, silently in quiet hours. p.id is the letter's turn.
        if(letter){(app.applicationContext as? TallyApp)?.let{postmark(it,p.book,p.id)};return}
        val m=app.getSystemService(NotificationManager::class.java)
        // A reminder notifies here, on a phone that never turned on Write first. Every reminder relies on this creation.
        m.createNotificationChannel(NotificationChannel(CHANNEL,"Agenda and letters",NotificationManager.IMPORTANCE_DEFAULT))
        if(!m.areNotificationsEnabled()) return
        val id=p.id.hashCode()
        val open=Intent(app,MainActivity::class.java).apply {
            flags=Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("agenda",true)
        }
        val tap=PendingIntent.getActivity(app,id,open,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // A reminder the owner set rings, also in quiet hours.
        val message=Notification.Builder(app,CHANNEL).setSmallIcon(R.drawable.notification)
            .setContentTitle("Tally · Reminder").setContentText(p.topic)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(tap).build()
        runCatching { m.notify(id,message) }
    }
}

// Separate post-turn planning. No timeline, tool descriptions or fabricated user
// utterances are added to normal chat. A sequence can be billed for planning once.
class ConsiderWorker(ctx:Context, params:WorkerParameters):Worker(ctx,params) {
    private val app = ctx.applicationContext as TallyApp
    private val api = Transport(app.client)
    override fun onStopped() { api.stop(); super.onStopped() }
    override fun doWork():Result = run {
        val id=inputData.getString("book") ?: return@run Result.success()
        val seq=inputData.getLong("seq",-1)
        val at=inputData.getLong("at",0)
        val db=app.tape
        val now=System.currentTimeMillis()
        // A plan held by quiet hours or the daily budget gets its hour from the time it was held to, and more when
        // Android runs it late (Quiet.kt).
        if (!app.allows(Module.FIRST) || now>planDeadline(at,inputData.getLong("held",0L))) return@run Result.success()
        // Asked before the claim, so a held plan can still be claimed when it runs again. A plan that would wait
        // more than a day and a half after its letter isn't made.
        var counted=false
        if (db.awake(id) && db.currentId()==id && db.latest(id)==seq) {
            val allowance=Unattended.askFor(app,"first","plan/$id/$seq",now)
            if (!allowance.ok) {
                val keep=allowance.at-at<=36*3600000L
                db.setPlanningStatus(id,(if(keep)"Held. " else "Skipped. ")+allowance.why)
                app.changed()
                if (keep) Wakes.consider(app,id,seq,at,allowance.at)
                // Skipped, it has no new time on the Quiet hours page.
                else Unattended.forget(app,"plan/$id/$seq")
                return@run Result.success()
            }
            counted=true
        }
        // Claimed already, by a run Android stopped and is running again: this run makes no request.
        if (!db.claimPlanner(id,seq)) { if (counted) Unattended.giveBack(app,now); return@run Result.success() }
        try {
            val secret=db.account() ?: return@run Result.success()
            val book=db.load(id)
            val last=book.letters.lastOrNull() ?:return@run Result.success()
            if (last.answer==null || last.outgoing || db.latest(id)!=seq || book.memory.marks[last.id]==Marking.EXCLUDE) return@run Result.success()
            val plan=decision(api.receive(planFrame(book,at),secret){},id,at)
            val idea=linkReturn(plan,book,app.allows(Module.MEMORY))
            if (app.allows(Module.FIRST) && idea!=null && db.add(idea,seq)) {
                Wakes.schedule(app,idea)
                db.setPlanningStatus(id,"One item added")
            } else db.setPlanningStatus(id,"No new item")
        } catch (e:Exception) {
            if (!isStopped) db.setPlanningStatus(id,if (e is RequestIssue) e.human else "Couldn’t plan this time")
        } finally { app.changed() }
        Result.success()
    }
}

// The worker reads real due items. The periodic sweep itself costs no inference.
// Commit a claim before network I/O. An interrupted call is never rebilled by a restart.
class AgendaWorker(ctx:Context, params:WorkerParameters):Worker(ctx,params) {
    private val app=ctx.applicationContext as TallyApp
    private val api=Transport(app.client)
    override fun onStopped() { api.stop(); super.onStopped() }
    override fun doWork():Result = run {
        val db=app.tape
        val now=System.currentTimeMillis()
        val target=inputData.getString("item")
        if(!app.allows(Module.SCHEDULE))return@run Result.success()
        // An item's own worker can start a little before its time, when the phone's clock was set back after the
        // item was scheduled. It comes back at that time instead of leaving the item to the next sweep.
        if(target!=null)db.agenda().firstOrNull{it.id==target && it.state=="open" && (it.due ?:0L)>now}?.let{
            Wakes.schedule(app,it)
            return@run Result.success()
        }
        var retry=false
        for(p in db.agenda(onlyDue=now).filter { target==null || target==it.id }.sortedBy { it.mode=="wake" }) {
            if (isStopped || !app.allows(Module.SCHEDULE)) break
            if (p.attempt>0) {
                if (now-p.attempt>600000L) db.closePlan(p,"interrupted")
                continue
            }
            if (p.mode=="alert") {
                if (db.closePlan(p,"due")) Wakes.notify(app,p,false)
                app.changed()
                continue
            }
            if (p.mode!="wake" || app.meeting.value.active || !app.allows(Module.FIRST) || !db.awake(p.book) || db.currentId()!=p.book) continue
            if (now-requireNotNull(p.due)>86400000L) { db.closePlan(p,"expired"); app.changed(); continue }
            if (p.origin=="model" && nightEnd(now)>now) continue
            val seq=db.latest(p.book)
            val book=db.load(p.book)
            if(p.source.isNotBlank()){
                if(!app.allows(Module.MEMORY))continue
                if(!book.memory.enabled || book.memoryItems().none{it.source.id==p.source && it.canRecall}){
                    db.closePlan(p,"superseded");app.changed();continue
                }
            }
            if(!app.allows(Module.FIRST))continue
            val secret=app.connection(p.book)
            if (secret==null || !book.openToALetter()) continue
            val net=app.getSystemService(android.net.ConnectivityManager::class.java)
            if (net.activeNetwork==null) { retry=true; continue }
            // Quiet hours and the daily budget hold the letter. The item stays open and is tried again then: its own
            // worker moves to that time. The sweep, back every 15 minutes, never replaces that worker, which can be
            // writing this letter right now after its own allowed ask spent the last of the budget.
            val allowance=Unattended.askFor(app,"first",p.id,now)
            if (!allowance.ok) { if (target!=null) Wakes.schedule(app,p,allowance.at); continue }
            // The sweep and the item's own worker can both reach a held letter at once (Android runs them together
            // when the phone wakes). The one that loses the claim makes no request and gives its count back.
            if (!db.claim(p,now)) { Unattended.giveBack(app,now); continue }
            try {
                if (db.latest(p.book)!=seq || db.currentId()!=p.book || !db.awake(p.book) || isStopped ||
                    (p.source.isNotBlank() && !app.allows(Module.MEMORY))) {
                    db.closePlan(p,"superseded")
                    continue
                }
                // A Write first letter knows Tally's world too (World.kt): the note in words, never a picture.
                // In a profile of another time it is dated on her calendar and goes to its era's writer (Era.kt).
                val request=app.worldly(book,p.id,followUp(book,p,now,app.allows(Module.MEMORY),app.era(p.book)).stamped(book.replies.dateline && app.allows(Module.DATELINE)),null)
                val msg=api.receive(request,secret){}.trim()
                val last = book.visibleHistory().lastOrNull{it.answer!=null}
                if (passedQuietly(msg) || !app.allows(Module.FIRST) || (p.source.isNotBlank() && !app.allows(Module.MEMORY))) db.closePlan(p,"quiet")
                // L3 (AgendaVoice.kt): a letter of hers that leaks the cue, reads like a form letter, presses about the
                // silence, asks too much or repeats her last one is held back unseen, and logged with its text.
                else if (AgendaVoice.held(app,book,p,msg,now)) db.closePlan(p,"held")
                else if (app.allows(Module.NOTE_CHECK) && p.origin=="model" && !SpeechApi(app).worthSending(p.topic,last?.let { it.user+"\n"+it.answer }.orEmpty(),msg)) {
                    AgendaVoice.log(app,p,AgendaVoice.REVIEWED,msg,now)
                    db.closePlan(p,"held")
                }
                else if (!isStopped && app.allows(Module.FIRST) && db.closePlan(p,"written",msg,seq,request.recalled)) {
                    // The letter is on the tape, so its note's news has been told.
                    request.world?.let{app.worldTold(it)}
                    Wakes.notify(app,p,true)
                }
            } catch (_:Exception) { db.closePlan(p,"failed") }
            finally { app.changed() }
        }
        if(retry && target!=null && runAttemptCount<3) Result.retry() else Result.success()
    }
}
