package org.wholemachine.tally

import android.app.DatePickerDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

// Lane: the tally. Wagers with a date, settled by the writer, and the score.
// Rows live in the wagers table. Creation and settlement also go on the tape.
class WagerStore(private val app:TallyApp){
    private val tape get()=app.tape
    private fun rows(where:String,args:Array<String>):List<Wager> =
        tape.readableDatabase.rawQuery("SELECT id,book,claim,backer,created,due,state,stake,note,settled,source,notified FROM wagers WHERE "+
            where+" ORDER BY created DESC,rowid DESC",args).use{c->
            buildList{while(c.moveToNext())add(Wager(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getLong(4),
                c.getLong(5),c.getString(6),c.getString(7),c.getString(8),c.getLong(9),c.getString(10),c.getLong(11)))}
        }
    fun list(book:String)=rows("book=?",arrayOf(book))
    fun get(id:String)=rows("id=?",arrayOf(id)).firstOrNull()
    fun kept(book:String,source:String)=source.isNotEmpty() &&
        tape.readableDatabase.rawQuery("SELECT 1 FROM wagers WHERE book=? AND source=? LIMIT 1",arrayOf(book,source)).use{it.moveToFirst()}
    fun none()=!tape.readableDatabase.rawQuery("SELECT 1 FROM wagers LIMIT 1",null).use{it.moveToFirst()}

    // There is no delete. A wager nobody wants any more is called off and stays in the history.
    fun create(w:Wager,now:Long=System.currentTimeMillis()):Boolean{
        require(w.backer=="me" || w.backer=="agent")
        require(w.claim.isNotBlank() && w.claim.length<=WAGER_CLAIM && w.stake.length<=WAGER_STAKE && w.due>now)
        if(!app.allows(Module.WAGERS) || tape.currentId()!=w.book)return false
        val body=w.claim+"\nDue "+localDate(w.due).toLocalDate()+(if(w.stake.isBlank())"" else "\nStake "+w.stake)
        if(!tape.wager(w.book,w.id,"plan",w.backer,body,
                "INSERT INTO wagers(id,book,claim,backer,created,due,state,stake,note,settled,source,notified) VALUES(?,?,?,?,?,?,'open',?,'',0,?,0)",
                arrayOf<Any?>(w.id,w.book,w.claim,w.backer,now,w.due,w.stake,w.source)))return false
        schedule(w)
        app.changed()
        return true
    }
    fun settle(w:Wager,state:String,note:String,now:Long=System.currentTimeMillis()):Boolean{
        require(state=="held" || state=="missed" || state=="void")
        val text=note.trim().take(WAGER_NOTE)
        if(!tape.wager(w.book,w.id,"closed","system",if(text.isEmpty())state else state+"\n"+text,
                "UPDATE wagers SET state=?,note=?,settled=? WHERE id=? AND book=? AND state IN ('open','proposed')",
                arrayOf<Any?>(state,text,now,w.id,w.book)))return false
        quiet(w.id)
        app.changed()
        return true
    }
    fun extend(w:Wager,due:Long,now:Long=System.currentTimeMillis()):Boolean{
        require(due>now && due>w.due)
        val values=ContentValues().apply{put("due",due);put("notified",0L)}
        if(tape.writableDatabase.update("wagers",values,"id=? AND state IN ('open','proposed')",arrayOf(w.id))!=1)return false
        quiet(w.id)
        schedule(w.copy(due=due))
        app.changed()
        return true
    }
    private fun schedule(w:Wager,recovering:Boolean=false){
        if(!app.allows(Module.WAGERS))return
        runCatching{OnTime.enqueue(app,wagerReminder(w),wagerPolicy(recovering))}
    }
    private fun quiet(id:String){
        runCatching{OnTime.cancel(app,"wager-"+id)}
        runCatching{app.getSystemService(NotificationManager::class.java).cancel("wager",id.hashCode())}
    }
    // After a restore, at every start, or with the switch back on. A wager already past due waits on the page without an
    // alert. A reminder still queued is kept as it is (its alarm is armed again either way, OnTime.enqueue), as errands
    // keep theirs; a restore cancels all work first, so a restored wager is queued afresh.
    fun recover(now:Long=System.currentTimeMillis()){
        if(app.allows(Module.WAGERS))rows("state IN ('open','proposed') AND notified=0 AND due>?",arrayOf(now.toString())).forEach{schedule(it,true)}
    }
    // The reminder. One alert per due date; extending the date allows another.
    fun due(id:String,now:Long=System.currentTimeMillis()){
        if(!app.allows(Module.WAGERS))return
        val w=get(id)?.takeIf{it.open && it.notified==0L && it.due<=now+60_000L} ?:return
        val values=ContentValues().apply{put("notified",now)}
        if(tape.writableDatabase.update("wagers",values,"id=? AND notified=0 AND state IN ('open','proposed')",arrayOf(id))!=1)return
        alert(w)
        app.changed()
    }
    private fun alert(w:Wager){
        runCatching{
            val m=app.getSystemService(NotificationManager::class.java)
            if(!m.areNotificationsEnabled())return
            m.createNotificationChannel(NotificationChannel("wagers","The tally",NotificationManager.IMPORTANCE_DEFAULT))
            val open=Intent(app,MainActivity::class.java).putExtra("tally_book",w.book)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val tap=PendingIntent.getActivity(app,w.id.hashCode(),open,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val name=runCatching{tape.library().firstOrNull{it.id==w.book}?.name}.getOrNull().orEmpty().ifBlank{"Tally"}
            val text="A wager is due: "+w.claim.wagerShown()
            val n=Notification.Builder(app,"wagers").setSmallIcon(R.drawable.notification)
                .setContentTitle("The tally · "+name).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(tap).setAutoCancel(true).quietly(app).build()
            m.notify("wager",w.id.hashCode(),n)
        }
    }
}

// A wager's reminder: one unique work per wager, at its due time. Keeping or extending a wager replaces it; recovering
// keeps what is queued (design-015 D15).
fun wagerReminder(w:Wager)=Timed("wager-"+w.id,WagerWorker::class.java,workDataOf("wager" to w.id),w.due,tags=setOf("wagers"))
fun wagerPolicy(recovering:Boolean)=if(recovering)ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE

class WagerWorker(ctx:Context,params:WorkerParameters):Worker(ctx,params){
    override fun doWork():Result{
        val id=inputData.getString("wager") ?:return Result.success()
        return try{WagerStore(applicationContext as TallyApp).due(id);Result.success()}
        catch(_:Exception){if(runAttemptCount<2)Result.retry() else Result.failure()}
    }
}

// Chat hands a bet to the form through this holder, so the conversation model needs no new field.
data class WagerDraft(val book:String,val claim:String,val backer:String,val due:LocalDate,val source:String,val sentence:String)
object WagerSeed{
    var pending by mutableStateOf<WagerDraft?>(null)
    var kept by mutableStateOf<String?>(null)
}

// A due reminder opens the tally of its own profile once the tape has loaded.
fun openTally(vm:HomeModel,intent:Intent){
    val book=intent.getStringExtra("tally_book") ?:return
    intent.removeExtra("tally_book")
    if((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)!=0 || !vm.app.allows(Module.WAGERS))return
    vm.viewModelScope.launch{
        suspend fun ready(test:()->Boolean)=withTimeoutOrNull(15_000L){while(!test())delay(100);true}==true
        if(!ready{vm.latest!=null && !vm.busy && !vm.sending})return@launch
        if(vm.app.meeting.value.active){vm.info="A wager is due. It will keep until after the meeting.";return@launch}
        if(vm.book?.id!=book){
            vm.switch(book)
            if(!ready{vm.book?.id==book && !vm.busy})return@launch
        }
        vm.page=Page.TALLY
    }
}

// Above the composer: a draft that makes a bet can also be kept as one.
@Composable fun WagerHint(vm:HomeModel,book:LetterBook,free:Boolean){
    val sentence=remember(vm.draft){draftBet(vm.draft)} ?:return
    if(sentence==WagerSeed.kept){
        Minor("Kept in the tally",Modifier.padding(horizontal=edge,vertical=6.dp),Leaf)
        return
    }
    Row(Modifier.fillMaxWidth().clickable(enabled=free){
        vm.pauseDispatch()
        WagerSeed.pending=WagerDraft(book.id,wagerClaim(sentence),"me",wagerDue(sentence,LocalDate.now()),"",sentence)
        vm.page=Page.TALLY
    }.padding(horizontal=edge,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(Icons.Outlined.EmojiEvents,null,Modifier.size(17.dp),tint=Leaf)
        Text("Also keep this as a wager",Modifier.padding(start=7.dp),fontSize=13.sp,color=Leaf)
    }
}

// Under a finished reply that makes a bet.
@Composable fun KeepBet(vm:HomeModel,book:LetterBook,turn:String,text:String,free:Boolean){
    val sentence=remember(text){replyBet(text)} ?:return
    val revision by vm.app.revision.collectAsState()
    val kept by produceState(false,book.id,turn,revision){
        value=withContext(Dispatchers.IO){runCatching{WagerStore(vm.app).kept(book.id,turn)}.getOrDefault(false)}
    }
    TextButton(enabled=free,onClick={
        vm.pauseDispatch()
        if(!kept)WagerSeed.pending=WagerDraft(book.id,wagerClaim(sentence),"agent",wagerDue(sentence,LocalDate.now()),turn,sentence)
        vm.page=Page.TALLY
    }){
        Icon(Icons.Outlined.EmojiEvents,null,Modifier.size(17.dp))
        Text(if(kept)"In the tally" else "Keep "+book.displayName+"’s bet",Modifier.padding(start=6.dp))
    }
}

@Composable private fun WagerChip(label:String,selected:Boolean,enabled:Boolean=true,onClick:()->Unit)=
    FilterChip(selected,onClick,label={Text(label,fontSize=13.sp)},enabled=enabled,
        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))

@Composable fun TallyPage(vm:HomeModel){
    val book=vm.book ?:return
    val app=vm.app
    val name=book.displayName
    val store=remember(app){WagerStore(app)}
    val ask=rememberAskNotifications(vm)
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    val revision by app.revision.collectAsState()
    var wagers by remember(book.id){mutableStateOf<List<Wager>?>(null)}
    var failed by remember(book.id){mutableStateOf(false)}
    var working by remember{mutableStateOf(false)}
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    var form by rememberSaveable(book.id){mutableStateOf(false)}
    var claim by rememberSaveable(book.id){mutableStateOf("")}
    var backer by rememberSaveable(book.id){mutableStateOf("me")}
    var dueDay by rememberSaveable(book.id){mutableIntStateOf(0)}
    var stake by rememberSaveable(book.id){mutableStateOf("")}
    var source by rememberSaveable(book.id){mutableStateOf("")}
    var sentence by rememberSaveable(book.id){mutableStateOf("")}
    var fromChat by rememberSaveable(book.id){mutableStateOf(false)}
    var shown by rememberSaveable(book.id){mutableStateOf<String?>(null)}
    val on=app.allows(Module.WAGERS)
    fun begin(seed:WagerDraft?){
        claim=seed?.claim.orEmpty();backer=seed?.backer ?:"me";stake="";source=seed?.source.orEmpty()
        sentence=seed?.sentence.orEmpty();fromChat=seed!=null
        dueDay=(seed?.due ?:LocalDate.now().plusDays(7)).toEpochDay().toInt()
        form=true
    }
    fun leave(){
        form=false
        if(fromChat){fromChat=false;vm.page=Page.CHAT}
    }
    fun keep(){
        val text=claim.trim()
        if(working || text.isEmpty())return
        val due=wagerDueAt(LocalDate.ofEpochDay(dueDay.toLong()))
        if(due<=System.currentTimeMillis()){vm.problem="Choose a day from today on.";return}
        val w=Wager(UUID.randomUUID().toString(),book.id,text,backer,0,due,stake=stake.trim(),source=source)
        working=true
        scope.launch{
            val (first,ok)=withContext(Dispatchers.IO){runCatching{store.none().let{it to store.create(w)}}.getOrNull()} ?:(false to false)
            working=false
            if(!ok){vm.problem="Couldn’t keep this wager. Check that this profile is open and try again.";return@launch}
            if(first)ask()
            form=false
            if(fromChat){
                fromChat=false
                if(source.isEmpty())WagerSeed.kept=sentence
                vm.page=Page.CHAT
            }
        }
    }
    fun settle(w:Wager,state:String,note:String){
        if(working)return
        working=true
        scope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{store.settle(w,state,note)}.getOrDefault(false)}
            working=false
            if(!ok)vm.problem="This wager was already settled."
        }
    }
    fun extend(w:Wager,day:LocalDate){
        if(working)return
        val due=wagerDueAt(day)
        if(due<=maxOf(w.due,System.currentTimeMillis())){vm.problem="Choose a later day.";return}
        working=true
        scope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{store.extend(w,due)}.getOrDefault(false)}
            working=false
            if(ok)vm.info="Now due "+wagerDay(due,System.currentTimeMillis())+"." else vm.problem="This wager was already settled."
        }
    }
    LaunchedEffect(WagerSeed.pending,book.id){
        val seed=WagerSeed.pending ?:return@LaunchedEffect
        WagerSeed.pending=null
        if(seed.book==book.id && on)begin(seed)
    }
    LaunchedEffect(book.id,revision){
        val loaded=withContext(Dispatchers.IO){runCatching{store.list(book.id)}.getOrNull()}
        failed=loaded==null
        if(loaded!=null)wagers=loaded
    }
    LaunchedEffect(on){
        if(on)withContext(Dispatchers.IO){runCatching{store.recover()}}
        while(true){now=System.currentTimeMillis();delay(60_000L-now%60_000L)}
    }
    BackHandler(form && on){leave()}
    if(!on){
        Column(Modifier.fillMaxSize()){
            Header("The tally",vm::closePage)
            Column(Modifier.padding(edge)){
                Minor("The tally is off in Circuit breakers. Saved wagers stay on this phone.")
                TextButton(onClick={vm.page=Page.CONTROLS}){Text("Circuit breakers")}
            }
        }
    }else if(form){
        val date=LocalDate.ofEpochDay(dueDay.toLong())
        val today=LocalDate.now()
        Column(Modifier.fillMaxSize()){
            Header("New wager",::leave)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(edge)){
                OutlinedTextField(claim,{if(it.length<=WAGER_CLAIM)claim=it},Modifier.fillMaxWidth().testTag("wager-claim"),
                    label={Text("The bet")},placeholder={Text("The snow comes before Christmas")},minLines=2,maxLines=5,
                    shape=fieldShape,colors=lineColors())
                Spacer(Modifier.height(18.dp))
                Label("Who backs it")
                FlowRow(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    WagerChip("Me",backer=="me"){backer="me"}
                    WagerChip(name,backer=="agent"){backer="agent"}
                }
                Spacer(Modifier.height(12.dp))
                Label("Due")
                FlowRow(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    for((label,day) in listOf("Tomorrow" to today.plusDays(1),"In a week" to today.plusDays(7),
                            "In a month" to today.plusMonths(1),"End of year" to LocalDate.of(today.year,12,31)))
                        WagerChip(label,date==day){dueDay=day.toEpochDay().toInt()}
                }
                Options("Date",date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy")),Icons.Outlined.CalendarToday){
                    DatePickerDialog(context,{_,y,m,d->dueDay=LocalDate.of(y,m+1,d).toEpochDay().toInt()},
                        date.year,date.monthValue-1,date.dayOfMonth).apply{datePicker.minDate=wagerMidnight(today)}.show()
                }
                OutlinedTextField(stake,{if(it.length<=WAGER_STAKE)stake=it},Modifier.fillMaxWidth().testTag("wager-stake"),
                    label={Text("Stake · optional")},placeholder={Text("Loser writes a poem")},singleLine=true,
                    shape=fieldShape,colors=lineColors())
                Spacer(Modifier.height(12.dp))
                Minor("Kept on this phone, with a reminder on the day. You settle it. A bet that holds scores for whoever backed it, one that doesn’t for the other side.")
            }
            Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
                MainButton("Keep this wager",claim.isNotBlank() && !working,false){keep()}
            }
        }
    }else{
        Column(Modifier.fillMaxSize()){
            Header("The tally",vm::closePage){Action(Icons.Outlined.Add,"New wager",!working){begin(null)}}
            val all=wagers
            if(all==null){
                if(failed)Minor("Couldn’t read the wagers on this phone. Reopen the tally to try again.",Modifier.padding(edge),Clay)
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }else{
                val score=remember(all){wagerScore(all)}
                val open=remember(all){all.filter{it.open}.sortedBy{it.due}}
                val done=remember(all){all.filter{!it.open}.sortedByDescending{it.settled}}
                LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=edge,vertical=17.dp)){
                    item{
                        WagerBoard(score,name,now)
                        Spacer(Modifier.height(25.dp))
                        Label("Open")
                        Spacer(Modifier.height(6.dp))
                    }
                    if(open.isEmpty())item{
                        Text("Nothing riding on anything",color=Ink,fontFamily=Serif,fontSize=22.sp,modifier=Modifier.padding(top=12.dp,bottom=6.dp))
                        Minor("Make a checkable bet with a date. Either of you can back it.")
                    }
                    items(open,key={it.id}){w->
                        val due=w.due<=now
                        Row(Modifier.fillMaxWidth().clickable(enabled=!working){shown=w.id}.padding(vertical=13.dp),
                            verticalAlignment=Alignment.CenterVertically){
                            Icon(if(due)Icons.Outlined.NotificationsActive else Icons.Outlined.HourglassEmpty,null,
                                Modifier.padding(end=14.dp).size(21.dp),tint=if(due)Clay else Muted)
                            Column(Modifier.weight(1f)){
                                Text(w.claim.wagerShown(),color=Ink,fontSize=16.sp,lineHeight=22.sp)
                                Minor(wagerWhose(w,name)+" · "+wagerDueLabel(w.due,now)+" · "+wagerDay(w.due,now),color=if(due)Clay else Muted)
                                if(w.stake.isNotBlank())Minor("Stake · "+w.stake)
                            }
                            Icon(Icons.Outlined.ChevronRight,null,tint=Muted)
                        }
                        HorizontalDivider(color=Rule)
                    }
                    if(done.isNotEmpty())item{
                        Spacer(Modifier.height(25.dp))
                        Label("Settled")
                        Spacer(Modifier.height(6.dp))
                    }
                    items(done,key={it.id}){w->
                        Row(Modifier.fillMaxWidth().clickable{shown=w.id}.padding(vertical=11.dp),verticalAlignment=Alignment.CenterVertically){
                            Icon(when(w.state){"held"->Icons.Outlined.CheckCircle;"missed"->Icons.Outlined.Cancel;else->Icons.Outlined.Block},null,
                                Modifier.padding(end=14.dp).size(21.dp),tint=if(w.state=="void")Muted else Leaf)
                            Column(Modifier.weight(1f)){
                                Text(w.claim.wagerShown(),color=if(w.state=="void")Muted else Ink,fontSize=15.sp,lineHeight=21.sp)
                                Minor(wagerResult(w,name)+" · "+wagerDay(w.settled,now))
                                if(w.note.isNotBlank())Minor(w.note,color=Leaf)
                            }
                        }
                        HorizontalDivider(color=Rule)
                    }
                    item{
                        Spacer(Modifier.height(26.dp))
                        Minor("Wagers stay on this phone, and each new bet and result is also written to the tape. Reminders are local, and on Android 12 and later they come on time; battery saver or a restart can still delay one. "+
                            "With your letters, the app tells "+name+" about bets kept or settled since the last reply and those due within a week, "+
                            "unless you switch off The tally in Settings → "+name+"’s world.")
                    }
                }
                Box(Modifier.padding(horizontal=edge,vertical=12.dp)){MainButton("New wager",!working,false){begin(null)}}
            }
        }
        val focus=shown?.let{id->wagers?.firstOrNull{it.id==id}}
        if(focus!=null)WagerDialog(vm,focus,wagerScore(wagers.orEmpty()),name,now,working,
            {state,note->settle(focus,state,note)},{extend(focus,it)}){shown=null}
    }
}

@Composable private fun WagerBoard(s:WagerScore,name:String,now:Long){
    Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(17.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Mark(Modifier.size(26.dp),gap=Tint)
            Text(s.board(name),Modifier.padding(start=11.dp),fontFamily=Serif,fontSize=27.sp,color=Ink)
        }
        Spacer(Modifier.height(7.dp))
        Minor(s.counts())
        s.streakLine(name)?.let{Minor(it,color=Leaf)}
        if(s.settled==0)Minor("Nothing settled yet. A bet that holds scores for whoever backed it. One that doesn’t scores for the other side. Calling one off scores nothing.",
            Modifier.padding(top=6.dp))
        else Minor("Your bets: "+s.heldMe+" held, "+s.missedMe+" didn’t · "+name+"’s: "+s.heldAgent+" held, "+s.missedAgent+" didn’t",
            Modifier.padding(top=4.dp))
        s.agentRight?.let{WagerLastRight("Last time $name was right against you",it,now)}
        s.meRight?.let{WagerLastRight("Last time you were right",it,now)}
    }
}

@Composable private fun WagerLastRight(title:String,w:Wager,now:Long){
    Spacer(Modifier.height(12.dp))
    Minor(title,color=Leaf)
    Text(w.claim.wagerShown(),fontFamily=Serif,fontSize=17.sp,lineHeight=23.sp,color=Ink)
    Minor(wagerDay(w.settled,now))
}

@Composable private fun WagerDialog(vm:HomeModel,w:Wager,score:WagerScore,name:String,now:Long,working:Boolean,
                                    settle:(String,String)->Unit,extend:(LocalDate)->Unit,close:()->Unit){
    val context=LocalContext.current
    var note by rememberSaveable(w.id){mutableStateOf("")}
    Dialog(onDismissRequest=close){
        Column(Modifier.clip(RoundedCornerShape(24.dp)).background(Paper).verticalScroll(rememberScrollState()).padding(19.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Label(if(!w.open)"Settled" else if(w.due<=now)"Due" else "Open")
                Spacer(Modifier.weight(1f))
                Action(Icons.Outlined.Close,"Close",action=close)
            }
            Text(w.claim.wagerShown(),fontFamily=Serif,fontSize=21.sp,lineHeight=27.sp,color=Ink)
            Spacer(Modifier.height(6.dp))
            if(w.open){
                Minor(wagerWhose(w,name)+" · "+wagerDueLabel(w.due,now)+" · "+wagerDay(w.due,now))
                if(w.stake.isNotBlank())Minor("Stake · "+w.stake)
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(note,{note=it.take(WAGER_NOTE)},Modifier.fillMaxWidth().testTag("wager-note"),
                    label={Text("Note · optional")},maxLines=3,shape=fieldShape,colors=lineColors())
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button(onClick={settle("held",note)},enabled=!working,modifier=Modifier.weight(1f).heightIn(min=48.dp),shape=fieldShape,
                        colors=ButtonDefaults.buttonColors(containerColor=Leaf,contentColor=OnLeaf)){Text("It held")}
                    OutlinedButton(onClick={settle("missed",note)},enabled=!working,modifier=Modifier.weight(1f).heightIn(min=48.dp),
                        shape=fieldShape){Text("It didn’t",color=Ink)}
                }
                TextButton(onClick={settle("void",note)},enabled=!working){Text("Call it off")}
                HorizontalDivider(Modifier.padding(vertical=8.dp),color=Rule)
                Minor("Not settled yet? Give it longer.")
                val dueOn=localDate(w.due).toLocalDate()
                val from=if(dueOn.isAfter(LocalDate.now()))dueOn else LocalDate.now()
                FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    WagerChip("A day",false,!working){extend(from.plusDays(1))}
                    WagerChip("A week",false,!working){extend(from.plusDays(7))}
                    WagerChip("A month",false,!working){extend(from.plusMonths(1))}
                    WagerChip("Pick a day",false,!working){
                        DatePickerDialog(context,{_,y,m,d->extend(LocalDate.of(y,m+1,d))},from.year,from.monthValue-1,from.dayOfMonth)
                            .apply{datePicker.minDate=wagerMidnight(from.plusDays(1))}.show()
                    }
                }
            }else{
                Text(wagerVerdict(w,name),color=Leaf,fontSize=16.sp,lineHeight=22.sp)
                if(w.note.isNotBlank())Minor("“"+w.note+"”",Modifier.padding(top=4.dp))
                Minor(wagerWhose(w,name)+" · settled "+wagerDay(w.settled,now))
                Spacer(Modifier.height(14.dp))
                Text(score.board(name),fontFamily=Serif,fontSize=24.sp,color=Ink)
                Spacer(Modifier.height(16.dp))
                // Her next letter's note tells her the result and the tally (WagersWorld.kt), so the button opens chat to
                // write about it, restating neither. With the tally out of her world (switched off for this profile on
                // the World page, or Tally's world off), or this result no longer news (told already, over a week old,
                // or crowded out by newer ones), the draft still says it.
                val heard by produceState(true,w.book,w.id,w.settled){
                    value=withContext(Dispatchers.IO){runCatching{
                        val b=vm.book?.takeIf{it.id==w.book}
                        b!=null && vm.app.allows(Module.WORLD) && WagersFeature.worldOn(vm.app,w.book) &&
                            wagerToldNext(w,WagerStore(vm.app).list(w.book),System.currentTimeMillis(),vm.app.worldToldAt(b))
                    }.getOrDefault(false)}
                }
                MainButton(if(heard)"Write to $name about it" else "Tell "+name,!vm.sending && !vm.busy){
                    if(!heard){
                        val text=wagerTell(w,score)
                        vm.changeDraft(if(vm.draft.isBlank())text else vm.draft.trimEnd()+"\n\n"+text)
                    }
                    close()
                    vm.page=Page.CHAT
                }
                Minor(if(heard)"Opens the chat with nothing restated: the app tells $name the result with your letters."
                    else "Puts a draft in the chat for you to edit and send.",Modifier.padding(top=8.dp))
                TextButton(onClick=close){Text("Done")}
            }
        }
    }
}
