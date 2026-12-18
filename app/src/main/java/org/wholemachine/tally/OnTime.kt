package org.wholemachine.tally

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

// Timed background work that comes at its time on a real phone. WorkManager alone waits out Doze and App Standby, so
// overnight a letter due at 7:30 can come an hour late, often only when the phone is picked up. Each timed work is
// enqueued exactly as before (its delayed request survives a restart) and, from Android 12, also gets an exact alarm
// that may fire in Doze. At the alarm a short expedited worker looks at the unique work: still waiting on its delay,
// it is updated in place to run now as an expedited job, which Doze, App Standby and their network limits let through.
// Running, finished, cancelled or gone, it is left alone. updateWork leaves a run in progress alone (APPLIED_FOR_NEXT_RUN)
// and never revives finished work (NOT_APPLIED), where REPLACE would cancel a run that started a moment before.
// Then the look stays while WorkManager runs anything in this process (see guard).
// Below Android 12 nothing changes: there an alarm could start only a plain job, which Doze stops again when the
// alarm's ten seconds of allowance end, so a letter would be cut off rather than late.

// A unique work with a time: its worker and input as the request had them. network: it needs a connection.
// retry: a LINEAR backoff in ms, 0 keeps WorkManager's default.
data class Timed(val name:String,val worker:Class<out ListenableWorker>,val input:Data,val at:Long,val network:Boolean=false,
                 val tags:Set<String> = emptySet(),val retry:Long=0L)

// How a timed work is enqueued at now. Expedited work can't be delayed, and before Android 12 an expedited worker needs
// a foreground notification (getForegroundInfo) that these workers don't have, so there it is enqueued plainly.
class OnTimePlan(val delay:Long,val expedited:Boolean)
fun onTimePlan(at:Long,now:Long,sdk:Int,promote:Boolean=false)=
    if(promote || at<=now)OnTimePlan(0L,sdk>=Build.VERSION_CODES.S) else OnTimePlan(at-now,false)

// The request as the call site built it before, or promoted by its alarm: no delay, expedited where Android allows it.
fun Timed.request(now:Long,sdk:Int,promote:Boolean=false,id:UUID?=null):OneTimeWorkRequest{
    val plan=onTimePlan(at,now,sdk,promote)
    val b=OneTimeWorkRequest.Builder(worker).setInputData(input)
    tags.forEach{b.addTag(it)}
    if(network)b.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
    if(retry>0L)b.setBackoffCriteria(BackoffPolicy.LINEAR,retry,TimeUnit.MILLISECONDS)
    if(plan.expedited)b.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
    if(plan.delay>0L)b.setInitialDelay(plan.delay,TimeUnit.MILLISECONDS)
    id?.let{b.setId(it)}
    return b.build()
}

// The alarm carries its work whole, and the ledger keeps the same text through a restart.
fun Timed.pack():String=buildJsonObject{
    put("name",name);put("worker",worker.name);put("input",Base64.getEncoder().encodeToString(input.toByteArray()))
    put("at",at);put("network",network);putJsonArray("tags"){tags.forEach{add(it)}};put("retry",retry)
}.toString()
fun unpackTimed(text:String?):Timed?=runCatching{
    val o=Json.parseToJsonElement(text!!).jsonObject
    fun word(k:String)=o.getValue(k).jsonPrimitive.content
    Timed(word("name"),Class.forName(word("worker")).asSubclass(ListenableWorker::class.java),
        Data.fromByteArray(Base64.getDecoder().decode(word("input"))),o.getValue("at").jsonPrimitive.long,
        o["network"]?.jsonPrimitive?.boolean==true,o["tags"]?.jsonArray?.map{it.jsonPrimitive.content}?.toSet().orEmpty(),
        o["retry"]?.jsonPrimitive?.long ?:0L)
}.getOrNull()

// What the alarm does with its unique work at now (at: the alarm's time). A run in progress is never touched, and
// finished, cancelled or missing work never comes back. WorkManager counts a delay from the moment it enqueued the
// work, a little after the alarm was set, so work due within ONTIME_EARLY of the alarm is the alarm's own. Work due
// later (kept from an earlier enqueue, or waiting out a retry) gets the alarm again at its own time.
const val ONTIME_EARLY=30_000L
enum class OnTimeStep{PROMOTE,REARM,NONE}
class OnTimeMove(val step:OnTimeStep,val id:UUID?=null,val at:Long=0L)
fun onTimeMove(infos:List<WorkInfo>,at:Long,now:Long):OnTimeMove{
    if(infos.any{it.state==WorkInfo.State.RUNNING})return OnTimeMove(OnTimeStep.NONE)
    val w=infos.firstOrNull{it.state==WorkInfo.State.ENQUEUED} ?:return OnTimeMove(OnTimeStep.NONE)
    val next=w.nextScheduleTimeMillis
    return when{
        next==Long.MAX_VALUE->OnTimeMove(OnTimeStep.NONE)
        next<=now || (now>=at && next<=at+ONTIME_EARLY)->OnTimeMove(OnTimeStep.PROMOTE,w.id)
        else->OnTimeMove(OnTimeStep.REARM,w.id,next)
    }
}

// The look keeps guarding while any work but a look is running.
fun onTimeGuards(running:List<WorkInfo>)=running.any{it.state==WorkInfo.State.RUNNING && OnTime.CHECK !in it.tags}

object OnTime{
    const val ACTION="org.wholemachine.tally.ONTIME"
    const val EXTRA="timed"
    const val CHECK="ontime-check"
    internal const val WAIT=8L
    private const val GUARD=9*60_000L
    private fun ledger(ctx:Context)=ctx.getSharedPreferences("ontime",Context.MODE_PRIVATE)

    // Instead of a bare enqueueUniqueWork(name, policy, request with a delay). Due now, it runs as an expedited job where
    // Android has them. Due later, it is enqueued as before and gets its alarm. alarm=false: a backstop no one waits for.
    // Work kept by KEEP keeps its alarm; work replaced without a new one loses it.
    fun enqueue(ctx:Context,t:Timed,policy:ExistingWorkPolicy=ExistingWorkPolicy.REPLACE,alarm:Boolean=true){
        val now=System.currentTimeMillis()
        WorkManager.getInstance(ctx).enqueueUniqueWork(t.name,policy,t.request(now,Build.VERSION.SDK_INT))
        runCatching{if(alarm && t.at>now)arm(ctx,t) else if(policy==ExistingWorkPolicy.REPLACE)disarm(ctx,t.name)}
    }
    // Instead of cancelUniqueWork(name): its alarm goes too.
    fun cancel(ctx:Context,name:String){
        WorkManager.getInstance(ctx).cancelUniqueWork(name)
        runCatching{disarm(ctx,name)}
    }

    // One alarm per unique work, the name being the intent's data. The ledger keeps the work for a restart, and for
    // the permission granted later (on Android 12 the owner can take SCHEDULE_EXACT_ALARM away).
    private fun alarmIntent(ctx:Context,name:String,payload:String?,flags:Int):PendingIntent?=PendingIntent.getBroadcast(ctx,0,
        Intent(ctx,OnTimeReceiver::class.java).setAction(ACTION).setData(Uri.fromParts("ontime",name,null))
            .apply{if(payload!=null)putExtra(EXTRA,payload)},flags or PendingIntent.FLAG_IMMUTABLE)
    internal fun arm(ctx:Context,t:Timed){
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.S)return
        val payload=t.pack()
        ledger(ctx).edit().putString(t.name,payload).apply()
        val alarms=ctx.getSystemService(AlarmManager::class.java) ?:return
        if(!alarms.canScheduleExactAlarms())return
        val pending=alarmIntent(ctx,t.name,payload,PendingIntent.FLAG_UPDATE_CURRENT) ?:return
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,t.at,pending)
    }
    internal fun disarm(ctx:Context,name:String){
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.S)return
        forget(ctx,name)
        alarmIntent(ctx,name,null,PendingIntent.FLAG_NO_CREATE)?.let{
            ctx.getSystemService(AlarmManager::class.java)?.cancel(it)
            it.cancel()
        }
    }
    private fun forget(ctx:Context,name:String)=ledger(ctx).edit().remove(name).apply()

    // The receiver's only job: one short expedited worker looks, off the main thread and kept alive by its own job.
    // payload: one timed work, or "" for every ledger line. network: the work needs a connection, and an expedited job
    // gets past Doze's network block only with a connection constraint of its own.
    internal fun check(ctx:Context,payload:String,network:Boolean):Operation{
        val b=OneTimeWorkRequest.Builder(OnTimeWorker::class.java).setInputData(workDataOf(EXTRA to payload)).addTag(CHECK)
        if(network)b.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S)b.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        return WorkManager.getInstance(ctx).enqueue(b.build())
    }
    // Whenever this process enqueues or updates work, WorkManager also starts here whatever is due: the timed work
    // itself if its time came before the look, or a sweep that waited out Doze. Such a run has no job of its own to keep
    // the phone awake and online, so the look, an expedited job, stays until it is done (at most GUARD, under the
    // ten-minute limit of a job). Other looks don't count, so two never wait on each other. It waits suspended, holding
    // none of WorkManager's few worker threads (two to four): the work it waits for needs one to run, and looks holding
    // them all (alarms falling due together at the end of quiet hours) would keep every letter waiting until GUARD.
    internal suspend fun guard(ctx:Context){
        val work=WorkManager.getInstance(ctx)
        val until=System.currentTimeMillis()+GUARD
        while(System.currentTimeMillis()<until && withContext(Dispatchers.IO){
                onTimeGuards(work.getWorkInfos(WorkQuery.fromStates(WorkInfo.State.RUNNING)).get(WAIT,TimeUnit.SECONDS))})
            delay(1_000L)
    }
    // At the alarm, or for a ledger line after a restart.
    internal fun fire(ctx:Context,t:Timed,now:Long=System.currentTimeMillis()){
        val work=WorkManager.getInstance(ctx)
        val move=onTimeMove(work.getWorkInfosForUniqueWork(t.name).get(WAIT,TimeUnit.SECONDS),t.at,now)
        when(move.step){
            OnTimeStep.PROMOTE->{
                forget(ctx,t.name)
                work.updateWork(t.request(now,Build.VERSION.SDK_INT,promote=true,id=move.id)).get(WAIT,TimeUnit.SECONDS)
            }
            OnTimeStep.REARM->arm(ctx,t.copy(at=move.at))
            OnTimeStep.NONE->forget(ctx,t.name)
        }
    }
    // After a restart (alarms don't survive one), an update, or the exact alarm permission granted: each ledger line gets
    // its alarm again, or runs now if its time passed meanwhile. Also when Tally opens (HomeModel): a force stop clears
    // the alarms, and a stopped app hears of no restart until it is opened again.
    internal fun rearm(ctx:Context){
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.S)return
        val now=System.currentTimeMillis()
        for((name,v) in ledger(ctx).all){
            val t=unpackTimed(v as? String)
            if(t==null)forget(ctx,name) else runCatching{fire(ctx,t,now)}
        }
    }
}

// Not exported: the alarms' own intents and three system broadcasts reach it. It hands the work to OnTimeWorker at once.
// The alarm keeps the phone awake only while its broadcast is open (AlarmManager), and WorkManager stores the look and
// hands it to Android on a thread of its own after onReceive returns. So the broadcast stays open until it has, at most
// WAIT seconds: otherwise a sleeping phone could fall asleep again first, and the look, with the letter, would wait
// for its next wake.
class OnTimeReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.S)return
        val ctx=context.applicationContext
        val (payload,network)=when(intent.action){
            OnTime.ACTION->{
                val one=intent.getStringExtra(OnTime.EXTRA) ?:return
                one to (unpackTimed(one) ?:return).network
            }
            Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED->"" to false
            else->return
        }
        val open=goAsync()
        Thread{
            try{runCatching{OnTime.check(ctx,payload,network).result.get(OnTime.WAIT,TimeUnit.SECONDS)}}
            finally{open.finish()}
        }.start()
    }
}
// One look at one timed work, then the guard, or one pass over the ledger. Never retried: a missed look leaves the
// work to WorkManager's own timing, as before. A coroutine worker, so the guard waits without a thread (guard).
class OnTimeWorker(ctx:Context,params:WorkerParameters):CoroutineWorker(ctx,params){
    override suspend fun doWork():Result{
        val payload=inputData.getString(OnTime.EXTRA) ?:return Result.success()
        if(payload.isEmpty()){withContext(Dispatchers.IO){runCatching{OnTime.rearm(applicationContext)}};return Result.success()}
        withContext(Dispatchers.IO){runCatching{unpackTimed(payload)?.let{OnTime.fire(applicationContext,it)}}}
        runCatching{OnTime.guard(applicationContext)}
        return Result.success()
    }
}
