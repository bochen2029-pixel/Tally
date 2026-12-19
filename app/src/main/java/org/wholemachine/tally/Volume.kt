package org.wholemachine.tally

import android.app.Activity
import android.app.Application
import android.app.DatePickerDialog
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.time.LocalDate
import java.util.Locale

sealed interface VolumeState {
    data object Idle:VolumeState
    data class Working(val pages:Int,val writing:Boolean=false):VolumeState
    data class Done(val book:LetterBook,val options:VolumeOptions,val volume:BoundVolume):VolumeState
    data class Failed(val message:String):VolumeState
}

// Lives with the activity, so turning the phone keeps the work. Leaving the page stops it.
class VolumeModel(application:Application):AndroidViewModel(application) {
    val state=MutableStateFlow<VolumeState>(VolumeState.Idle)
    private var job:Job?=null
    private var ticket=0
    private fun post(mine:Int,next:VolumeState):Boolean=synchronized(this){
        if(mine==ticket)state.value=next
        mine==ticket
    }
    fun make(book:LetterBook,options:VolumeOptions){
        val previous=job
        val mine=synchronized(this){
            if(previous?.isActive==true)return
            state.value=VolumeState.Working(0)
            ++ticket
        }
        job=viewModelScope.launch(Dispatchers.Default){
            // A stopped book may still be writing its file. One book at a time.
            previous?.join()
            val work=coroutineContext
            var pages=0
            try{
                val made=bindVolume(getApplication(),book,options,onWrite={post(mine,VolumeState.Working(pages,true))}){n->
                    work.ensureActive()
                    pages=n
                    post(mine,VolumeState.Working(n))
                }
                if(!post(mine,VolumeState.Done(book,options,made)))made.file.delete()
            }catch(e:CancellationException){throw e}
            catch(_:OutOfMemoryError){post(mine,VolumeState.Failed("This book is too large to make in one piece. Choose a shorter range or leave out photos."))}
            catch(_:Exception){post(mine,VolumeState.Failed("Couldn’t make the book. Check free storage and try again."))}
        }
    }
    fun stop()=synchronized(this){
        ticket++
        job?.cancel()
        state.value=VolumeState.Idle
    }
    override fun onCleared(){
        File(getApplication<Application>().cacheDir,"volume").listFiles()?.forEach{it.delete()}
    }
}

// The front of the book, per profile, in the local key/values, so it travels in Keep a copy: her kept foreword, one a
// request wrote that the owner hasn't kept or left out yet (it was paid for, so it waits), and the owner's dedication.
private const val FOREWORD_KEPT="volume/foreword/"
private const val FOREWORD_WRITTEN="volume/written/"
private const val DEDICATION_KEPT="volume/dedication/"
class VolumeFront(val book:String,val kept:VolumeForeword?,val written:VolumeForeword?,val dedication:String)
fun Tape.volumeFront(book:String)=VolumeFront(book,volumeForeword(setting(FOREWORD_KEPT+book)),volumeForeword(setting(FOREWORD_WRITTEN+book)),
    volumeDedication(setting(DEDICATION_KEPT+book).orEmpty()))

// The foreword's one paid request. It lives with the process, not the page, so leaving the page or turning the phone
// never drops a foreword that was paid for: it waits as written until the owner keeps it or leaves it out. One request at
// a time, and every write to the key/values goes through one thread, in order.
object VolumeDesk{
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val io=Dispatchers.IO.limitedParallelism(1)
    private val lock=Any()
    private var transport:Transport?=null
    var running by mutableStateOf<String?>(null)
        private set
    // The last request or save that didn't finish (profile to what to say), and the profile whose foreword just came.
    var failed by mutableStateOf<Pair<String,String>?>(null)
        private set
    var arrived by mutableStateOf<String?>(null)
    // Moves whenever a foreword is written, kept or left out, so the page reads them again.
    var changes by mutableIntStateOf(0)
        private set
    private fun changed()=synchronized(lock){changes++}

    // facts and going are exactly what the review listed. An exchange excluded in Memory since then is dropped.
    fun ask(app:TallyApp,book:String,route:ModelRoute,ask:VolumeAsk,going:List<VolumeExcerpt>):Boolean{
        val api=Transport(app.client)
        synchronized(lock){
            if(running!=null)return false
            running=book
            transport=api
            if(failed?.first==book)failed=null
        }
        scope.launch{
            try{
                // A profile of another time: its era's writer writes it (Era.kt).
                val era=app.era(book)
                val account=app.connection(book) ?:throw RequestIssue(era?.missing ?:"No AI provider key is saved, so nothing was sent. Add one in Settings first.")
                if((era?.route ?:account.route)!=route)throw RequestIssue("Your AI provider changed after you read what would be sent, so nothing was sent. Ask again.")
                val fresh=app.tape.load(book)
                val open=fresh.visibleHistory().mapTo(hashSetOf()){it.id}
                val text=volumeForewordText(api.receive(volumeForewordFrame(fresh.prompt,ask.facts,going.filter{it.id in open}).copy(era=era),account){})
                if(text.isBlank())throw RequestIssue("The answer came back empty. Nothing was kept.")
                val written=VolumeForeword(text,System.currentTimeMillis(),route.host.label+" · "+route.model,ask.letters,ask.first,ask.last)
                withContext(io){app.tape.configure(FOREWORD_WRITTEN+book,written.packed())}
                arrived=book
            }catch(e:Exception){
                failed=book to when{
                    api.stopped -> "Stopped. A request that was already sent may still be billed. Nothing was kept."
                    e is RequestIssue -> e.human.removeSuffix(" Your message is saved.").removeSuffix(" Your message is still here.")
                    e is java.net.SocketTimeoutException -> "The connection timed out. Nothing was kept."
                    e is java.io.IOException -> "Couldn’t reach your AI provider. Nothing was kept."
                    else -> "The request didn’t finish. Nothing was kept."
                }
            }finally{
                synchronized(lock){if(running==book){running=null;transport=null}}
                changed()
            }
        }
        return true
    }
    fun stop(){synchronized(lock){transport}?.stop()}

    // The text as the owner left it. A written foreword that is kept stops waiting.
    fun keep(app:TallyApp,book:String,f:VolumeForeword,written:Boolean)=save(book){
        app.tape.configure(FOREWORD_KEPT+book,f.packed())
        if(written)app.tape.configure(FOREWORD_WRITTEN+book,"")
    }
    fun leave(app:TallyApp,book:String,written:Boolean)=save(book){app.tape.configure((if(written)FOREWORD_WRITTEN else FOREWORD_KEPT)+book,"")}
    private fun save(book:String,write:()->Unit){
        scope.launch(io){
            if(runCatching{write()}.isFailure)failed=book to "Couldn’t save the foreword on this phone. Check free storage and try again."
            else synchronized(lock){if(failed?.first==book && running!=book)failed=null}
            changed()
        }
    }
    fun dedicate(app:TallyApp,book:String,line:String){
        scope.launch(io){runCatching{app.tape.configure(DEDICATION_KEPT+book,volumeDedication(line))}}
    }
}

private fun Context.volumeActivity():Activity?=when(this){
    is Activity->this
    is ContextWrapper->baseContext?.volumeActivity()
    else->null
}

@Composable private fun VolumeChip(label:String,selected:Boolean,onClick:()->Unit)=
    FilterChip(selected,onClick,label={Text(label,fontSize=13.sp)},
        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))

// Lane: the bound volume. A typeset book of a correspondence, made on the phone.
@Composable fun BookPage(vm:HomeModel){
    val book=vm.book ?:return
    val volume:VolumeModel=viewModel()
    val state by volume.state.collectAsState()
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    DisposableEffect(volume){
        onDispose{if(context.volumeActivity()?.isChangingConfigurations!=true)volume.stop()}
    }
    var range by rememberSaveable(book.id){mutableStateOf(VolumeRange.ALL)}
    var sinceDay by rememberSaveable(book.id){mutableLongStateOf(LocalDate.now().withDayOfMonth(1).toEpochDay())}
    var paper by rememberSaveable{mutableStateOf(if(Locale.getDefault().country in setOf("US","CA"))VolumePaper.HALF_LETTER else VolumePaper.A5)}
    var photos by rememberSaveable(book.id){mutableStateOf(true)}
    var excluded by rememberSaveable(book.id){mutableStateOf(false)}
    var chaptered by rememberSaveable(book.id){mutableStateOf(true)}
    val chapters=rememberBookChapters(vm,book)
    val photoOn=vm.app.allows(Module.PHOTO)
    val options=VolumeOptions(range,sinceDay,paper,photos && photoOn,excluded,if(chaptered)chapters else emptyList())
    // The front of the book: her foreword prints while the option is on and one is kept (the option starts on when one
    // is), and the owner's dedication when it has words.
    val front by produceState<VolumeFront?>(null,book.id,VolumeDesk.changes){
        value=withContext(Dispatchers.IO){runCatching{vm.app.tape.volumeFront(book.id)}.getOrNull()}
    }
    val shown=front?.takeIf{it.book==book.id}
    var forewordChoice by rememberSaveable(book.id){mutableStateOf<Boolean?>(null)}
    var dedication by rememberSaveable(book.id){mutableStateOf<String?>(null)}
    LaunchedEffect(shown){if(dedication==null)shown?.let{dedication=it.dedication}}
    val forewordOn=forewordChoice ?: (shown?.kept!=null)
    var plated by rememberSaveable(book.id){mutableStateOf(true)}
    val bound=options.copy(foreword=shown?.kept?.takeIf{forewordOn},dedication=dedication.orEmpty(),plates=plated)
    fun saved(uri:Uri,ok:Boolean,what:String){
        if(!ok)scope.launch(Dispatchers.IO){runCatching{DocumentsContract.deleteDocument(context.contentResolver,uri)}}
        if(ok)(volume.state.value as? VolumeState.Done)?.let{d->scope.launch(Dispatchers.IO){runCatching{vm.app.volumeMade(d)}}}
        vm.info=if(ok)"$what saved." else "Couldn’t save the file. Make the book again, then save."
    }
    val savePdf=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")){uri->
        if(uri==null)return@rememberLauncherForActivityResult
        val done=volume.state.value as? VolumeState.Done
        scope.launch{
            val ok=done!=null && withContext(Dispatchers.IO){runCatching{
                requireNotNull(context.contentResolver.openOutputStream(uri)).use{out->
                    done.volume.file.inputStream().use{it.copyTo(out)}
                }
            }.isSuccess}
            saved(uri,ok,"Book")
        }
    }
    val saveText=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")){uri->
        if(uri==null)return@rememberLauncherForActivityResult
        val done=volume.state.value as? VolumeState.Done
        scope.launch{
            val ok=done!=null && withContext(Dispatchers.IO){runCatching{
                requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use{
                    writeVolumeMarkdown(done.book,done.options,volumeVersion(context),done.volume.made,it)
                }
            }.isSuccess}
            saved(uri,ok,"Text")
        }
    }
    val bindable=remember(book){book.letters.any{it.answer!=null && !it.abandoned}}
    Column(Modifier.fillMaxSize()){
        Header("Bound volume",vm::closePage)
        if(!bindable){
            VolumeEmpty(vm,book)
            return@Column
        }
        when(val s=state){
            is VolumeState.Working -> VolumeProgress(vm,s,volume::stop)
            is VolumeState.Done -> {
                val name=volumeFileName(s.book.displayName,s.volume.made)
                VolumeReady(s,{savePdf.launch("$name.pdf")},{saveText.launch("$name.md")},volume::stop)
            }
            else -> {
                val now=remember(book){System.currentTimeMillis()}
                val inRange=remember(book,range,sinceDay){book.volumeLetters(options.copy(excluded=true),now)}
                val hidden=remember(inRange){inRange.count{book.memory.marks[it.id]==Marking.EXCLUDE}}
                val chosen=remember(inRange,excluded){if(excluded)inRange else inRange.filter{book.memory.marks[it.id]!=Marking.EXCLUDE}}
                val pictured=remember(chosen){chosen.count{!it.outgoing && it.photo!=null}}
                val summary=remember(chosen){
                    if(chosen.isEmpty())"No letters in this range." else volumeLettersLabel(volumeCount(chosen))+" · "+volumeSpan(chosen)
                }
                fun pick(){
                    val d=LocalDate.ofEpochDay(sinceDay)
                    DatePickerDialog(context,{_,y,m,day->range=VolumeRange.SINCE;sinceDay=LocalDate.of(y,m+1,day).toEpochDay()},
                        d.year,d.monthValue-1,d.dayOfMonth).apply{datePicker.maxDate=System.currentTimeMillis()}.show()
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=18.dp)){
                    Label("Book · "+book.displayName)
                    Spacer(Modifier.height(7.dp))
                    Text("Set in type",fontFamily=Serif,color=Ink,fontSize=26.sp)
                    Spacer(Modifier.height(6.dp))
                    Minor("A printable PDF of this correspondence, with a title page, a heading for each day and numbered pages. It is made on this phone. Nothing is sent anywhere.")
                    Spacer(Modifier.height(20.dp))
                    Label("Letters")
                    FlowRow(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        VolumeRange.entries.forEach{r->
                            VolumeChip(r.title,range==r){
                                range=r
                                if(r==VolumeRange.SINCE)pick()
                            }
                        }
                    }
                    if(range==VolumeRange.SINCE)
                        Options("From",LocalDate.ofEpochDay(sinceDay).format(volumeDay),Icons.Outlined.CalendarToday){pick()}
                    Minor(summary,color=if(chosen.isEmpty())Clay else Muted)
                    Spacer(Modifier.height(20.dp))
                    Label("Page")
                    FlowRow(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        VolumePaper.entries.forEach{p->VolumeChip(p.title,paper==p){paper=p}}
                    }
                    Minor(VolumePaper.entries.joinToString(" "){it.title+" is "+it.measure+"."}+" Pages stay white for printing.")
                    Spacer(Modifier.height(8.dp))
                    ChoiceRow("Photos",when{
                        !photoOn -> "Photo input is off in Circuit breakers."
                        pictured==0 -> "No photos in this range."
                        pictured>VOLUME_SHARP_PHOTOS -> "$pictured photos. With this many, each prints at a lower resolution so the book fits in memory."
                        pictured==1 -> "1 photo, printed at the width of the letter."
                        else -> "$pictured photos, printed at the width of the letter."
                    },photos && photoOn && pictured>0,photoOn && pictured>0){photos=it}
                    // Pictures other features add among the letters (Feature.plates), such as a finished Go game.
                    val plates by produceState(emptyList<VolumePlate>(),book,chosen){
                        value=withContext(Dispatchers.IO){runCatching{vm.app.volumePlates(book,chosen)}.getOrDefault(emptyList())}
                    }
                    if(plates.isNotEmpty())ChoiceRow("Plates",if(plates.size==1)"A picture after the letter that followed it: "+plates[0].caption+"."
                        else plates.size.toString()+" pictures, each after the letter that followed it. The first: "+plates[0].caption+".",plated){plated=it}
                    ChoiceRow("Excluded letters",when{
                        hidden==0 -> "No letters in this range are marked Exclude in Memory."
                        hidden==1 -> "1 exchange is marked Exclude in Memory. It stays out of the book unless you include it."
                        else -> "$hidden exchanges are marked Exclude in Memory. They stay out of the book unless you include them."
                    },excluded,hidden>0 || excluded){excluded=it}
                    BookChapters(book,chapters,chosen,chaptered){chaptered=it}
                    VolumeFrontOptions(vm,book,shown,chosen,options,forewordOn,{forewordChoice=it},dedication){
                        dedication=it
                        VolumeDesk.dedicate(vm.app,book.id,it)
                    }
                    (s as? VolumeState.Failed)?.let{Minor(it.message,Modifier.padding(top=10.dp),Clay)}
                    Spacer(Modifier.height(12.dp))
                }
                HorizontalDivider(color=Rule)
                Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
                    MainButton("Make the book",chosen.isNotEmpty(),false){volume.make(book,bound)}
                }
            }
        }
    }
}

@Composable private fun ColumnScope.VolumeEmpty(vm:HomeModel,book:LetterBook){
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=24.dp),
        horizontalAlignment=Alignment.CenterHorizontally){
        if(vm.app.allows(Module.SKY))Landscape(Modifier.widthIn(max=430.dp).fillMaxWidth().height(136.dp),
            localDate(System.currentTimeMillis()).let{it.hour+it.minute/60f})
        Spacer(Modifier.height(24.dp))
        Text("Nothing to bind yet",fontFamily=Serif,fontSize=26.sp,color=Ink)
        Spacer(Modifier.height(8.dp))
        Text("Once "+book.displayName+" has answered a letter, this page can set the correspondence in type: a PDF to print or keep, made on this phone. Unanswered and set-aside letters stay out.",
            textAlign=TextAlign.Center,fontSize=14.sp,lineHeight=21.sp,color=Muted)
    }
    HorizontalDivider(color=Rule)
    Box(Modifier.padding(horizontal=edge,vertical=12.dp)){MainButton("Back to chat",true,false,vm::closePage)}
}

@Composable private fun ColumnScope.VolumeProgress(vm:HomeModel,s:VolumeState.Working,stop:()->Unit){
    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal=edge),horizontalAlignment=Alignment.CenterHorizontally,
        verticalArrangement=Arrangement.Center){
        Mark(Modifier.size(46.dp),motion=if(vm.app.allows(Module.MOTION))Motion.WRITING else Motion.STILL)
        Spacer(Modifier.height(22.dp))
        Text(if(s.writing)"Binding the pages…" else "Setting type…",fontFamily=Serif,fontSize=24.sp,color=Ink)
        Spacer(Modifier.height(6.dp))
        Minor(if(s.pages==0)"Starting with the title page" else volumePagesLabel(s.pages)+" so far")
        Spacer(Modifier.height(18.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth(.6f),color=Leaf,trackColor=Tint)
        Spacer(Modifier.height(18.dp))
        Text("Everything happens on this phone. Leaving this page stops the work.",textAlign=TextAlign.Center,
            fontSize=13.sp,lineHeight=19.sp,color=Muted)
    }
    HorizontalDivider(color=Rule)
    Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
        OutlinedButton(onClick=stop,modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),shape=fieldShape){Text("Stop")}
    }
}

@Composable private fun ColumnScope.VolumeReady(s:VolumeState.Done,savePdf:()->Unit,saveText:()->Unit,again:()->Unit){
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=18.dp)){
        VolumeSpread(s.volume.file,s.options.paper)
        Spacer(Modifier.height(20.dp))
        Text(volumeLettersLabel(s.volume.letters)+" · "+volumePagesLabel(s.volume.pages),fontFamily=Serif,fontSize=22.sp,color=Ink)
        Minor(s.options.paper.title+" · "+s.options.paper.measure,Modifier.padding(top=4.dp))
        Spacer(Modifier.height(10.dp))
        Minor("The book waits in Tally’s temporary files on this phone. Save a copy to keep or print it. Save as text writes the same letters as Markdown.")
    }
    HorizontalDivider(color=Rule)
    Column(Modifier.padding(horizontal=edge,vertical=12.dp)){
        MainButton("Save PDF",true,false,savePdf)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=saveText){Text("Save as text")}
            Spacer(Modifier.weight(1f))
            TextButton(onClick=again){Text("Change options")}
        }
    }
}

// The first two pages side by side, rendered from the finished file.
@Composable private fun VolumeSpread(file:File,paper:VolumePaper){
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val gap=14.dp
        val each=(maxWidth-gap)/2
        val px=with(LocalDensity.current){each.roundToPx()}.coerceIn(80,1200)
        val pages by produceState(emptyList<ImageBitmap>(),file,px){
            value=withContext(Dispatchers.IO){
                runCatching{volumePreview(file,2,px).map{it.asImageBitmap()}}.getOrDefault(emptyList())
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(gap)){
            for(i in 0..1){
                Box(Modifier.width(each).aspectRatio(paper.width/paper.height.toFloat())
                    .shadow(2.dp,RoundedCornerShape(3.dp)).background(Color.White,RoundedCornerShape(3.dp))){
                    pages.getOrNull(i)?.let{Image(it,"Page "+(i+1)+" preview",Modifier.fillMaxSize())}
                }
            }
        }
    }
}

// The front of the book among the options: her foreword, asked for only on a tap, read and kept, and the owner's
// dedication. on: the foreword prints in the book made next; turn changes it for this visit.
@Composable private fun VolumeFrontOptions(vm:HomeModel,book:LetterBook,front:VolumeFront?,chosen:List<Exchange>,options:VolumeOptions,
                                           on:Boolean,turn:(Boolean)->Unit,dedication:String?,dedicate:(String)->Unit){
    val app=vm.app
    val name=book.displayName
    val kept=front?.kept
    val written=front?.written
    var editing by rememberSaveable(book.id){mutableStateOf("")}
    var reviewing by rememberSaveable(book.id){mutableStateOf(false)}
    var unticked by rememberSaveable(book.id){mutableStateOf("")}
    // A foreword that came while the page was open, or before it was opened again, opens to be read.
    val arrived=VolumeDesk.arrived
    LaunchedEffect(arrived,book.id){
        if(arrived==book.id){
            VolumeDesk.arrived=null
            turn(true)
            editing="written"
        }
    }
    // A profile of another time asks its era's writer, and its facts go without our dates (Era.kt).
    val era=remember(book.id){app.era(book.id)}
    val route=era?.route ?:vm.latest?.routes?.active
    val running=VolumeDesk.running
    val blocked=when{
        app.switches.plain -> "Text only is on, so nothing is asked from here. Switch features back on in Circuit breakers."
        vm.latest?.keySet!=true || route==null -> "Add an AI provider key in Settings to ask."
        running!=null && running!=book.id -> "A foreword for another correspondence is being written. Ask when it is done."
        else -> null
    }
    val canAsk=blocked==null && running==null && chosen.isNotEmpty()
    val wrote=kept?.day()?.takeIf{it.isNotEmpty()}?.let{"$name wrote it on $it"} ?:"$name wrote it"
    val same=remember(kept,chosen){kept?.writtenFor(chosen)==true}
    ChoiceRow("A foreword from $name",when{
        kept==null -> "A page from $name at the front of the book. Asking is one paid request to your AI provider, and you read and edit "+
            "the text before it goes in."
        same -> "$wrote. It prints after the title page, signed."
        else -> "$wrote for the book of "+volumeBookLabel(kept.letters,kept.first,kept.last)+". It prints in this book too."
    },on){turn(it)}
    if(on){
        when{
            running==book.id -> Row(verticalAlignment=Alignment.CenterVertically){
                Box(Modifier.weight(1f)){ReplyActivity("$name is writing the foreword","foreword/"+book.id)}
                TextButton(onClick={VolumeDesk.stop()}){Text("Stop")}
            }
            written!=null -> Row(verticalAlignment=Alignment.CenterVertically){
                Minor("$name wrote a foreword. Read it, then keep it or leave it out.",Modifier.weight(1f),Leaf)
                TextButton(onClick={editing="written"}){Text("Read it")}
            }
            kept!=null -> {
                Text(kept.text,Modifier.fillMaxWidth().clickable{editing="kept"}.padding(vertical=4.dp),fontFamily=Serif,fontSize=15.sp,
                    lineHeight=21.sp,color=Ink,maxLines=4,overflow=TextOverflow.Ellipsis)
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={editing="kept"}){Text("Read and edit")}
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick={unticked="";reviewing=true},enabled=canAsk){Text("Ask again")}
                }
            }
            else -> OutlinedButton(onClick={unticked="";reviewing=true},enabled=canAsk,
                modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),shape=fieldShape){Text("Ask $name")}
        }
        VolumeDesk.failed?.takeIf{it.first==book.id && running!=book.id}?.let{Minor(it.second,Modifier.padding(top=6.dp),Clay)}
        if(blocked!=null && running!=book.id && written==null)Minor(blocked,Modifier.padding(top=6.dp),Clay)
    }
    if(dedication!=null){
        OutlinedTextField(dedication,{dedicate(it.replace('\n',' ').take(VOLUME_DEDICATION))},Modifier.fillMaxWidth().padding(top=12.dp).testTag("volume-dedication"),
            singleLine=true,shape=fieldShape,colors=lineColors(),label={Text("Dedication")},placeholder={Text("For …")})
        Minor("Optional. One line from you, on a page of its own after the title page.",Modifier.padding(top=6.dp))
    }
    if(reviewing && route!=null){
        val ask by produceState<VolumeAsk?>(null,book,options){
            value=withContext(Dispatchers.Default){runCatching{book.volumeAsk(options,dated=era==null)}.getOrNull()}
        }
        val off=remember(unticked){unticked.split('\n').filter{it.isNotEmpty()}.toSet()}
        ForewordReview(name,route,ask,off,{key,tick->unticked=(if(tick)off-key else off+key).joinToString("\n")},{reviewing=false}){a,going->
            reviewing=false
            if(!VolumeDesk.ask(app,book.id,route,a,going))vm.info="A foreword is already being written."
        }
    }
    val reading=when(editing){"written"->written;"kept"->kept;else->null}
    if(reading!=null){
        val fresh=editing=="written"
        ForewordEditor(name,reading,fresh,canAsk,{editing=""},{text->
            VolumeDesk.keep(app,book.id,reading.copy(text=text),fresh)
            turn(true)
            editing=""
        },{editing="";unticked="";reviewing=true}){
            VolumeDesk.leave(app,book.id,fresh)
            if(!fresh || kept==null)turn(false)
            editing=""
        }
    }
}

// Exactly what goes, before it goes: the provider, the instruction word for word, the book's facts as they are sent and
// every opening, each of which can be unticked.
@Composable private fun ForewordReview(name:String,route:ModelRoute,ask:VolumeAsk?,off:Set<String>,toggle:(String,Boolean)->Unit,
                                       close:()->Unit,send:(VolumeAsk,List<VolumeExcerpt>)->Unit){
    val host=runCatching{route.base().host}.getOrDefault("")
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()){
            Header("Ask $name for a foreword",close)
            if(ask==null){
                LinearProgressIndicator(Modifier.fillMaxWidth(),color=Leaf,trackColor=Tint)
                return@Column
            }
            val going=ask.excerpts.filter{it.key !in off}
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
                Label("One paid request")
                Spacer(Modifier.height(7.dp))
                Text(route.host.label+" · "+route.model+" at "+host+" receives this profile’s prompt, the instruction below and the facts and "+
                    "openings listed here. Nothing else goes: no other letters, no memory and not the book. Your provider may charge for it.",
                    color=Ink,fontSize=15.sp,lineHeight=22.sp)
                Spacer(Modifier.height(18.dp))
                Label("The instruction")
                Minor(volumeForewordInstruction(going.isNotEmpty()),Modifier.padding(top=5.dp))
                Spacer(Modifier.height(18.dp))
                Label("The book’s facts")
                Minor("Sent as written here. “The writer” is you and “you” is $name.",Modifier.padding(top=5.dp,bottom=3.dp))
                for(line in ask.facts)Text(line,Modifier.padding(top=5.dp),color=Ink,fontSize=14.sp,lineHeight=20.sp)
                Spacer(Modifier.height(18.dp))
                Label(if(ask.excerpts.isEmpty())"Openings" else "Openings · "+going.size+" of "+ask.excerpts.size)
                Minor(if(ask.excerpts.isEmpty())"No letter openings go with these facts."
                    else "The first $VOLUME_EXCERPT characters of each letter. Untick any you’d rather keep on this phone. Exchanges you excluded in Memory are never offered.",
                    Modifier.padding(top=5.dp,bottom=3.dp))
                ask.excerpts.forEachIndexed{i,x->
                    val on=x.key !in off
                    Row(Modifier.fillMaxWidth().testTag("foreword-excerpt-$i").toggleable(on,role=Role.Checkbox,onValueChange={toggle(x.key,it)})
                        .padding(vertical=8.dp),verticalAlignment=Alignment.Top){
                        Checkbox(on,null)
                        Column(Modifier.weight(1f).padding(start=9.dp,top=2.dp)){
                            Minor(x.label)
                            Text(x.text,Modifier.padding(top=3.dp),fontFamily=Serif,fontSize=15.sp,lineHeight=21.sp,color=if(on)Ink else Muted)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Minor("The foreword comes back to this page for you to read and edit. Nothing goes into a book until you keep it.")
                Spacer(Modifier.height(8.dp))
            }
            HorizontalDivider(color=Rule)
            Column(Modifier.padding(horizontal=edge,vertical=12.dp)){
                MainButton("Ask now · one paid request",true,false){send(ask,going)}
                TextButton(onClick=close,modifier=Modifier.align(Alignment.CenterHorizontally)){Text("Cancel")}
            }
        }
    }
}

// The text to read and edit. fresh: just written by a request, not kept yet. Keeping it keeps the text as it reads here.
@Composable private fun ForewordEditor(name:String,f:VolumeForeword,fresh:Boolean,canAsk:Boolean,close:()->Unit,keep:(String)->Unit,
                                       again:()->Unit,leave:()->Unit){
    var text by rememberSaveable(f.at,fresh){mutableStateOf(f.text)}
    val day=f.day()
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()){
            Header("A foreword from $name",close)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
                Label(if(fresh)"Written, not kept yet" else "Kept")
                Minor("Written"+(if(day.isEmpty())"" else " on $day")+(if(f.model.isEmpty())"" else " by "+f.model)+
                    " for "+volumeBookLabel(f.letters,f.first,f.last)+".",Modifier.padding(top=5.dp))
                OutlinedTextField(text,{text=it.take(VOLUME_FOREWORD_MOST)},Modifier.fillMaxWidth().padding(top=12.dp).testTag("foreword-text"),
                    minLines=8,shape=fieldShape,colors=lineColors(),
                    textStyle=LocalTextStyle.current.copy(fontFamily=Serif,fontSize=17.sp,lineHeight=25.sp))
                val words=volumeWords(text)
                Minor((if(words==1)"1 word" else "$words words")+(if(words>VOLUME_FOREWORD_WORDS)", more than the $VOLUME_FOREWORD_WORDS asked for" else "")+
                    ". The book prints it as it reads here, after the title page, signed $name"+(if(day.isEmpty())"." else " and dated $day."),
                    Modifier.padding(top=6.dp))
                Spacer(Modifier.height(8.dp))
            }
            HorizontalDivider(color=Rule)
            Column(Modifier.padding(horizontal=edge,vertical=12.dp)){
                MainButton("Keep this foreword",text.isNotBlank(),false){keep(volumeText(text))}
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick=again,enabled=canAsk){Text("Ask again")}
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick=leave){Text("Leave it out")}
                }
            }
        }
    }
}
