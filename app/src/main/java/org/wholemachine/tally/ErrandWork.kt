package org.wholemachine.tally

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import androidx.core.app.NotificationCompat
import androidx.lifecycle.viewModelScope
import androidx.work.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val MINUTE=60_000L
private const val HOUR=3_600_000L
private const val DAY=86_400_000L
private const val STOPPED="Android stopped this errand before it finished. Retry when you’re ready."
private const val OFF_HERE="Errands are off for this profile."

data class Errand(val id:String,val book:String,val created:Long,val kind:String,val question:String,val due:Long,
                  val web:Int=0,val records:Boolean=false,val query:String="",val reply:String="",val replied:Long=0,
                  val baseline:String="",val state:String="planned",val why:String="",val wait:Long=0,val attempt:Long=0,
                  val finished:Long=0,val sources:String="",val letter:String=""){
    val check get()=kind=="check"
    val open get()=state=="planned" || state=="running" || state=="ready"
    val next get()=maxOf(due,wait)
}
fun errandSourcesLabel(e:Errand)=listOfNotNull(when(e.web){1->"Web";2->"Web page";else->null},"My records".takeIf{e.records}).joinToString(" + ")

// Rows live in the errands table. Creation, cancellation and every outcome also go on the tape.
class ErrandStore(private val app:TallyApp){
    private val tape get()=app.tape
    private fun heal(){if(!healed){createErrands(tape.writableDatabase);healed=true}}
    private val db:SQLiteDatabase get(){heal();return tape.writableDatabase}
    private fun rows(where:String,args:Array<String>):List<Errand> = db.rawQuery("SELECT id,book,created,kind,question,due,web,records,"+
        "query,reply,replied,baseline,state,why,wait,attempt,finished,sources,letter FROM errands WHERE "+where+" ORDER BY created DESC,rowid DESC",args).use{c->
        buildList{while(c.moveToNext())add(Errand(c.getString(0),c.getString(1),c.getLong(2),c.getString(3),c.getString(4),c.getLong(5),
            c.getInt(6),c.getInt(7)!=0,c.getString(8),c.getString(9),c.getLong(10),c.getString(11),c.getString(12),c.getString(13),
            c.getLong(14),c.getLong(15),c.getLong(16),c.getString(17),c.getString(18)))}
    }
    fun list(book:String)=rows("book=?",arrayOf(book))
    fun get(id:String)=rows("id=?",arrayOf(id)).firstOrNull()
    fun checking(book:String,reply:String)=rows("book=? AND reply=? AND kind='check'",arrayOf(book,reply)).firstOrNull()
    fun none()=!db.rawQuery("SELECT 1 FROM errands LIMIT 1",null).use{it.moveToFirst()}

    // Off for every profile until the owner turns it on. Turning it off pauses what is planned.
    fun enabled(book:String)=tape.setting("errands/"+book)=="1"
    fun enable(book:String,on:Boolean){
        tape.configure("errands/"+book,if(on)"1" else "0")
        if(on)db.update("errands",ContentValues().apply{put("why","")},"book=? AND state='planned' AND why=?",arrayOf(book,OFF_HERE))
        for(e in rows("book=? AND state IN ('planned','ready')",arrayOf(book)))if(on)schedule(e) else unschedule(e.id)
        app.changed()
    }

    fun create(e:Errand,now:Long=System.currentTimeMillis()):Boolean{
        require(isErrand(e.id) && e.question.isNotBlank() && (e.web>0 || e.records) && e.due>now-MINUTE)
        if(!app.allows(Module.ERRANDS) || !enabled(e.book))return false
        heal()
        val body=(if(e.check)"Check again · " else "Look into it · ")+e.question.errandShown()+
            "\nDue "+localDate(e.due).toLocalDateTime().withNano(0)+"\nSources "+errandSourcesLabel(e)
        if(!tape.errand(e.book,e.id,"plan",body,
                "INSERT INTO errands(id,book,created,kind,question,due,web,records,query,reply,replied,baseline,state) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,'planned')",
                arrayOf<Any?>(e.id,e.book,now,e.kind,e.question,e.due,e.web,if(e.records)1 else 0,e.query,e.reply,e.replied,e.baseline)))return false
        schedule(e.copy(created=now))
        app.changed()
        return true
    }
    // Check again: the same request as the reply, compared later with the evidence the reply used.
    fun planCheck(book:String,e:Exchange,due:Long):Boolean{
        val web=e.webRefs.isNotEmpty()
        val intent=if(web)recheckIntent(e.user) ?:return false else null
        val today=LocalDate.now()
        val baseline=if(web)replyEvidence(e.webRefs) else{
            val saved=app.records.shelf(book,app.allows(Module.SCHEDULE)).rows
            e.recordRefs.split('|').filter{it.isNotBlank()}.map{print->
                citedRecord(saved,print)?.let{errandRecord(it,e.user,today).copy(excerpt="")}
                    ?:ErrandSource(false,"gone:"+print,"A record that changed before this check",record="gone:"+print,print=print,sig=print)
            }
        }
        if(baseline.isEmpty())return false
        return create(Errand(ERRAND_ID+UUID.randomUUID(),book,0,"check",e.user.trim().take(4000),due,
            web=when{intent==null->0;intent.fetch->2;else->1},records=!web,query=intent?.term.orEmpty(),
            reply=e.id,replied=e.posted,baseline=baseline.packedSources()))
    }
    fun cancel(e:Errand,now:Long=System.currentTimeMillis()):Boolean{
        heal()
        val ok=tape.errand(e.book,e.id,"closed","cancelled",
            "UPDATE errands SET state='cancelled',finished=?,letter='' WHERE id=? AND state IN ('planned','running','ready')",arrayOf<Any?>(now,e.id))
        if(ok)unschedule(e.id)
        app.changed()
        return ok
    }
    // Retry is the owner's own request: it runs now, without asking the background gate.
    fun retry(e:Errand,now:Long=System.currentTimeMillis()):Boolean{
        if(!app.allows(Module.ERRANDS) || !enabled(e.book))return false
        heal()
        val ok=tape.errand(e.book,e.id,"plan","retry",
            "UPDATE errands SET state='planned',why='',wait=0,attempt=0,finished=0,due=? WHERE id=? AND state='failed'",arrayOf<Any?>(now,e.id))
        if(ok)schedule(e.copy(state="planned",due=now,wait=0),owner=true)
        app.changed()
        return ok
    }
    fun claim(e:Errand,now:Long):Boolean = db.update("errands",ContentValues().apply{put("state","running");put("attempt",now);put("why","")},
        "id=? AND state='planned'",arrayOf(e.id))==1
    fun hold(e:Errand,why:String,next:Long?){
        db.update("errands",ContentValues().apply{put("why",why)},"id=? AND state=?",arrayOf(e.id,e.state))
        if(next!=null)schedule(e,at=next)
        app.changed()
    }
    fun defer(e:Errand,at:Long,why:String){
        db.update("errands",ContentValues().apply{put("wait",at);put("why",why)},"id=? AND state='planned'",arrayOf(e.id))
        schedule(e.copy(wait=at))
        app.changed()
    }
    fun fail(e:Errand,why:String,now:Long):Boolean{
        heal()
        val ok=tape.errand(e.book,e.id,"closed","failed\n"+why,
            "UPDATE errands SET state='failed',why=?,finished=?,letter='' WHERE id=? AND state IN ('planned','running')",arrayOf<Any?>(why,now,e.id))
        app.changed()
        return ok
    }
    fun unchanged(e:Errand,now:Long):Boolean{
        heal()
        val ok=tape.errand(e.book,e.id,"closed","no change",
            "UPDATE errands SET state='unchanged',finished=?,why='' WHERE id=? AND state='running'",arrayOf<Any?>(now,e.id))
        app.changed()
        return ok
    }
    // The letter goes on the tape between turns only, and only while the errand is still wanted: a cancel
    // before this point wins. Otherwise it waits, already written, and tries again without another request.
    fun deliver(e:Errand,letter:String,sources:List<ErrandSource>,now:Long):String{
        heal()
        val packed=sources.packedSources()
        if(tape.errand(e.book,e.id,"outreach",letter,
                "UPDATE errands SET state='done',finished=?,sources=?,letter='',why='' WHERE id=? AND state IN ('running','ready')",
                arrayOf<Any?>(now,packed,e.id))){app.changed();return "done"}
        val live=get(e.id) ?:return "gone"
        if(live.state!="running" && live.state!="ready")return live.state
        db.update("errands",ContentValues().apply{put("state","ready");put("letter",letter);put("sources",packed)
            put("why","Written. It arrives when the exchange in progress in this profile is finished.")},
            "id=? AND state IN ('running','ready')",arrayOf(e.id))
        // Chat delivers it as soon as the exchange is finished. This is the fallback, less often the longer it waits.
        schedule(live.copy(state="ready"),at=now+((now-live.attempt)/2).coerceIn(15*MINUTE,3*HOUR))
        app.changed()
        return "ready"
    }
    fun waiting(book:String)=rows("book=? AND state='ready'",arrayOf(book))

    fun schedule(e:Errand,owner:Boolean=false,at:Long=e.next,keep:Boolean=false){
        runCatching{
            val work=OneTimeWorkRequestBuilder<ErrandWorker>().addTag("errands")
                .setInitialDelay((at-System.currentTimeMillis()).coerceAtLeast(0),TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("errand" to e.id,"owner" to owner))
            if(e.state!="ready")work.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            WorkManager.getInstance(app).enqueueUniqueWork(e.id,if(keep)ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,work.build())
        }
    }
    fun unschedule(id:String){runCatching{WorkManager.getInstance(app).cancelUniqueWork(id)}}
    // After a restore, with errands switched back on, or when the page opens.
    fun recover(){
        if(!app.allows(Module.ERRANDS))return
        for(e in rows("state IN ('planned','running','ready')",emptyArray()))if(enabled(e.book))schedule(e,keep=true)
    }
    companion object{@Volatile private var healed=false}
}

private fun newSince(r:RecordItem)=when{r.kind==RecordSource.LOCAL->0L;r.modified>0->r.modified;r.kind==RecordSource.MAIL->r.at;else->0L}
private fun nothingFound(e:Errand)=when{
    e.web>0 && e.records->"No relevant web results or saved records turned up. Retry later or reword the question."
    e.web>0->"No relevant web results turned up. Retry later or reword the question."
    else->"Nothing in your saved records matched. Refresh them in My records, then Retry."
}

// One attempt at an errand. It asks the background gate first, claims the errand before any network
// request and never repeats a paid request by itself: an interrupted errand fails and waits for Retry.
class ErrandRunner(private val app:TallyApp,private val api:Transport){
    private val store=ErrandStore(app)
    fun run(id:String,now:Long=System.currentTimeMillis(),owner:Boolean=false,stopped:()->Boolean={false}):String{
        val e=store.get(id) ?:return "gone"
        when(e.state){
            "ready"->{
                if(!app.allows(Module.ERRANDS)){store.hold(e,"Errands are off in Circuit breakers.",now+HOUR);return "ready"}
                if(!store.enabled(e.book))return "ready"
                val result=store.deliver(e,e.letter,errandSources(e.sources),now)
                if(result=="done")notifyErrand(app,e)
                return result
            }
            "running"->{
                if(now-e.attempt>10*MINUTE)store.fail(e,"This errand was interrupted. No letter was written. Retry when you’re ready.",now)
                else store.schedule(e,at=e.attempt+11*MINUTE)
                return store.get(id)?.state ?:"gone"
            }
            "planned"->{}
            else->return e.state
        }
        if(!owner && now<e.next-MINUTE){store.schedule(e);return "planned"}
        if(!owner && now-e.due>3*DAY){store.fail(e,"It was more than three days late, so it didn’t run. Retry to run it now.",now);return "failed"}
        if(!app.allows(Module.ERRANDS)){store.hold(e,"Errands are off in Circuit breakers.",now+HOUR);return "planned"}
        if(!store.enabled(e.book)){store.hold(e,OFF_HERE,null);return "planned"}
        preflight(e)?.let{store.fail(e,it,now);return "failed"}
        if(!owner){
            val allowed=Unattended.askFor(app,if(e.check)"followup" else "errand",e.id,now)
            if(!allowed.ok){
                store.defer(e,maxOf(allowed.at,now+MINUTE),allowed.why.ifBlank{"Waiting for quiet hours or the day’s budget."})
                return "planned"
            }
        }
        if(!store.claim(e,now))return store.get(id)?.state ?:"gone"
        app.changed()
        try{
            val book=app.tape.load(e.book)
            val account=app.tape.accounts().current ?:throw RequestIssue("No AI provider key is saved. Add one in Settings, then Retry.")
            val today=localDate(now).toLocalDate()
            val found=gather(e,today)
            if(stopped())throw RequestIssue(STOPPED)
            // An empty search shows nothing either way, so it is not a No change.
            if(e.check && e.web>0 && found.isEmpty())throw RequestIssue("The search came back empty, so there was nothing to compare. Retry later.")
            val changes=if(e.check)errandCompare(errandSources(e.baseline),found) else null
            if(changes!=null && !changes.changed){store.unchanged(e,now);return "unchanged"}
            val use=(changes?.fresh ?:found).take(ERRAND_SOURCES)
            if(use.isEmpty() && changes?.gone.isNullOrEmpty())throw RequestIssue(nothingFound(e))
            if(store.get(id)?.state!="running")return store.get(id)?.state ?:"gone"
            if(!app.allows(Module.ERRANDS))throw RequestIssue("Errands were switched off before the letter was written. Nothing went to your AI provider.")
            val earlier=if(e.check)book.letters.firstOrNull{it.id==e.reply}?.answer.orEmpty() else null
            val letter=api.receive(errandFrame(book.prompt,e.question,use,today,earlier,changes?.gone.orEmpty()),account){}
            if(stopped())throw RequestIssue(STOPPED)
            val cited=citeChecked(letter.trim(),use)
            if(cited.text.isBlank())throw RequestIssue("The reply came back empty. Retry when you’re ready.")
            val result=store.deliver(e,cited.text,cited.sources,now)
            if(result=="done")notifyErrand(app,e)
            return result
        }catch(x:Exception){
            val live=store.get(id)
            if(live?.state!="running")return live?.state ?:"gone"
            store.fail(e,when{
                stopped()->STOPPED
                x is RequestIssue->x.human
                x is IOException->"Couldn’t reach the service. Retry when you’re online."
                else->"Couldn’t finish this errand. Retry when you’re ready."
            },now)
            return "failed"
        }finally{app.changed()}
    }

    // What an errand needs before the gate is asked or anything is sent. A missing key or tool fails plainly.
    private fun preflight(e:Errand):String? = runCatching{
        // A check repeats the request of a reply and quotes it. One excluded in Memory since then stays out.
        if(e.check)checkWithheld(app.tape.load(e.book),e.reply)?.let{return@runCatching it}
        if(app.tape.accounts().current==null)return@runCatching "No AI provider key is saved. Add one in Settings, then Retry."
        if(e.web>0){
            val access=app.webAccess(e.book)
            if(e.web==2 && !access.fetch)return@runCatching "Read a page is off for this profile. Turn it on in Web access, then Retry."
            if(e.web!=2 && !access.search)return@runCatching "Web search is off for this profile. Turn it on in Web access, then Retry."
            if(app.tape.accounts().entries[ModelHost.DEEPSEEK]==null)return@runCatching "Add a direct DeepSeek key in Web access, then Retry."
            if(!WebIntent(e.web==2,e.query).valid())return@runCatching "This question can’t go to web search as written. Make a new errand in short, public words."
        }
        if(e.records && !app.allows(Module.RECORDS))return@runCatching "My records is off in Circuit breakers. Turn it on, then Retry."
        null
    }.getOrElse{(it as? RequestIssue)?.human ?:"Couldn’t read the keys saved on this phone. Retry when you’re ready."}

    // Web: the errand's own request through the profile's DeepSeek key. Records: the saved local copy only.
    private fun gather(e:Errand,today:LocalDate):List<ErrandSource>{
        val web=mutableListOf<ErrandSource>()
        if(e.web>0){
            val read=e.web==2
            val access=app.webAccess(e.book)
            if(read && !access.fetch)throw RequestIssue("Read a page is off for this profile. Turn it on in Web access, then Retry.")
            if(!read && !access.search)throw RequestIssue("Web search is off for this profile. Turn it on in Web access, then Retry.")
            val deep=app.tape.accounts().entries[ModelHost.DEEPSEEK] ?:throw RequestIssue("Add a direct DeepSeek key in Web access, then Retry.")
            val intent=WebIntent(read,e.query)
            if(!intent.valid())throw RequestIssue("This question can’t go to web search as written. Make a new errand in short, public words.")
            var hits=api.lookup(intent,deep)
            // Look into it also reads the top two pages when Read a page is on. Check again repeats only the original request.
            if(!e.check && !read && access.fetch)hits=hits.mapIndexed{i,h->
                if(i>=2)h else runCatching{api.lookup(WebIntent(true,h.url),deep).firstOrNull()}.getOrNull()?.let{p->h.copy(words=p.words.take(4000))} ?:h
            }
            web+=hits.map{errandWeb(it,e.question,today)}
        }
        val records=mutableListOf<ErrandSource>()
        if(e.records){
            if(!app.allows(Module.RECORDS))throw RequestIssue("My records is off in Circuit breakers. Turn it on, then Retry.")
            val rows=app.records.shelf(e.book,app.allows(Module.SCHEDULE)).rows
            val index=RecordIndex(rows)
            if(e.check){
                val before=errandSources(e.baseline).filter{!it.web}
                val byKey=rows.associateBy{recordKey(it)}
                for(b in before)byKey[b.key]?.let{records+=errandRecord(it,e.question,today)}
                val known=before.map{it.key}.toSet()
                index.find(e.question,today=today,matching=true).filter{recordKey(it) !in known && newSince(it)>e.replied}.take(3)
                    .forEach{records+=errandRecord(it,e.question,today)}
            }else index.find(e.question,today=today,matching=true).take(if(e.web>0)2 else ERRAND_SOURCES).forEach{records+=errandRecord(it,e.question,today)}
        }
        // A check compares the whole answer to the same request, so it keeps pages a relevance test would drop.
        val pages=if(e.check)web.filter{it.verifiable}.distinctBy{it.slot}.take(ERRAND_SOURCES)
            else errandGathered(web,e.question,ERRAND_SOURCES-records.size)
        return pages+records.distinctBy{it.slot}
    }
}

class ErrandWorker(ctx:Context,params:WorkerParameters):Worker(ctx,params){
    private val app=ctx.applicationContext as TallyApp
    private val api=Transport(app.client)
    override fun onStopped(){api.stop();super.onStopped()}
    override fun doWork():Result{
        val id=inputData.getString("errand") ?:return Result.success()
        runCatching{ErrandRunner(app,api).run(id,System.currentTimeMillis(),inputData.getBoolean("owner",false)){isStopped}}
        return Result.success()
    }
}

// "Tally looked into it", silent during quiet hours, and none while that chat is on screen.
fun notifyErrand(app:TallyApp,e:Errand){
    if(app.visibleChat==e.book)return
    runCatching{
        val m=app.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("errands","Errands",NotificationManager.IMPORTANCE_DEFAULT))
        if(!m.areNotificationsEnabled())return
        val name=app.tape.library().firstOrNull{it.id==e.book}?.name.orEmpty().ifBlank{"Tally"}
        val open=Intent(app,MainActivity::class.java).putExtra("errand_book",e.book)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap=PendingIntent.getActivity(app,e.id.hashCode(),open,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text=(if(e.check)"Something changed: " else "")+e.question.errandShown()
        val n=NotificationCompat.Builder(app,"errands").setSmallIcon(R.drawable.notification)
            .setContentTitle("$name looked into it").setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(tap)
            .setSilent(!Unattended.mayNotify(app)).build()
        m.notify("errand",e.id.hashCode(),n)
    }
}

// The notification opens the letter's own profile once the tape has loaded.
fun openErrand(vm:HomeModel,intent:Intent){
    val book=intent.getStringExtra("errand_book") ?:return
    intent.removeExtra("errand_book")
    if((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)!=0)return
    vm.viewModelScope.launch{
        suspend fun ready(test:()->Boolean)=withTimeoutOrNull(15_000L){while(!test())delay(100);true}==true
        if(!ready{vm.latest!=null && !vm.busy && !vm.sending} || vm.app.meeting.value.active)return@launch
        if(vm.book?.id!=book){
            vm.switch(book)
            if(!ready{vm.book?.id==book && !vm.busy})return@launch
        }
        vm.page=Page.CHAT
    }
}
