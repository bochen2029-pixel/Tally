package org.wholemachine.tally

import android.app.*
import android.content.*
import android.database.sqlite.SQLiteDatabase
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow

fun createGoGames(db:SQLiteDatabase){
    db.execSQL("""CREATE TABLE go_games(id TEXT PRIMARY KEY,book TEXT NOT NULL,revision INTEGER NOT NULL,
        active INTEGER NOT NULL, body TEXT NOT NULL)""")
    db.execSQL("CREATE UNIQUE INDEX current_go ON go_games(book) WHERE active=1")
}
fun ModelRoute.boardDestination()=host.name+"|"+address()+"|"+model+"|"+protocol.name
class GoStore(val app:TallyApp){
    private val db get()=app.tape.writableDatabase
    val revision=MutableStateFlow(0L)
    private fun rows(where:String,args:Array<String>):List<GoGame> =
        db.rawQuery("SELECT book,id,revision,body FROM go_games WHERE $where ORDER BY rowid DESC",args).use{c->
            buildList{while(c.moveToNext())add(GoGame.read(c.getString(0),c.getString(1),c.getInt(2),c.getString(3)))}
        }
    fun games(book:String)=rows("book=?",arrayOf(book))
    fun get(id:String)=rows("id=?",arrayOf(id)).firstOrNull()
    private fun values(g:GoGame)=ContentValues().apply{
        put("book",g.book);put("id",g.id);put("revision",g.rev)
        put("active",if(g.active)1 else 0);put("body",g.pack())
    }
    @Synchronized fun start(g:GoGame):GoGame{
        require(g.book==app.tape.currentId() && app.allows(Module.GO))
        db.insertOrThrow("go_games",null,values(g))
        changed(g)
        return g
    }
    @Synchronized fun save(was:GoGame,next:GoGame):GoGame?{
        require(was.id==next.id && was.book==next.book && was.active)
        val g=next.copy(rev=was.rev+1)
        if(db.update("go_games",values(g),"id=? AND revision=? AND book=?",arrayOf(g.id,was.rev.toString(),g.book))!=1)return null
        changed(g)
        return g
    }
    private fun changed(g:GoGame){
        revision.value++
        runCatching{schedule(g)}
        // An earlier alert (Your turn, Reply paused) no longer describes the game. notifyMove posts the next one.
        runCatching{app.getSystemService(NotificationManager::class.java).cancel("board",g.id.hashCode())}
        refreshWidgets(app)
    }
    private fun schedule(g:GoGame){
        if(!app.allows(Module.GO) || !g.clock)return
        val manager=WorkManager.getInstance(app)
        fun plan(whenMs:Long,ask:Boolean){
            val req=OneTimeWorkRequestBuilder<GoWorker>().addTag("go-turns")
                .setInputData(workDataOf("game" to g.id,"rev" to g.rev,"ask" to ask))
                .setInitialDelay((whenMs-System.currentTimeMillis()).coerceAtLeast(0),TimeUnit.MILLISECONDS)
            if(ask)req.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            manager.enqueueUniqueWork("go-"+g.id+"-"+g.rev+"-"+ask,ExistingWorkPolicy.KEEP,req.build())
        }
        if(g.phase==GoPhase.READY)plan(0,true)
        plan(when(g.phase){
            GoPhase.SEALED->g.due
            GoPhase.ASKING->minOf(g.deadline,g.due+360000L)
            else->g.deadline
        },false)
    }
    fun refresh(g:GoGame,now:Long=System.currentTimeMillis()):GoGame{
        val moved=g.tick(now)
        if(moved===g)return g
        val final=save(g,moved) ?:return get(g.id) ?:g
        // A request cut off by a closed app ends as Reply paused here. It is announced like any other failure,
        // or nobody hears of it until the clock runs out.
        notifyMove(final)
        return final
    }
    fun recover(){
        if(!app.allows(Module.GO))return
        rows("active=1",emptyArray()).filter{it.clock}.forEach{g->runCatching{schedule(refresh(g))}}
    }
    fun wake(id:String,rev:Int,ask:Boolean,api:Transport){
        if(!app.allows(Module.GO))return
        val game=get(id)?.takeIf{it.rev==rev && it.clock} ?:return
        val current=refresh(game)
        if(current.rev!=rev)return
        if(!ask || current.phase!=GoPhase.READY)return
        // A move asked for while you're away waits for quiet hours and the daily budget; one asked for with Tally
        // on screen answers your stone and never asks. The 72-hour clock is the game's rule and wins: a hold that
        // would end within 6 hours of the deadline (Android can run work late) lets the move go now, uncounted.
        if(!Unattended.present()){
            val allowance=Unattended.askFor(app,"go","go/$id/$rev")
            if(!allowance.ok && allowance.at<game.deadline-6*3_600_000L){hold(game,allowance.at);return}
            // Held by the gate, but the deadline lets it go now: it no longer belongs in the held list.
            if(!allowance.ok)Unattended.forget(app,"go/$id/$rev")
        }
        val claim=save(game,game.copy(phase=GoPhase.ASKING,due=System.currentTimeMillis())) ?:return
        val response=try {
            val account=app.tape.account() ?:throw RequestIssue("Add a chat key in Settings, then retry.")
            if(account.route.boardDestination()!=claim.destination)throw RequestIssue("You changed providers. Retry to use the current one.")
            val letters=app.tape.load(game.book)
            if(api.stopped || !app.allows(Module.GO) || get(id)?.rev!=claim.rev)return
            val raw=api.receive(goFrame(claim,letters.prompt,app.goTalk(letters)),account){}
            val move=goChoice(claim,raw)
            claim.seal(move,System.currentTimeMillis())
        }catch(e:Exception){
            claim.copy(phase=GoPhase.FAILED,problem=(e as? RequestIssue)?.human?:"The move was interrupted. The board is unchanged.")
        }
        if(!app.allows(Module.GO))return
        val updated=save(claim,response)?:return
        if(updated.phase!=GoPhase.SEALED)notifyMove(updated)
    }
    // Held: the same request again at [at], under the same unique name. REPLACE ends this run, which is done.
    private fun hold(g:GoGame,at:Long){
        val req=OneTimeWorkRequestBuilder<GoWorker>().addTag("go-turns")
            .setInputData(workDataOf("game" to g.id,"rev" to g.rev,"ask" to true))
            .setInitialDelay((at-System.currentTimeMillis()).coerceAtLeast(0),TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        WorkManager.getInstance(app).enqueueUniqueWork("go-"+g.id+"-"+g.rev+"-true",ExistingWorkPolicy.REPLACE,req.build())
        revision.value++
    }
    private fun notifyMove(g:GoGame){
        runCatching{
            val m=app.getSystemService(NotificationManager::class.java)
            if(!m.areNotificationsEnabled())return
            m.createNotificationChannel(NotificationChannel("go","Correspondence Go",NotificationManager.IMPORTANCE_DEFAULT))
            val action=Intent(app,MainActivity::class.java).putExtra("go_book",g.book)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val id=g.id.hashCode()
            val tap=PendingIntent.getActivity(app,id,action,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n=Notification.Builder(app,"go").setSmallIcon(R.drawable.notification)
                .setContentTitle("Tally · Correspondence Go").setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentText(g.describe()).setContentIntent(tap).setAutoCancel(true).quietly(app).build()
            m.notify("board",id,n)
        }
    }
}
class GoWorker(ctx:Context,params:WorkerParameters):Worker(ctx,params){
    private val app=ctx.applicationContext as TallyApp
    private val api=Transport(app.client)
    override fun onStopped(){api.stop();super.onStopped()}
    override fun doWork():Result{
        val id=inputData.getString("game") ?:return Result.success()
        return try{
            val rev=inputData.getInt("rev",-1)
            val ask=inputData.getBoolean("ask",false)
            if(!isStopped)app.go.wake(id,rev,ask,api)
            if(!ask && app.allows(Module.GO) && app.go.get(id)?.let{it.rev==rev && it.clock}==true)
                return Result.retry()
            Result.success()
        }catch(_:Exception){if(runAttemptCount<2)Result.retry() else Result.failure()}
    }
}
