package org.wholemachine.tally

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID

// Lane errands: questions Tally looks into later, and answers checked again later. The table, the page,
// the chat chip, Check again and the sources of an errand's letter. Store and worker: ErrandWork.kt.
// Plain text work (phrases, evidence, citations, staleness, changes): ErrandText.kt.

// The errands table and its columns: createErrands, Schema.kt.

// Chat hands a question to the form through this holder, as the tally does. turn and due: her reply whose promise it is
// (ErrandPromise.kt), when no source was ready to keep it in one tap, and the time she named.
data class ErrandDraft(val book:String,val question:String,val sentence:String,val turn:String="",val due:Long=0L)
object ErrandSeed{
    var pending by mutableStateOf<ErrandDraft?>(null)
    var kept by mutableStateOf<String?>(null)
}

// Whether this profile runs errands. The first time chat shows in a process, planned errands are scheduled
// again if their work is missing (after a restore from a copy, for instance). Work already queued stays.
// A letter that waited for an exchange to finish arrives as soon as chat is free again.
@Volatile private var recovered=false
@Composable private fun rememberErrandsOn(vm:HomeModel,book:String):Boolean{
    val revision by vm.app.revision.collectAsState()
    val on by produceState(false,book,revision){
        val free=vm.book?.id==book && vm.book?.pending==null && vm.book?.resting?.let{errandMayFollow("ask",it.pause)}!=false && !vm.sending
        value=withContext(Dispatchers.IO){runCatching{
            val store=ErrandStore(vm.app)
            if(!recovered){recovered=true;store.recover()}
            val enabled=store.enabled(book)
            if(enabled && free && vm.app.allows(Module.ERRANDS))
                for(e in store.waiting(book))ErrandRunner(vm.app,Transport(vm.app.client)).run(e.id)
            enabled
        }.getOrDefault(false)}
    }
    return on
}

@Composable private fun ErrandChip(label:String,selected:Boolean,enabled:Boolean=true,onClick:()->Unit)=
    FilterChip(selected,onClick,label={Text(label,fontSize=13.sp)},enabled=enabled,
        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))

// Above the composer: a draft that asks Tally to look into something can become an errand. The draft stays unsent.
@Composable fun ErrandHint(vm:HomeModel,book:LetterBook,free:Boolean){
    val on=rememberErrandsOn(vm,book.id)
    val found=remember(vm.draft){errandAsk(vm.draft)} ?:return
    if(!on)return
    if(found.sentence==ErrandSeed.kept){
        Minor("Kept as an errand",Modifier.padding(horizontal=edge,vertical=6.dp),Leaf)
        return
    }
    Row(Modifier.fillMaxWidth().clickable(enabled=free){
        vm.pauseDispatch()
        ErrandSeed.pending=ErrandDraft(book.id,found.question,found.sentence)
        vm.page=Page.ERRANDS
    }.padding(horizontal=edge,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(Icons.Outlined.TravelExplore,null,Modifier.size(17.dp),tint=Leaf)
        Text("Make this an errand",Modifier.padding(start=7.dp),fontSize=13.sp,color=Leaf)
    }
}

// Under a reply: the sources of an errand's letter (kept visible with the breaker off, like web sources),
// Check again for a reply that used sources, or her promise to look into something in one that didn't.
@Composable fun ErrandLine(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){
    if(e.outgoing){
        if(isErrand(e.id))LetterSources(vm,e.id)
        return
    }
    if(e.answer==null || !vm.app.allows(Module.ERRANDS))return
    if(e.browserTurn || (e.webRefs.isEmpty() && e.recordRefs.isBlank()))ErrandPromiseRow(vm,book,e,text,free)
    else CheckAgain(vm,book,e,free)
}

@Composable private fun LetterSources(vm:HomeModel,id:String){
    val revision by vm.app.revision.collectAsState()
    val errand by produceState<Errand?>(null,id,revision){
        value=withContext(Dispatchers.IO){runCatching{ErrandStore(vm.app).get(id)}.getOrNull()}
    }
    val e=errand ?:return
    val items=remember(e.sources){errandSources(e.sources)}
    var open by remember(id){mutableStateOf(false)}
    TextButton(onClick={open=true},contentPadding=PaddingValues(horizontal=3.dp)){
        Icon(Icons.Outlined.TravelExplore,null,Modifier.size(17.dp))
        Text(if(items.isEmpty())"About this errand" else "Sources · "+items.size,Modifier.padding(start=6.dp))
    }
    if(open)SourcesDialog(e,items){open=false}
}

private fun openable(s:ErrandSource):String?=if(s.web)publicLink(s.link)?.takeIf{it.isHttps}?.toString()
    else RecordSource.entries.firstOrNull{it.title==s.origin}?.let{googleRecordLink(it,s.link)}?.takeIf{it.isNotEmpty()}

@Composable private fun SourcesDialog(e:Errand,items:List<ErrandSource>,close:()->Unit){
    val uri=LocalUriHandler.current
    var issue by remember{mutableStateOf(false)}
    val now=System.currentTimeMillis()
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()){
            Header("Errand sources",close)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(edge)){
                Label((if(e.check)"Checked again · " else "Looked into · ")+errandDay(e.finished,now))
                Text(e.question.errandShown(),Modifier.padding(top=8.dp),color=Ink,fontFamily=Serif,fontSize=19.sp,lineHeight=25.sp)
                Minor(if(items.isEmpty())"This letter cites none of the sources Tally gathered."
                    else "The sources this letter cites, as Tally found them. Tap a link to open it in your browser. Check important facts in the originals.",
                    Modifier.padding(vertical=10.dp))
                if(issue)Minor("No browser could open that link.",color=Clay)
                items.forEachIndexed{i,s->
                    HorizontalDivider(color=Rule)
                    val link=openable(s)
                    Column(Modifier.fillMaxWidth().clickable(enabled=link!=null){
                        runCatching{uri.openUri(link!!)}.onFailure{issue=true}
                    }.padding(vertical=15.dp)){
                        Text("["+(i+1)+"] "+(if(s.web)"" else s.origin+" · ")+s.title,color=Ink,fontFamily=Serif,fontSize=18.sp,lineHeight=24.sp)
                        val notes=listOfNotNull(s.date.ifBlank{null},when(s.change){"new"->"New since the reply";"updated"->"Updated since the reply";else->null})
                        if(notes.isNotEmpty())Minor(notes.joinToString(" · "),Modifier.padding(top=5.dp))
                        if(s.stale)Minor("Possibly stale · check the date before relying on it",Modifier.padding(top=3.dp),Clay)
                        if(link!=null)Minor(link,Modifier.padding(top=5.dp),Leaf)
                        else if(!s.web)Minor("A record saved on this phone",Modifier.padding(top=5.dp))
                    }
                }
            }
        }
    }
}

@Composable private fun CheckAgain(vm:HomeModel,book:LetterBook,e:Exchange,free:Boolean){
    val revision by vm.app.revision.collectAsState()
    val state by produceState<Pair<Boolean,Errand?>?>(null,book.id,e.id,revision){
        value=withContext(Dispatchers.IO){runCatching{
            ErrandStore(vm.app).let{it.enabled(book.id) to it.checking(book.id,e.id)?.takeIf{c->c.open}}
        }.getOrNull()}
    }
    val (on,planned)=state ?:return
    if(!on)return
    var open by remember(e.id){mutableStateOf(false)}
    TextButton(enabled=free,onClick={if(planned!=null)vm.page=Page.ERRANDS else open=true},contentPadding=PaddingValues(horizontal=3.dp)){
        Icon(Icons.Outlined.Update,null,Modifier.size(17.dp))
        Text(if(planned!=null)"Check planned · "+errandWhen(planned.next,System.currentTimeMillis()) else "Check again",Modifier.padding(start=6.dp))
    }
    if(open)CheckDialog(vm,book,e){open=false}
}

@Composable private fun CheckDialog(vm:HomeModel,book:LetterBook,e:Exchange,close:()->Unit){
    val app=vm.app
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val ask=rememberAskNotifications(vm)
    val today=LocalDate.now()
    var day by remember{mutableStateOf<LocalDate?>(null)}
    var working by remember{mutableStateOf(false)}
    val usesWeb=e.webRefs.isNotEmpty()
    val intent=remember(e.user){if(usesWeb)recheckIntent(e.user) else null}
    val access=app.webAccess(book.id)
    val webKey=vm.latest?.routes?.saved?.any{it.host==ModelHost.DEEPSEEK}==true
    val provider=vm.latest?.routes?.active?.host?.label ?:"your AI provider"
    val blocked=checkWithheld(book,e.id) ?: when{
        !usesWeb -> if(app.errandRecordsOn())null else "My records is off in Circuit breakers."
        intent==null -> "This reply’s web request can’t be repeated as written."
        intent.fetch && !access.fetch -> "Read a page is off for this profile. Turn it on in Web access first."
        !intent.fetch && !access.search -> "Web search is off for this profile. Turn it on in Web access first."
        !webKey -> "Add a direct DeepSeek key in Web access first."
        else -> null
    }
    val choices=listOf("Tomorrow morning" to today.plusDays(1),"In a week" to today.plusDays(7))
    AlertDialog(onDismissRequest=close,title={Text("Check again",fontFamily=Serif)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Minor("At that time Tally repeats "+(if(usesWeb)"the same web request" else "the same search of your saved records")+
                " and compares what it finds with the sources this reply used. If something changed, a short letter with sources arrives. "+
                "If nothing changed, nothing is sent and Errands shows No change.")
            FlowRow(Modifier.padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                for((label,date) in choices)ErrandChip(label,day==date){day=date}
                val other=day?.takeIf{d->choices.none{it.second==d}}
                ErrandChip(other?.format(DateTimeFormatter.ofPattern("EEE, MMM d")) ?:"Pick a date",other!=null){
                    val start=day ?:today.plusDays(1)
                    DatePickerDialog(context,{_,y,m,d->day=LocalDate.of(y,m+1,d)},start.year,start.monthValue-1,start.dayOfMonth)
                        .apply{datePicker.minDate=today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()}.show()
                }
            }
            Minor(if(usesWeb)"Around 8 AM that day DeepSeek receives “"+intent?.term.orEmpty()+"” again. Only a change costs one more request to $provider. Both may charge you."
                else "Around 8 AM that day your saved records are compared on this phone. Only a change costs one request to $provider, with the changed excerpts.")
            if(blocked!=null)Minor(blocked,Modifier.padding(top=8.dp),Clay)
        }
    },confirmButton={TextButton(enabled=day!=null && blocked==null && !working,onClick={
        val at=checkMorning(day ?:return@TextButton)
        working=true
        scope.launch{
            val (first,ok)=withContext(Dispatchers.IO){runCatching{ErrandStore(app).let{s->s.none() to s.planCheck(book.id,e,at)}}.getOrNull()} ?:(false to false)
            working=false
            if(!ok){vm.problem="Couldn’t keep this check. Check that errands are on for this profile and try again.";return@launch}
            if(first)ask()
            vm.info="Check planned · "+errandWhen(at,System.currentTimeMillis())
            close()
        }
    }){Text("Keep this check")}},dismissButton={TextButton(onClick=close){Text("Cancel")}})
}

private fun pickMoment(context:Context,start:Long,chosen:(Long)->Unit){
    val t=localDate(start)
    DatePickerDialog(context,{_,y,m,d->
        TimePickerDialog(context,{_,h,min->chosen(LocalDateTime.of(y,m+1,d,h,min).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())},
            t.hour,t.minute,android.text.format.DateFormat.is24HourFormat(context)).show()
    },t.year,t.monthValue-1,t.dayOfMonth).apply{datePicker.minDate=System.currentTimeMillis()-1000}.show()
}

@Composable fun ErrandsPage(vm:HomeModel){
    val book=vm.book ?:return
    val app=vm.app
    val name=book.displayName
    val store=remember(app){ErrandStore(app)}
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    val ask=rememberAskNotifications(vm)
    val revision by app.revision.collectAsState()
    var errands by remember(book.id){mutableStateOf<List<Errand>?>(null)}
    var optIn by remember(book.id){mutableStateOf(false)}
    var failed by remember(book.id){mutableStateOf(false)}
    var working by remember{mutableStateOf(false)}
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    var form by rememberSaveable(book.id){mutableStateOf(false)}
    var question by rememberSaveable(book.id){mutableStateOf("")}
    var choice by rememberSaveable(book.id){mutableStateOf("")}
    var picked by rememberSaveable(book.id){mutableLongStateOf(0L)}
    var useWeb by rememberSaveable(book.id){mutableStateOf(false)}
    var useRecords by rememberSaveable(book.id){mutableStateOf(false)}
    var fromChat by rememberSaveable(book.id){mutableStateOf(false)}
    var sentence by rememberSaveable(book.id){mutableStateOf("")}
    // Her reply whose promise this errand keeps, when the form opened from the line under it (ErrandPromise.kt).
    var promise by rememberSaveable(book.id){mutableStateOf("")}
    var promises by remember(book.id){mutableStateOf(false)}
    val on=app.allows(Module.ERRANDS)
    val access=app.webAccess(book.id)
    val webKey=vm.latest?.routes?.saved?.any{it.host==ModelHost.DEEPSEEK}==true
    val webReady=access.search && webKey
    val recordsReady=app.errandRecordsOn()
    val provider=vm.latest?.routes?.active?.host?.label ?:"your AI provider"
    fun begin(seed:ErrandDraft?){
        question=seed?.question.orEmpty();sentence=seed?.sentence.orEmpty();fromChat=seed!=null
        choice="";picked=0L;useWeb=webReady;useRecords=!webReady && recordsReady
        // A promise comes with the time she named.
        promise=seed?.turn.orEmpty()
        if(seed!=null && seed.due>System.currentTimeMillis()){choice="custom";picked=seed.due}
        form=true
    }
    fun leave(){
        form=false
        if(fromChat){fromChat=false;vm.page=Page.CHAT}
    }
    fun keep(){
        val text=question.trim()
        if(working || text.isEmpty())return
        val t=System.currentTimeMillis()
        val due=if(choice=="custom")picked else errandTimes(t).firstOrNull{it.first==choice}?.second
        if(due==null || due<=t){vm.problem="Choose a time from now on.";return}
        val web=useWeb && webReady
        val query=errandQuery(text)
        if(web && !WebIntent(false,query).valid()){vm.problem="For web search, keep the question short and public, without links or private details.";return}
        val e=Errand(ERRAND_ID+UUID.randomUUID(),book.id,0,"look",text,due,web=if(web)1 else 0,records=useRecords && recordsReady,query=if(web)query else "",reply=promise)
        working=true
        scope.launch{
            val (first,ok)=withContext(Dispatchers.IO){runCatching{
                store.none() to store.create(e).also{kept->if(kept && promise.isNotEmpty())app.errandPromiseKept(promise,e.id)}
            }.getOrNull()} ?:(false to false)
            working=false
            if(!ok){vm.problem="Couldn’t keep this errand. Check that errands are on for this profile and try again.";return@launch}
            if(first)ask()
            form=false
            if(fromChat){
                fromChat=false
                if(promise.isEmpty())ErrandSeed.kept=sentence
                promise=""
                vm.page=Page.CHAT
            }
        }
    }
    fun keepPromises(value:Boolean){
        if(working)return
        working=true
        scope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{app.keepErrandPromises(book.id,value)}.isSuccess}
            working=false
            if(!ok){vm.problem="Couldn’t save that. Try again.";return@launch}
            promises=value
        }
    }
    fun change(value:Boolean){
        if(working)return
        working=true
        scope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{store.enable(book.id,value)}.isSuccess}
            working=false
            if(!ok){vm.problem="Couldn’t save that. Try again.";return@launch}
            optIn=value
            if(value)ask()
        }
    }
    fun act(work:()->Boolean,problem:String){
        if(working)return
        working=true
        scope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{work()}.getOrDefault(false)}
            working=false
            if(!ok)vm.problem=problem
        }
    }
    LaunchedEffect(ErrandSeed.pending,book.id){
        val seed=ErrandSeed.pending ?:return@LaunchedEffect
        ErrandSeed.pending=null
        if(seed.book==book.id && on)begin(seed)
    }
    LaunchedEffect(book.id,revision){
        val loaded=withContext(Dispatchers.IO){runCatching{Triple(store.list(book.id),store.enabled(book.id),app.errandPromisesKept(book.id))}.getOrNull()}
        failed=loaded==null
        if(loaded!=null){errands=loaded.first;optIn=loaded.second;promises=loaded.third}
    }
    LaunchedEffect(on){
        if(on)withContext(Dispatchers.IO){runCatching{store.recover()}}
        while(true){now=System.currentTimeMillis();delay(60_000L-now%60_000L)}
    }
    BackHandler(form && on){leave()}
    if(!on){
        Column(Modifier.fillMaxSize()){
            Header("Errands",vm::closePage)
            Column(Modifier.padding(edge)){
                Minor("Errands are off in Circuit breakers. Nothing runs. Saved errands stay on this phone.")
                TextButton(onClick={vm.page=Page.CONTROLS}){Text("Circuit breakers")}
            }
        }
    }else if(form){
        val web=useWeb && webReady
        val records=useRecords && recordsReady
        Column(Modifier.fillMaxSize()){
            Header("New errand",::leave)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(edge)){
                OutlinedTextField(question,{if(it.length<=ERRAND_QUESTION)question=it},Modifier.fillMaxWidth().testTag("errand-question"),
                    label={Text("What to look into")},placeholder={Text("Whether the night train still runs on Sundays")},minLines=2,maxLines=5,
                    shape=fieldShape,colors=lineColors())
                Spacer(Modifier.height(18.dp))
                Label("When")
                FlowRow(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    for((label,_) in errandTimes(now))ErrandChip(label,choice==label){choice=label}
                    ErrandChip(if(choice=="custom")errandWhen(picked,now) else "Pick a date and time",choice=="custom"){
                        pickMoment(context,if(picked>now)picked else now+3_600_000L){picked=it;choice="custom"}
                    }
                }
                Spacer(Modifier.height(12.dp))
                Label("Sources")
                FlowRow(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    ErrandChip("Web",web,webReady){useWeb=!useWeb}
                    ErrandChip("My records",records,recordsReady){useRecords=!useRecords}
                }
                if(!webReady){
                    Minor(when{
                        !app.allows(Module.SEARCH)->"Web search is off in Circuit breakers."
                        !access.search->"Web needs Search the web, turned on in Web access for this profile."
                        else->"Web needs a direct DeepSeek key, saved in Web access."
                    },color=Clay)
                    if(app.allows(Module.SEARCH))TextButton(onClick={vm.webSettings=true}){Text("Web access")}
                }
                if(!recordsReady)Minor("My records is off in Circuit breakers.",color=Clay)
                Spacer(Modifier.height(10.dp))
                val parts=buildList{
                    if(web)add("DeepSeek receives “"+errandQuery(question).ifBlank{"your question"}+"”"+
                        (if(access.fetch)" and reads the top two results." else "."))
                    if(records)add("Your saved records are searched on this phone, and up to "+(if(web)2 else ERRAND_SOURCES)+" matching excerpts go along.")
                }
                Minor("When it runs: "+parts.joinToString(" ").ifBlank{"choose at least one source."}+
                    " Then one request to $provider writes a short letter with numbered sources. Each service may charge you. "+
                    "If nothing relevant turns up, no letter is written. On Android 12 and later it starts on time; battery saver or a restart can still delay it.")
                if(!optIn)Minor("Turn on errands for this profile first.",Modifier.padding(top=8.dp),Clay)
            }
            Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
                MainButton("Keep this errand",question.isNotBlank() && choice.isNotEmpty() && (web || records) && optIn && !working,false){keep()}
            }
        }
        if(vm.webSettings)WebPanel(vm){vm.webSettings=false}
    }else{
        Column(Modifier.fillMaxSize()){
            Header("Errands",vm::closePage){Action(Icons.Outlined.Add,"New errand",!working && optIn){begin(null)}}
            val all=errands
            if(all==null){
                if(failed)Minor("Couldn’t read the errands on this phone. Reopen the page to try again.",Modifier.padding(edge),Clay)
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }else{
                val planned=remember(all){all.filter{it.open}.sortedBy{it.next}}
                val done=remember(all){all.filter{!it.open}.sortedByDescending{it.finished}}
                LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=edge,vertical=17.dp)){
                    item{
                        Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(horizontal=17.dp,vertical=4.dp)){
                            ChoiceRow("Let $name run errands for this profile",
                                "Off until you turn it on. At the time you choose, $name looks into a question with the sources you pick and writes back with numbered sources. "+
                                "Each errand can cost money with DeepSeek and your AI provider.",optIn,!working){change(it)}
                            HorizontalDivider(color=Rule)
                            ChoiceRow("Keep $name’s promises without asking",
                                "Off until you turn it on. When $name promises in a reply to look into something, it becomes an errand at the time named, "+
                                "without a tap. The line under the reply keeps Cancel.",promises,!working && optIn){keepPromises(it)}
                        }
                        Spacer(Modifier.height(25.dp))
                        Label("Planned")
                        Spacer(Modifier.height(6.dp))
                    }
                    if(planned.isEmpty())item{
                        Text("Nothing planned",color=Ink,fontFamily=Serif,fontSize=22.sp,modifier=Modifier.padding(top=12.dp,bottom=6.dp))
                        Minor("Ask $name to look into a question later, such as “Could you find out whether the night train still runs on Sundays?” "+
                            "Under a reply with sources, Check again looks for changes.")
                    }
                    items(planned,key={it.id}){e->
                        Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                            Icon(if(e.check)Icons.Outlined.Update else Icons.Outlined.TravelExplore,null,Modifier.padding(end=14.dp).size(21.dp),tint=Leaf)
                            Column(Modifier.weight(1f)){
                                Text(e.question.errandShown(),color=Ink,fontSize=16.sp,lineHeight=22.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
                                Minor((if(e.check)"Check again" else "Look into it")+" · "+errandWhen(e.due,now)+" · "+errandSourcesLabel(e))
                                val status=when{
                                    e.state=="running"->"Looking into it now…"
                                    e.state=="ready"->e.why.ifBlank{"Written. It arrives when the exchange in progress is finished."}
                                    !optIn->"Paused · errands are off for this profile"
                                    e.why.isNotBlank()->e.why+(if(e.wait>now)" · next try "+errandWhen(e.wait,now) else "")
                                    else->null
                                }
                                if(status!=null)Minor(status,color=if(e.state=="planned")Clay else Leaf)
                            }
                            TextButton(enabled=!working,onClick={act({store.cancel(e)},"This errand has already finished.")}){Text("Cancel")}
                        }
                        HorizontalDivider(color=Rule)
                    }
                    if(done.isNotEmpty())item{
                        Spacer(Modifier.height(25.dp))
                        Label("Done")
                        Spacer(Modifier.height(6.dp))
                    }
                    items(done,key={it.id}){e->
                        Row(Modifier.fillMaxWidth().clickable(enabled=e.state=="done"){vm.page=Page.CHAT}.padding(vertical=11.dp),
                            verticalAlignment=Alignment.CenterVertically){
                            Icon(when(e.state){"done"->Icons.Outlined.MarkEmailRead;"unchanged"->Icons.Outlined.CheckCircleOutline
                                "failed"->Icons.Outlined.ErrorOutline;else->Icons.Outlined.Block},null,Modifier.padding(end=14.dp).size(21.dp),
                                tint=when(e.state){"failed"->Clay;"cancelled"->Muted;else->Leaf})
                            Column(Modifier.weight(1f)){
                                Text(e.question.errandShown(),color=if(e.state=="cancelled")Muted else Ink,fontSize=15.sp,lineHeight=21.sp,
                                    maxLines=3,overflow=TextOverflow.Ellipsis)
                                val day=errandDay(e.finished,now)
                                when(e.state){
                                    "done"->Minor("Letter sent · "+day,color=Leaf)
                                    "unchanged"->Minor("No change · "+day)
                                    "failed"->Minor("Couldn’t finish · "+e.why,color=Clay)
                                    else->Minor("Cancelled · "+day)
                                }
                            }
                            if(e.state=="failed")TextButton(enabled=!working && optIn,onClick={
                                act({store.retry(e)},"Turn on errands for this profile, then retry.")
                            }){Text("Retry")}
                        }
                        HorizontalDivider(color=Rule)
                    }
                    item{
                        Spacer(Modifier.height(26.dp))
                        Minor("Errands stay on this phone, and each one is also written to the tape. On Android 12 and later they start on time; battery saver or a restart can still delay them. "+
                            "Quiet hours or the day’s budget can move one, and the reason shows here. A letter waits for an exchange in progress to finish.")
                    }
                }
                Box(Modifier.padding(horizontal=edge,vertical=12.dp)){MainButton("New errand",!working && optIn,false){begin(null)}}
            }
        }
    }
}
