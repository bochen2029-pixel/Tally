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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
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
                    ChoiceRow("Excluded letters",when{
                        hidden==0 -> "No letters in this range are marked Exclude in Memory."
                        hidden==1 -> "1 exchange is marked Exclude in Memory. It stays out of the book unless you include it."
                        else -> "$hidden exchanges are marked Exclude in Memory. They stay out of the book unless you include them."
                    },excluded,hidden>0 || excluded){excluded=it}
                    BookChapters(book,chapters,chosen,chaptered){chaptered=it}
                    (s as? VolumeState.Failed)?.let{Minor(it.message,Modifier.padding(top=10.dp),Clay)}
                    Spacer(Modifier.height(12.dp))
                }
                HorizontalDivider(color=Rule)
                Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
                    MainButton("Make the book",chosen.isNotEmpty(),false){volume.make(book,options)}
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
