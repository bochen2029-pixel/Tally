package org.wholemachine.tally

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

// Lane lookback: Year in letters and On this day. The page counts a year of the open profile on this phone
// (LookbackText.kt does the counting and has no Android calls). Chat shows one quiet line on an anniversary.
// One explicit tap asks for a year-end letter: a single request with the profile's prompt, the year's numbers
// and the excerpts left ticked. The letter goes on the tape between turns, the way an errand's does.

private const val ON_THIS_DAY="onthisday/"
private const val ON_THIS_DAY_HIDDEN="onthisday-hidden/"
private const val LOOKBACK_KEY="lookback/"

// When each of your letters went on the tape. A loaded book keeps only the time of the reply.
internal fun lookAskTimes(tape:Tape,book:String):Map<String,Long> = tape.readableDatabase.rawQuery(
    "SELECT turn_id,stamped_ms FROM tape WHERE book=? AND kind='ask'",arrayOf(book)).use{c->
    buildMap{while(c.moveToNext())put(c.getString(0),c.getLong(1))}
}

// On this day as chat's line (OnThisDayLine) and a letter's note (LookbackWorld.kt) both find it: the nearest anniversary
// in the profile, or null. Every revision of chat and every note ask, and only the first ask of a day reads the letters
// (design-015 D27): again once a letter comes or goes, a mark in Memory or the reply settings change, or the day turns.
internal fun lookAnniversary(tape:Tape,book:LetterBook,today:LocalDate,zone:ZoneId=ZoneId.systemDefault()):OnThisDay? =
    lookDays.find(book,today,zone){onThisDay(lookLetters(book,lookAskTimes(tape,book.id),zone),today){book.replies.forReader(it)}.firstOrNull()}
private val lookDays=LookDays()

// The anniversaries found lately, by everything they depend on. A few keys at a time: chat's, and a note's for a letter
// that isn't on the tape yet (a hands-free letter, View context's next one), which counts one letter more.
internal class LookDays(private val keep:Int=8){
    private data class Key(val book:String,val day:LocalDate,val letters:Int,val marks:Map<String,Marking>,
                           val replies:ReplySettings,val zone:ZoneId)
    private val found=object:LinkedHashMap<Key,OnThisDay?>(16,0.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Key,OnThisDay?>)=size>keep
    }
    fun find(book:LetterBook,today:LocalDate,zone:ZoneId,look:()->OnThisDay?):OnThisDay?{
        val key=Key(book.id,today,book.letters.size,book.memory.marks,book.replies,zone)
        synchronized(found){if(found.containsKey(key))return found[key]}
        val day=look()
        synchronized(found){found[key]=day}
        return day
    }
}

// Per profile, in the local key/values: the chat line's switch ("0" is off), the day it was last hidden and
// the last look-back asked for. They travel in a copy with the rest of the tape.
class LookbackStore(private val tape:Tape){
    fun get(book:String)=readLookRecord(tape.setting(LOOKBACK_KEY+book))
    fun put(book:String,r:LookRecord){tape.configure(LOOKBACK_KEY+book,r.packed())}
    fun lineOn(book:String)=tape.setting(ON_THIS_DAY+book)!="0"
    fun setLine(book:String,on:Boolean){tape.configure(ON_THIS_DAY+book,if(on)"1" else "0")}
    fun hiddenOn(book:String)=tape.setting(ON_THIS_DAY_HIDDEN+book)
    fun hide(book:String,day:LocalDate){tape.configure(ON_THIS_DAY_HIDDEN+book,day.toString())}
}

// The one paid request. It lives with the process, not the page, so leaving the page or turning the phone
// never drops a letter that was paid for. One at a time.
object LookbackDesk{
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val lock=Any()
    private var transport:Transport?=null
    var running by mutableStateOf<String?>(null)
        private set
    // The year the page shows, kept while the owner opens a letter in Memory and comes back.
    var picked by mutableStateOf<Pair<String,Int>?>(null)
    // The profile whose Year page is on screen: its letter needs no notification.
    @Volatile var watching:String?=null

    // numbers and excerpts are exactly what the review listed. An exchange excluded in Memory since then is dropped.
    fun ask(app:TallyApp,book:String,year:Int,route:ModelRoute,numbers:List<String>,excerpts:List<LookExcerpt>,today:LocalDate):Boolean{
        val record=LookRecord(LOOKBACK_ID+UUID.randomUUID(),year,System.currentTimeMillis(),"asking")
        val api=Transport(app.client)
        synchronized(lock){
            if(running!=null)return false
            running=record.id
            transport=api
        }
        scope.launch{
            val store=LookbackStore(app.tape)
            var written=false
            try{
                // A letter already written and waiting for chat is never replaced by a new request.
                if(store.get(book)?.state=="ready"){deliver(app,book);return@launch}
                store.put(book,record)
                app.changed()
                val fresh=app.tape.load(book)
                if(!fresh.lookbackMayFollow() || fresh.queued.isNotEmpty())throw RequestIssue(LOOK_BUSY)
                val account=app.tape.account() ?:throw RequestIssue("No AI provider key is saved. Add one in Settings, then ask again.")
                if(account.route!=route)throw RequestIssue("The provider changed after you reviewed this, so nothing was sent. Review it again.")
                val open=fresh.visibleHistory().mapTo(hashSetOf()){it.id}
                val going=excerpts.filter{it.id in open}
                val letter=api.receive(lookbackFrame(fresh.prompt,year,numbers,going,today),account){}.trim()
                if(letter.isBlank())throw RequestIssue("The reply came back empty. Nothing was added to your letters.")
                // Kept before it goes on the tape: a letter that was paid for is never lost to a crash in between.
                store.put(book,record.copy(state="ready",letter=letter,at=System.currentTimeMillis(),sent=lookSent(going.size)))
                written=true
                if(deliver(app,book)=="done")notifyLookback(app,book,year)
            }catch(e:Exception){
                if(!written)runCatching{store.put(book,record.copy(state="failed",at=System.currentTimeMillis(),why=when{
                    api.stopped -> "Stopped. A request that was already sent may still be billed. Nothing was added to your letters."
                    e is RequestIssue -> e.human
                    e is java.net.SocketTimeoutException -> "The connection timed out. Nothing was added to your letters."
                    e is java.io.IOException -> "Couldn’t reach your AI provider. Nothing was added to your letters."
                    else -> "The request didn’t finish. Nothing was added to your letters."
                }))}
            }finally{
                synchronized(lock){if(running==record.id){running=null;transport=null}}
                app.changed()
            }
        }
        return true
    }
    fun stop(){synchronized(lock){transport}?.stop()}

    // A written letter goes on the tape between turns, once. Until then it waits: no second request is made.
    fun deliver(app:TallyApp,book:String):String?{
        val result=synchronized(lock){
            val store=LookbackStore(app.tape)
            val r=store.get(book)?.takeIf{it.state=="ready" && it.letter.isNotBlank()} ?:return null
            if(!app.tape.lookback(book,r.id,r.letter))"ready"
            else{
                store.put(book,r.copy(state="done",letter="",at=System.currentTimeMillis()))
                "done"
            }
        }
        if(result=="done")app.changed()
        return result
    }
}

// Like a Write first letter, Android says it has come, silently during quiet hours. Not while that chat or its Year
// page is on screen. The tap opens the letter's own profile (core openBook reads the extra once the tape has loaded).
private fun notifyLookback(app:TallyApp,book:String,year:Int){
    if(app.visibleChat==book || LookbackDesk.watching==book)return
    runCatching{
        val m=app.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("letters","Agenda and letters",NotificationManager.IMPORTANCE_DEFAULT))
        if(!m.areNotificationsEnabled())return
        val name=app.tape.library().firstOrNull{it.id==book}?.name.orEmpty().ifBlank{"Tally"}
        val open=Intent(app,MainActivity::class.java).putExtra(OPEN_BOOK,book)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap=PendingIntent.getActivity(app,(LOOKBACK_KEY+book).hashCode(),open,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n=NotificationCompat.Builder(app,"letters").setSmallIcon(R.drawable.notification)
            .setContentTitle("$name looked back at $year").setContentText("The letter is waiting in chat.")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(tap)
            .setSilent(!Unattended.mayNotify(app)).build()
        m.notify("lookback",book.hashCode(),n)
    }
}

private class LookData(val letters:List<LookLetter>,val years:List<Int>,val wagers:List<Wager>,val games:List<GoGame>,val meetings:List<Session>,
                       val failed:Boolean=false)
private class LookView(val year:Int,val look:YearLook,val wagers:LookWagers?,val games:List<LookGame>,val meetings:LookMeetings?,
                       val numbers:List<String>,val excerpts:List<LookExcerpt>)

// Each source is read by itself. A table that is missing, a row that won't read or a feature that is switched
// off leaves its panel out and nothing else.
private fun loadLook(app:TallyApp,book:LetterBook):LookData{
    val letters=lookLetters(book,runCatching{lookAskTimes(app.tape,book.id)}.getOrDefault(emptyMap()))
    val wagers:List<Wager> = if(!app.allows(Module.WAGERS))emptyList() else runCatching{WagerStore(app).list(book.id)}.getOrDefault(emptyList())
    val games:List<GoGame> = if(!app.allows(Module.GO))emptyList() else runCatching{
        app.tape.readableDatabase.rawQuery("SELECT id,revision,body FROM go_games WHERE book=?",arrayOf(book.id)).use{c->
            buildList<GoGame>{while(c.moveToNext())runCatching{GoGame.read(book.id,c.getString(0),c.getInt(1),c.getString(2))}.getOrNull()?.let{add(it)}}
        }
    }.getOrDefault(emptyList())
    val meetings:List<Session> = if(!app.allows(Module.MEETING))emptyList() else runCatching{app.meetings.inventory(book.id)}.getOrDefault(emptyList())
    return LookData(letters,lookYears(letters),wagers,games,meetings)
}
private fun yearView(d:LookData,book:LetterBook,year:Int,today:LocalDate):LookView{
    val look=yearLook(d.letters,book.memory.receipts,year)
    val wagers=yearWagers(d.wagers,year)
    val games=yearGames(d.games,year)
    val meetings=yearMeetings(d.meetings,year)
    return LookView(year,look,wagers,games,meetings,lookNumbers(look,wagers,games,meetings),lookExcerpts(look,d.letters,year==today.year))
}

@Composable private fun LookPanel(title:String,content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().padding(top=14.dp).clip(fieldShape).background(Sheet).border(1.dp,Rule,fieldShape)
        .padding(horizontal=17.dp,vertical=16.dp)){
        Label(title)
        Spacer(Modifier.height(9.dp))
        content()
    }
}
@Composable private fun LookFigure(value:String,what:String,tag:String,modifier:Modifier=Modifier){
    Column(modifier){
        Text(value,Modifier.testTag(tag),fontFamily=Serif,fontSize=34.sp,color=Ink,letterSpacing=(-.6).sp)
        Minor(what)
    }
}
@Composable private fun LookFact(what:String,value:String){
    Row(Modifier.fillMaxWidth().padding(top=9.dp)){
        Text(what,Modifier.weight(.42f).padding(end=8.dp),color=Muted,fontSize=14.sp,lineHeight=20.sp)
        Text(value,Modifier.weight(.58f),color=Ink,fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.Medium)
    }
}
@Composable private fun LookLine(line:String,under:String,onClick:(()->Unit)?=null){
    Column(Modifier.fillMaxWidth().then(if(onClick==null)Modifier else Modifier.clickable(onClick=onClick)).padding(vertical=7.dp)){
        Text("“"+line+"”",fontFamily=Serif,fontSize=19.sp,lineHeight=26.sp,color=Ink)
        Minor(under,Modifier.padding(top=4.dp))
    }
}
@Composable private fun LookChip(label:String,selected:Boolean,onClick:()->Unit)=
    FilterChip(selected,onClick,label={Text(label,fontSize=13.sp)},
        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))

@Composable fun YearPage(vm:HomeModel){
    val book=vm.book ?:return
    val app=vm.app
    val name=book.displayName
    val scope=rememberCoroutineScope()
    val revision by app.revision.collectAsState()
    val delayed by app.delayedTurn.collectAsState()
    // The day moves on while the page stays open or waits behind the lock screen, as the chat line's does: On this day,
    // the year under way and the request's "today" all follow it.
    var today by remember{mutableStateOf(LocalDate.now())}
    LaunchedEffect(Unit){
        while(true){
            delay(60_000L)
            LocalDate.now().let{if(it!=today)today=it}
        }
    }
    val data by produceState<LookData?>(null,book,revision){
        value=withContext(Dispatchers.IO){
            runCatching{loadLook(app,book)}.getOrElse{LookData(emptyList(),emptyList(),emptyList(),emptyList(),emptyList(),failed=true)}
        }
    }
    val record by produceState<LookRecord?>(null,book.id,revision){
        value=withContext(Dispatchers.IO){runCatching{LookbackStore(app.tape).get(book.id)}.getOrNull()}
    }
    var lineOn by remember(book.id){mutableStateOf(true)}
    var review by rememberSaveable(book.id){mutableStateOf(false)}
    var unticked by rememberSaveable(book.id){mutableStateOf("")}
    var reading by remember(book.id){mutableStateOf<String?>(null)}
    // In progress: a reply being written or still to come, a failed letter, waiting parts. The tape applies the same rule.
    val inProgress=vm.sending || delayed!=null || book.queued.isNotEmpty() || !book.lookbackMayFollow()
    LaunchedEffect(book.id){lineOn=withContext(Dispatchers.IO){runCatching{LookbackStore(app.tape).lineOn(book.id)}.getOrDefault(true)}}
    LaunchedEffect(book.id,inProgress,revision){
        if(!inProgress)withContext(Dispatchers.IO){runCatching{LookbackDesk.deliver(app,book.id)}}
    }
    LifecycleResumeEffect(book.id){
        LookbackDesk.watching=book.id
        LocalDate.now().let{if(it!=today)today=it}
        onPauseOrDispose{if(LookbackDesk.watching==book.id)LookbackDesk.watching=null}
    }
    // The chosen year outlasts a visit to Memory and a turn of the phone, not the page.
    DisposableEffect(book.id){onDispose{if(vm.page!=Page.YEAR && vm.page!=Page.MEMORY)LookbackDesk.picked=null}}
    fun open(id:String){
        val e=book.letters.firstOrNull{it.id==id} ?:return
        if(!e.outgoing && e.answer!=null && app.allows(Module.MEMORY) && !vm.busy && !vm.sending && !app.voice.value.busy())vm.openMemory(id)
        else reading=id
    }
    val d=data
    Column(Modifier.fillMaxSize()){
        Header("Year in letters",vm::closePage)
        if(d==null){
            LinearProgressIndicator(Modifier.fillMaxWidth(),color=Leaf,trackColor=Tint)
            return@Column
        }
        if(d.failed){
            Minor("Couldn’t read the letters on this phone just now. Nothing was changed. Open this page again in a moment.",Modifier.padding(edge),Clay)
            return@Column
        }
        if(d.years.isEmpty()){
            YearEmpty(vm,name)
            return@Column
        }
        val chosen=LookbackDesk.picked?.takeIf{it.first==book.id}?.second
        val year=when{chosen!=null && chosen in d.years->chosen;today.year in d.years->today.year;else->d.years.first()}
        // The year shown stays until another is tapped. A letter that opens a newer year (the look-back itself, after a
        // quiet spell or early in January) or midnight on New Year's Eve doesn't move the page under the owner.
        LaunchedEffect(book.id,year){if(chosen==null)LookbackDesk.picked=book.id to year}
        // The year it was counted for, and the count: null when counting failed.
        val view by produceState<Pair<Int,LookView?>?>(null,d,year,today){
            value=year to withContext(Dispatchers.Default){runCatching{yearView(d,book,year,today)}.getOrNull()}
        }
        val counted=view?.takeIf{it.first==year}
        val v=counted?.second
        val todays=remember(d,today){onThisDay(d.letters,today){book.replies.forReader(it)}}
        val route=vm.latest?.routes?.active
        val running=LookbackDesk.running
        val rec=record
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=18.dp)){
            Label("Looking back · "+name)
            Spacer(Modifier.height(4.dp))
            Text(year.toString(),Modifier.testTag("look-year"),fontFamily=Serif,fontSize=46.sp,color=Ink,letterSpacing=(-1.2).sp)
            if(d.years.size>1)FlowRow(Modifier.fillMaxWidth().padding(top=2.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                for(y in d.years)LookChip(y.toString(),y==year){LookbackDesk.picked=book.id to y;unticked=""}
            }
            Spacer(Modifier.height(6.dp))
            Minor("Counted on this phone from the letters saved here. No request is made and nothing is charged.")
            if(counted==null)LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=18.dp),color=Leaf,trackColor=Tint)
            else if(v==null)Minor("Couldn’t count $year on this phone just now. Nothing was changed.",Modifier.padding(top=18.dp),Clay)
            else{
                val look=v.look
                LookPanel("Letters"){
                    Row{
                        LookFigure(lookCount(look.letters),if(look.letters==1)"letter from you" else "letters from you","look-letters",Modifier.weight(1f))
                        LookFigure(lookCount(look.replies),if(look.replies==1)"reply from $name" else "replies from $name","look-replies",Modifier.weight(1f))
                    }
                    Minor(lookCount(look.myWords)+" words from you · "+lookCount(look.theirWords)+" from "+name,Modifier.padding(top=10.dp).testTag("look-words"))
                }
                if(look.letters>0)LookPanel("Days"){
                    LookFigure(lookCount(look.days),if(look.days==1)"day you wrote on" else "days you wrote on","look-days")
                    look.run?.takeIf{it.days>=2}?.let{LookFact("Longest run",lookDays(it.days)+" in a row · "+lookSpanLabel(it))}
                    look.silence?.let{LookFact("Longest silence",lookDays(it.days)+" · "+lookSpanLabel(it))}
                    look.month?.let{LookFact("Busiest month",it.getDisplayName(TextStyle.FULL,Locale.US)+" · "+lookLettersLabel(look.monthLetters))}
                    look.weekday?.let{LookFact("Busiest weekday",it.getDisplayName(TextStyle.FULL,Locale.US)+" · "+lookLettersLabel(look.weekdayLetters))}
                }
                look.hour?.let{h->
                    LookPanel("The hour you write"){
                        val lake=app.allows(Module.SKY)
                        if(lake){
                            Landscape(Modifier.fillMaxWidth().height(124.dp),h+.5f)
                            Spacer(Modifier.height(12.dp))
                        }
                        Text(lookHour(h),Modifier.testTag("look-hour"),fontFamily=Serif,fontSize=30.sp,color=Ink)
                        Minor("You most often write between "+lookHour(h)+" and "+lookHour((h+1)%24)+" · "+lookLettersLabel(look.hourLetters)+" in "+year+
                            (if(lake)". The lake at that hour." else "."))
                    }
                }
                look.first?.let{first->
                    LookPanel(if(look.last==null)"The first letter" else "First and last"){
                        LookLine(first.line,"The year opened · "+first.day.format(lookMonthDay)){open(first.id)}
                        look.last?.let{LookLine(it.line,(if(year==today.year)"Most recently · " else "The year closed · ")+it.day.format(lookMonthDay)){open(it.id)}}
                    }
                }
                look.longest?.let{
                    LookPanel("Your longest letter"){
                        LookLine(it.line,it.day.format(lookMonthDay)+" · "+lookCount(it.words)+(if(it.words==1)" word" else " words")){open(it.id)}
                    }
                }
                if(look.recalled.isNotEmpty())LookPanel("Came back most often"){
                    Minor("Earlier letters that long memory brought back into a reply in $year. Tap one to open the original.")
                    for(r in look.recalled)LookLine(r.line,r.day.format(lookDate)+" · came back "+lookTimes(r.times)){open(r.id)}
                }
                if(look.byPost+look.wroteFirst+look.errands+look.lookbacks+look.photos>0)LookPanel("Along the way"){
                    if(look.byPost>0)LookFact("Replies by post",lookCount(look.byPost))
                    if(look.wroteFirst>0)LookFact("$name wrote first",lookTimes(look.wroteFirst))
                    if(look.errands>0)LookFact("Errands that brought a letter",lookCount(look.errands))
                    if(look.lookbacks>0)LookFact("Letters looking back",lookCount(look.lookbacks))
                    if(look.photos>0)LookFact("Photos you sent",lookCount(look.photos))
                }
                v.wagers?.let{w->
                    LookPanel("The tally"){
                        Text("You "+w.me+" · "+name+" "+w.agent,fontFamily=Serif,fontSize=26.sp,color=Ink)
                        Minor((if(w.settled==1)"1 wager settled" else lookCount(w.settled)+" wagers settled")+" in "+year+
                            (if(w.calledOff>0)" · "+w.calledOff+" called off" else ""),Modifier.padding(top=4.dp))
                    }
                }
                if(v.games.isNotEmpty())LookPanel("Correspondence Go"){
                    Text("You "+v.games.count{it.won}+" · "+name+" "+v.games.count{!it.won},fontFamily=Serif,fontSize=26.sp,color=Ink)
                    Minor(if(v.games.size==1)"1 game finished" else v.games.size.toString()+" games finished",Modifier.padding(top=4.dp))
                    for(g in v.games)LookFact(g.size.toString()+" × "+g.size+" · "+g.day.format(lookMonthDay),(if(g.won)"You won " else "$name won ")+g.how)
                }
                v.meetings?.let{m->
                    LookPanel("Meetings"){
                        LookFigure(lookCount(m.held),if(m.held==1)"meeting held" else "meetings held","look-meetings")
                        Minor(lookDuration(m.ms)+" recorded",Modifier.padding(top=4.dp))
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            Label("On this day")
            Spacer(Modifier.height(4.dp))
            if(todays.isEmpty())Minor("Nothing from "+today.format(lookMonthDay)+" in earlier years yet.",Modifier.padding(vertical=6.dp))
            else for(e in todays)LookLine(e.line,(if(e.years==1)"A year ago" else e.years.toString()+" years ago")+" · "+e.day.format(lookDate)+
                (if(e.outgoing)" · $name wrote" else "")){open(e.id)}
            ChoiceRow("Show On this day in chat","One quiet line at the top of the chat when a letter has an anniversary. Tap it to open the letter, "+
                "or hide it for the day. It is found on this phone, with no request.",lineOn){on->
                lineOn=on
                scope.launch(Dispatchers.IO){runCatching{LookbackStore(app.tape).setLine(book.id,on)}}
            }
            Spacer(Modifier.height(20.dp))
            Label("A letter from $name")
            Spacer(Modifier.height(6.dp))
            Minor("$name can look back at $year in a letter. It is one paid request to your AI provider, made only when you tap. "+
                "You first see exactly what is sent: the year’s numbers and the opening words of a few letters, each of which you can untick.")
            Spacer(Modifier.height(8.dp))
            when{
                rec==null -> {}
                rec.state=="asking" && running==rec.id -> Row(verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.weight(1f)){ReplyActivity("$name is looking back at "+rec.year,rec.id)}
                    TextButton(onClick={LookbackDesk.stop()}){Text("Stop")}
                }
                rec.state=="asking" -> Minor("Tally closed before the letter about "+rec.year+" arrived. A request that was already sent may still be billed. "+
                    "Nothing was added to your letters.",color=Clay)
                rec.state=="ready" -> Minor("Written. It arrives in chat when the exchange in progress there is finished.",color=Leaf)
                rec.state=="done" -> Row(verticalAlignment=Alignment.CenterVertically){
                    Minor("$name’s letter about "+rec.year+" arrived "+day(rec.at)+(if(rec.sent.isBlank())"" else ", written from "+rec.sent)+".",
                        Modifier.weight(1f),Leaf)
                    TextButton(onClick={vm.jump++;vm.page=Page.CHAT}){Text("Read it in chat")}
                }
                else -> Minor(rec.why.ifBlank{"The request didn’t finish. Nothing was added to your letters."},color=Clay)
            }
            val blocked=when{
                app.switches.plain -> "Text only is on, so nothing is asked from here. Switch features back on in Circuit breakers."
                vm.latest?.keySet!=true || route==null -> "Add an AI provider key in Settings to ask."
                running!=null || rec?.state=="ready" -> null
                inProgress -> "An exchange is in progress in chat. Finish it there first. Nothing is sent from here until then."
                else -> null
            }
            if(blocked!=null)Minor(blocked,Modifier.padding(vertical=6.dp),Clay)
            Spacer(Modifier.height(8.dp))
            MainButton("Ask $name to look back",v!=null && !v.look.empty && blocked==null && running==null && rec?.state!="ready",false){
                unticked=""
                review=true
            }
            Spacer(Modifier.height(22.dp))
            Minor("A letter is counted on the day of its own saved clock, wherever the phone is now. Set-aside and failed letters are left out. "+
                "Exchanges you excluded in Memory are counted, but never quoted here and never sent.")
            Spacer(Modifier.height(12.dp))
        }
        if(review && v!=null && route!=null){
            val off=remember(unticked){unticked.split('\n').filter{it.isNotEmpty()}.toSet()}
            LookReview(name,route,v,today,off,{key,on->unticked=(if(on)off-key else off+key).joinToString("\n")},{review=false}){going->
                review=false
                if(inProgress)vm.problem=LOOK_BUSY
                else if(!LookbackDesk.ask(app,book.id,v.year,route,v.numbers,going,today))vm.info="A look-back is already being written."
            }
        }
    }
    reading?.let{id->LookLetterReader(book,id){reading=null}}
}

@Composable private fun ColumnScope.YearEmpty(vm:HomeModel,name:String){
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=24.dp),
        horizontalAlignment=Alignment.CenterHorizontally){
        if(vm.app.allows(Module.SKY))Landscape(Modifier.widthIn(max=430.dp).fillMaxWidth().height(136.dp),
            localDate(System.currentTimeMillis()).let{it.hour+it.minute/60f})
        Spacer(Modifier.height(24.dp))
        Text("Nothing to look back on yet",fontFamily=Serif,fontSize=26.sp,color=Ink)
        Spacer(Modifier.height(8.dp))
        Text("Once you and $name have exchanged a letter, this page counts the year on this phone: the letters, the days you wrote on "+
            "and the hour you most often write. Nothing is sent anywhere.",textAlign=TextAlign.Center,fontSize=14.sp,lineHeight=21.sp,color=Muted)
    }
    HorizontalDivider(color=Rule)
    Box(Modifier.padding(horizontal=edge,vertical=12.dp)){MainButton("Back to chat",true,false,vm::closePage)}
}

// Exactly what goes, before it goes: the instruction word for word, the numbers as they are sent and every
// excerpt, each of which can be unticked.
@Composable private fun LookReview(name:String,route:ModelRoute,v:LookView,today:LocalDate,off:Set<String>,toggle:(String,Boolean)->Unit,
                                   close:()->Unit,ask:(List<LookExcerpt>)->Unit){
    val going=v.excerpts.filter{it.key !in off}
    val host=runCatching{route.base().host}.getOrDefault("")
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()){
            Header("Ask $name to look back",close)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
                Label("One paid request")
                Spacer(Modifier.height(7.dp))
                Text(route.host.label+" · "+route.model+" at "+host+" receives this profile’s prompt, the instruction below and the numbers and "+
                    "excerpts listed here. Nothing else goes: no other letters and no memory. Your provider may charge for it.",
                    color=Ink,fontSize=15.sp,lineHeight=22.sp)
                Spacer(Modifier.height(18.dp))
                Label("The instruction")
                Minor(lookInstruction(v.year,today,going.isNotEmpty()),Modifier.padding(top=5.dp))
                Spacer(Modifier.height(18.dp))
                Label("The year’s numbers")
                Minor("Sent as written here. “The writer” is you and “you” is $name.",Modifier.padding(top=5.dp,bottom=3.dp))
                for(line in v.numbers)Text(line,Modifier.padding(top=5.dp),color=Ink,fontSize=14.sp,lineHeight=20.sp)
                Spacer(Modifier.height(18.dp))
                Label(if(v.excerpts.isEmpty())"Excerpts" else "Excerpts · "+going.size+" of "+v.excerpts.size)
                Minor(if(v.excerpts.isEmpty())"No letter openings go with these numbers."
                    else "The first $LOOK_EXCERPT characters of each letter. Untick any you’d rather keep on this phone. Exchanges you excluded in Memory are never offered.",
                    Modifier.padding(top=5.dp,bottom=3.dp))
                v.excerpts.forEachIndexed{i,x->
                    val on=x.key !in off
                    Row(Modifier.fillMaxWidth().testTag("look-excerpt-$i").toggleable(on,role=Role.Checkbox,onValueChange={toggle(x.key,it)})
                        .padding(vertical=8.dp),verticalAlignment=Alignment.Top){
                        Checkbox(on,null)
                        Column(Modifier.weight(1f).padding(start=9.dp,top=2.dp)){
                            Minor(x.label)
                            Text(x.text,Modifier.padding(top=3.dp),fontFamily=Serif,fontSize=15.sp,lineHeight=21.sp,color=if(on)Ink else Muted)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Minor("The letter arrives in chat marked Looking back and stays on your tape like any other letter. "+
                    "If an exchange is in progress when it is written, it waits for that to finish.")
                Spacer(Modifier.height(8.dp))
            }
            HorizontalDivider(color=Rule)
            Column(Modifier.padding(horizontal=edge,vertical=12.dp)){
                MainButton("Ask now · one paid request",true,false){ask(going)}
                TextButton(onClick=close,modifier=Modifier.align(Alignment.CenterHorizontally)){Text("Cancel")}
            }
        }
    }
}

// The original, for a letter Memory doesn't list (one Tally wrote by itself, one still unanswered) or with
// long memory switched off.
@Composable private fun LookLetterReader(book:LetterBook,id:String,close:()->Unit){
    val e=book.letters.firstOrNull{it.id==id}
    if(e==null){
        LaunchedEffect(id){close()}
        return
    }
    Dialog(onDismissRequest=close){
        Column(Modifier.clip(RoundedCornerShape(24.dp)).background(Paper).verticalScroll(rememberScrollState()).padding(19.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Label(e.volumeTime()?.format(lookDate) ?:"Original letter")
                Spacer(Modifier.weight(1f))
                Action(Icons.Outlined.Close,"Close",action=close)
            }
            if(!e.outgoing){
                Label("You")
                Spacer(Modifier.height(7.dp))
                SelectionContainer{Text(e.user.ifBlank{"Photo"},color=Ink,fontSize=16.sp,lineHeight=23.sp)}
                Spacer(Modifier.height(20.dp))
            }
            if(e.answer!=null){
                Label(book.displayName+(if(e.outgoing)" · "+outgoingMark(e.id) else ""))
                Spacer(Modifier.height(7.dp))
                SelectionContainer{Text(book.replies.forReader(e.answer),color=Ink,fontFamily=Serif,fontSize=18.sp,lineHeight=26.sp)}
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// Chat: at most one quiet line at the top when a letter has an anniversary today. It is found on this phone.
// Tapping opens the original, the cross hides it until tomorrow and the Year page turns it off for the profile.
@Composable fun OnThisDayLine(vm:HomeModel,book:LetterBook,free:Boolean){
    val app=vm.app
    val scope=rememberCoroutineScope()
    val revision by app.revision.collectAsState()
    // A look-back letter that waited for an exchange to finish arrives as soon as chat is free again.
    LaunchedEffect(book.id,free,book.letters.size,revision){
        if(free)withContext(Dispatchers.IO){runCatching{LookbackDesk.deliver(app,book.id)}}
    }
    if(app.switches.plain)return
    var today by remember{mutableStateOf(LocalDate.now())}
    LaunchedEffect(Unit){
        while(true){
            delay(60_000L)
            LocalDate.now().let{if(it!=today)today=it}
        }
    }
    var hidden by remember(book.id,today){mutableStateOf(false)}
    var reading by remember(book.id){mutableStateOf(false)}
    val found by produceState<OnThisDay?>(null,book.id,book.letters.size,book.memory.marks,today,revision){
        value=withContext(Dispatchers.IO){runCatching{
            val store=LookbackStore(app.tape)
            if(!store.lineOn(book.id) || store.hiddenOn(book.id)==today.toString())null
            else lookAnniversary(app.tape,book,today)
        }.getOrNull()}
    }
    val e=found?.takeIf{!hidden} ?:return
    Row(Modifier.fillMaxWidth().clickable(enabled=free){
        vm.pauseDispatch()
        if(!e.outgoing && app.allows(Module.MEMORY))vm.openMemory(e.id) else reading=true
    }.padding(start=edge,end=4.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(Icons.Outlined.HistoryEdu,null,Modifier.size(16.dp),tint=Leaf)
        Text(onThisDayLabel(e,today)+" · "+e.line,Modifier.weight(1f).padding(start=8.dp),fontSize=13.sp,color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
        IconButton(onClick={
            hidden=true
            scope.launch(Dispatchers.IO){runCatching{LookbackStore(app.tape).hide(book.id,today)}}
        },modifier=Modifier.size(40.dp)){Icon(Icons.Outlined.Close,"Hide On this day until tomorrow",Modifier.size(15.dp),tint=Muted)}
    }
    if(reading)LookLetterReader(book,e.id){reading=false}
}
