package org.wholemachine.tally

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

// The event path (design-checkin §2.3b, research option B, FID's shape). Every 15 minutes a free sweep reads Tally's world
// for the open profile as a preview that writes nothing (TallyApp.worldLines) and scores, locally, the lines that are new
// since the last sweep, by source and tier. The best one at or over the threshold may pull the armed minute of the window
// it falls in earlier (20 to 90 minutes after it, Checkin.kt), with its reason in her topic. It never adds a letter: the
// day's cap, the doubled gap and every gate at the minute stay as they are. No network and no paid call. The optional
// JEV gate of option B ("would a correspondent write about this now?") isn't built: off by default, the local score
// decides. WorkManager's 15 minutes are inexact and Doze defers them; nothing here is urgent.
private const val CHECKIN_SWEEP="checkin-sweep"
// The lines the sweep has seen, as short hashes, the last 64 kept.
private const val CHECKIN_SEEN=64
// A new line must score this much to wake her.
const val CHECKIN_THRESHOLD=0.6

fun checkinSeenKey(book:String)="checkin/seen/"+book

// Weights by source (the registry's ids) and tier: what changes around the letters without a letter from her. The board
// (a stone played), a bet (falling due, or settled by the writer), a meeting the writer recorded, the On this day letter
// (an ambient line of Year in letters; its news is her own year letter, which weighs nothing). Errand results and letters
// by post arrive as her own letters; the agenda's news is a reminder set from her own letter; chapters, the volume,
// quiet hours, the outbox and specialists are nothing to write about. They weigh nothing.
private val checkinWeights:Map<String,Map<Tier,Double>> = mapOf(
    "go" to mapOf(Tier.NOW to 0.8,Tier.NEWS to 0.8),
    "wagers" to mapOf(Tier.NEWS to 0.8,Tier.NOW to 0.64),
    "meetings" to mapOf(Tier.NEWS to 0.7),
    "lookback" to mapOf(Tier.AMBIENT to 0.6),
)
fun checkinScore(source:String,line:WorldLine):Double{
    // The board wakes her for the writer's stone, when the move is hers again; her own move changes it too, and is none.
    if(source=="go" && !line.text.contains("it's your move"))return 0.0
    return checkinWeights[source]?.get(line.tier) ?:0.0
}

fun checkinHash(source:String,line:WorldLine):String=MessageDigest.getInstance("SHA-256")
    .digest((source+"\n"+line.text).toByteArray()).take(8).joinToString(""){"%02x".format(it)}
fun checkinSeenPacked(lines:List<Pair<String,WorldLine>>)=lines.map{checkinHash(it.first,it.second)}.distinct().take(CHECKIN_SEEN).joinToString(",")
fun checkinSeenRead(v:String?)=v.orEmpty().split(',').filter{it.isNotBlank()}.toSet()

// Why she writes, for her topic: "of something new around your letters, "…"", the line's one-line form, quoted.
fun checkinReason(line:WorldLine):String=
    "of something new around your letters, "+worldQuote((line.short?.takeIf{it.isNotBlank()} ?:line.text).lineSequence().first(),140)

// The event among lines not seen before: the best scored at or over the threshold, or null. A NEWS line happened at its
// own time; any other line, at the sweep that found it. One found in quiet hours pulls only a minute that may be drawn:
// the morning's, for one in the night (nextCheckin).
fun checkinEvent(lines:List<Pair<String,WorldLine>>,seen:Set<String>,now:Long):CheckinEvent?{
    val best=lines.filter{checkinHash(it.first,it.second) !in seen}.map{it to checkinScore(it.first,it.second)}
        .filter{it.second>=CHECKIN_THRESHOLD}.maxByOrNull{it.second} ?:return null
    val line=best.first.second
    return CheckinEvent(line.at.takeIf{it in 1..now} ?:now,checkinReason(line))
}

// An armed minute this close (either side) is the worker's: the sweep leaves it alone.
private const val CHECKIN_NEAR=15*60_000L

// Whether the sweep arms the minute again: when nothing is armed, or the armed minute is more than a quarter of an hour
// away (or long past, its worker lost) and no event pulled it. Arming again is free, and unchanged facts give the same
// minute; changed ones (an exchange finished in the background: a letter by post, Post it later, a reply from a
// notification, none of which runs chatFree) lift a stop or shorten the wait, as chatFree would.
fun checkinRearms(armed:CheckinSlot?,now:Long):Boolean=
    armed==null || (armed.at !in now-CHECKIN_NEAR..now+CHECKIN_NEAR && !(armed.event!=null && armed.at>now))

// One sweep for the open profile with a rhythm. The first only learns what stands.
fun checkinSweep(app:TallyApp,now:Long=System.currentTimeMillis()){
    if(!app.allows(Module.CHECKIN))return
    val book=app.tape.currentId() ?:return
    if(!checkinPlanOf(app,book).on)return
    val lines=app.worldLines(book,now).filter{it.first!=CheckinFeature.id}
    val key=checkinSeenKey(book)
    val old=app.tape.setting(key)
    app.tape.configure(key,checkinSeenPacked(lines))
    val event=if(old==null)null else checkinEvent(lines,checkinSeenRead(old),now)
    if(checkinRearms(checkinArmed(app,book),now))checkinArm(app,book,now,event=event)
}

class CheckinSweepWorker(ctx:Context,params:WorkerParameters):Worker(ctx,params){
    private val app=ctx.applicationContext as TallyApp
    override fun doWork():Result{
        runCatching{checkinSweep(app)}
        return Result.success()
    }
}

// Installed while some profile has a rhythm; kept as it is when already there.
fun checkinSweepInstall(app:TallyApp){
    runCatching{
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(CHECKIN_SWEEP,ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CheckinSweepWorker>(15,TimeUnit.MINUTES).setInitialDelay(15,TimeUnit.MINUTES).build())
    }
}
fun checkinSweepCancel(app:TallyApp){
    runCatching{WorkManager.getInstance(app).cancelUniqueWork(CHECKIN_SWEEP)}
}
