package org.wholemachine.tally

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

// Lane: Keep a copy. Save everything to one file the owner chooses, restore it on this
// or another phone after a full check, and undo the last restore. CopyKeeper does the work.

// Runs first in TallyApp.onCreate, before anything opens the tape. Never throws.
fun applyPendingRestore(app:TallyApp){
    try{
        val started=System.currentTimeMillis()
        val keeper=CopyKeeper(app.copyPlaces())
        val outcome=try{keeper.applyPending()}catch(_:Throwable){"stuck"}
        Thread({
            runCatching{keeper.sweep()}
            if(outcome!=null && outcome!="stuck"){
                // Background work was cancelled before the restart. Schedule it again
                // from the data now in place.
                runCatching{
                    Wakes.install(app)
                    app.tape.agenda().filter{it.state=="open" && it.due!=null}.forEach{Wakes.schedule(app,it)}
                }
                runCatching{app.go.recover()}
                runCatching{PostStore(app).recover()}
                runCatching{
                    for(book in app.getSharedPreferences("browser-cleanup",Context.MODE_PRIVATE).all.keys)
                        app.browsers.pending(book)?.let{app.browsers.enqueue(it,true)}
                }
                // An E2B session whose closure wasn't confirmed, like a Kernel session: this phone's own.
                runCatching{
                    val desk=WorkshopSessions(app)
                    for(book in app.getSharedPreferences("workshop-cleanup",Context.MODE_PRIVATE).all.keys)
                        desk.pending(book)?.let{desk.enqueue(it,true)}
                }
                // A reply that was waiting to come back lost its work with the restart and doesn't return
                // by itself. It pauses, so its letter says so and Answer now still works.
                runCatching{
                    for(e in app.tape.library())runCatching{
                        app.tape.load(e.id).cancelledReturn(started)?.let{turn->
                            if(app.tape.pauseReturn(e.id,turn))Unattended.forget(app,"post/$turn")
                        }
                    }
                }
                runCatching{app.changed()}
            }
        },"TallyCopy").apply{isDaemon=true}.start()
        val message=when(outcome){
            "restored"->"Restored from your copy."
            "undone"->"The restore was undone."
            "returned"->"Back to the restored copy."
            "failed"->"Couldn’t apply the restore. Nothing was changed."
            "stuck"->"The restore didn’t finish. Tally will try again the next time it opens."
            else->null
        }
        if(message!=null)Handler(Looper.getMainLooper()).postDelayed({
            runCatching{Toast.makeText(app,message,Toast.LENGTH_LONG).show()}
        },1200)
    }catch(_:Throwable){}
}

// The letter whose return the restart cancelled: still waiting on a live pause from before this process began.
fun LetterBook.cancelledReturn(since:Long):String?=resting?.takeIf{e->e.pause?.let{it.live && it.at<since}==true}?.id

// The Settings row: when this phone last saved a verified copy.
@Composable fun lastCopyNote(app:TallyApp):String{
    val at=remember{runCatching{app.tape.setting("backupAt")?.toLongOrNull()}.getOrNull()}
    if(at==null)return "No copy yet"
    val date=localDate(at)
    return "Last copy · "+date.format(DateTimeFormatter.ofPattern(if(date.year==LocalDate.now().year)"MMM d" else "MMM d, yyyy"))
}

private fun copyCount(n:Int,word:String)=String.format(Locale.US,"%,d",n)+" "+word+(if(n==1)"" else "s")
private tailrec fun Context.copyHost():Activity?=when(this){
    is Activity->this
    is ContextWrapper->baseContext.copyHost()
    else->null
}
// The next process applies the marker before anything opens a database.
private fun restartForCopy(context:Context){
    val launch=context.packageManager.getLaunchIntentForPackage(context.packageName)?.component
        ?:ComponentName(context,MainActivity::class.java)
    runCatching{context.startActivity(Intent.makeRestartActivityTask(launch))}
    Runtime.getRuntime().exit(0)
}

// Lives with the activity, so a copy in progress survives rotation and leaving the page.
class BackupModel(application:Application):AndroidViewModel(application){
    private val app=application as TallyApp
    private val keeper=CopyKeeper(app.copyPlaces())
    var lastAt by mutableStateOf<Long?>(null);private set
    var audioCount by mutableIntStateOf(0);private set
    var audioBytes by mutableLongStateOf(0L);private set
    var includeAudio by mutableStateOf(true)
    var stage by mutableStateOf("");private set
    var progress by mutableFloatStateOf(0f);private set
    var outcome by mutableStateOf("");private set
    var trouble by mutableStateOf("")
    var staged by mutableStateOf<CopyStaged?>(null);private set
    var undo by mutableStateOf<CopyUndo?>(null);private set
    var last by mutableStateOf<Pair<String,Long>?>(null);private set
    val working get()=stage.isNotEmpty()
    private var shown=0L

    fun refresh(){
        viewModelScope.launch{
            val at=withContext(Dispatchers.IO){runCatching{app.tape.setting("backupAt")?.toLongOrNull()}.getOrNull()}
            val audio=withContext(Dispatchers.IO){runCatching{keeper.audioOnPhone()}.getOrDefault(0 to 0L)}
            val kept=withContext(Dispatchers.IO){runCatching{keeper.undoInfo()}.getOrNull()}
            val status=withContext(Dispatchers.IO){keeper.lastStatus()}
            lastAt=at;audioCount=audio.first;audioBytes=audio.second;undo=kept;last=status
        }
    }
    private fun step(label:String,fraction:Float){
        val now=SystemClock.uptimeMillis()
        if(label==stage && now-shown<120 && fraction<1f)return
        shown=now
        stage=label
        progress=fraction.coerceIn(0f,1f)
    }

    fun save(uri:Uri){
        if(working)return
        if(app.meeting.value.active){trouble="Stop the recording before saving a copy.";return}
        val audio=includeAudio
        outcome="";stage="Taking a snapshot…";progress=0f
        viewModelScope.launch{
            val resolver=app.contentResolver
            var keepFile=false
            try{
                val saved=withContext(Dispatchers.IO){
                    val info=app.packageManager.getPackageInfo(app.packageName,0)
                    @Suppress("DEPRECATION") val code=if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong()
                    val sink=runCatching{resolver.openOutputStream(uri,"wt")}.getOrNull() ?:resolver.openOutputStream(uri)
                        ?:throw CopyProblem("Tally couldn’t write to that place. Choose another folder.")
                    val result=sink.use{keeper.save(app.tape.writableDatabase,app.meetings.writableDatabase,it,audio,info.versionName.orEmpty(),code,::step)}
                    val back=runCatching{resolver.openInputStream(uri)}.getOrNull()
                    if(back==null){
                        keepFile=true
                        throw CopyProblem("The copy was written, but Tally couldn’t read it back to check it. Try saving on this phone or in another folder.")
                    }
                    back.use{keeper.verify(it,result,::step)}
                    app.tape.configure("backupAt",result.created.toString())
                    result
                }
                lastAt=saved.created
                val c=saved.counts
                outcome="Saved "+copyCount(c.letters,"letter")+" in "+copyCount(c.profiles,"profile")+", "+copyCount(c.photos,"photo")+", "+
                    copyCount(c.meetings,"meeting")+" · "+copySize(saved.bytes)+" · verified"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                trouble=(e as? CopyProblem)?.human ?:"Couldn’t save the copy. Check the place you chose and the free space, then try again."
                // An unfinished or unverified file is not a copy. Remove it.
                if(!keepFile)withContext(Dispatchers.IO){runCatching{DocumentsContract.deleteDocument(resolver,uri)}}
            }finally{stage="";progress=0f}
        }
    }

    fun open(uri:Uri){
        if(working)return
        discard()
        outcome="";stage="Reading the copy…";progress=0f
        viewModelScope.launch{
            try{
                val result=withContext(Dispatchers.IO){
                    val length=runCatching{
                        app.contentResolver.query(uri,arrayOf(OpenableColumns.SIZE),null,null,null)?.use{c->
                            if(c.moveToFirst() && !c.isNull(0))c.getLong(0) else -1L
                        }
                    }.getOrNull() ?:-1L
                    val phone=runCatching{CopyKeeper.sealed(app.tape.readableDatabase)}.getOrDefault(emptyMap())
                    val input=app.contentResolver.openInputStream(uri) ?:throw CopyProblem("Tally couldn’t open that file.")
                    input.use{keeper.stage(it,length,phone,::step)}
                }
                staged=result
            }catch(e:CancellationException){throw e}
            catch(e:Exception){trouble=(e as? CopyProblem)?.human ?:"Tally couldn’t read that file. Nothing was changed."}
            finally{stage="";progress=0f}
        }
    }

    private fun blocker():String?=when{
        app.meeting.value.active->"Stop the recording first. Nothing was changed."
        app.voice.value.mode.isNotEmpty()->"Stop listening first. Nothing was changed."
        else->null
    }
    // Nothing may write while the process ends: stop the microphone services and
    // background work. The next start schedules work again from the restored data.
    private fun quiet(){
        runCatching{app.stopService(Intent(app,VoiceService::class.java))}
        runCatching{app.stopService(Intent(app,MeetingService::class.java))}
        runCatching{WorkManager.getInstance(app).cancelAllWork().result.get(10,TimeUnit.SECONDS)}
    }

    fun restore(context:Context){
        val s=staged ?:return
        if(working)return
        blocker()?.let{trouble=it;return}
        stage="Restarting Tally…";progress=0f
        viewModelScope.launch{
            try{
                withContext(Dispatchers.IO){
                    keeper.ready(s)
                    quiet()
                }
                staged=null
                restartForCopy(context)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){
                withContext(Dispatchers.IO){runCatching{keeper.cancelPending()}}
                staged=null
                stage=""
                trouble="Tally couldn’t prepare the restore. Nothing was changed."
            }
        }
    }

    fun undoRestore(context:Context){
        if(working || undo==null)return
        blocker()?.let{trouble=it;return}
        stage="Restarting Tally…";progress=0f
        viewModelScope.launch{
            try{
                withContext(Dispatchers.IO){
                    keeper.undoReady()
                    quiet()
                }
                restartForCopy(context)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){
                withContext(Dispatchers.IO){runCatching{keeper.cancelPending()}}
                stage=""
                trouble="Tally couldn’t start the undo. Nothing was changed."
            }
        }
    }

    fun dropUndo(){
        if(working)return
        stage="Removing the kept data…";progress=0f
        viewModelScope.launch{
            undo=withContext(Dispatchers.IO){runCatching{keeper.dropUndo()};runCatching{keeper.undoInfo()}.getOrNull()}
            stage=""
        }
    }

    fun discard(){
        val s=staged ?:return
        staged=null
        Thread{s.dir.deleteRecursively()}.start()
    }

    override fun onCleared(){
        staged?.let{s->Thread{s.dir.deleteRecursively()}.start()}
        super.onCleared()
    }
}

private fun copyAudioNote(s:CopyStaged):String?=when{
    s.audio && s.counts.mp3>0->"Meeting audio included · "+copyCount(s.counts.mp3,"recording")
    s.audio->null
    s.audioKept>0->"Meeting audio isn’t in this copy. Recordings this phone already has for those meetings stay."
    s.counts.meetings>0->"Meeting audio isn’t in this copy."
    else->null
}
private fun copyKeyNote(s:CopyStaged):String?=when{
    s.keysReplaced+s.keysDropped>0->"Keys in this copy were sealed on another phone. Keys already entered here stay. Enter any others again in Settings."
    s.keysKept>0->"Saved keys open on this phone."
    s.keysAdded>0->"Keys already entered on this phone stay."
    else->null
}

@Composable fun BackupPage(vm:HomeModel){
    val model:BackupModel=viewModel()
    val context=LocalContext.current
    val meeting by vm.app.meeting.collectAsState()
    var ask by remember{mutableStateOf("")}
    LaunchedEffect(Unit){model.refresh()}
    LaunchedEffect(model.trouble){
        if(model.trouble.isNotEmpty()){vm.problem=model.trouble;model.trouble=""}
    }
    // A new phone opens this page before any profile exists, and Settings needs one.
    val leave:()->Unit={if(vm.book==null)vm.page=Page.START else vm.closePage()}
    BackHandler(vm.book==null){vm.page=Page.START}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")){uri->if(uri!=null)model.save(uri)}
    val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)model.open(uri)}
    val idle=!model.working
    Column(Modifier.fillMaxSize()){
        Header("Keep a copy",leave)
        if(model.working)Column(Modifier.fillMaxWidth().background(Tint).padding(horizontal=edge,vertical=12.dp)){
            Minor(model.stage,color=Leaf)
            Spacer(Modifier.height(8.dp))
            if(model.progress>0f)LinearProgressIndicator(progress={model.progress},modifier=Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=18.dp)){
            Label("Save a copy")
            Text("Last copy · "+(model.lastAt?.let(::whenText) ?:"Never"),Modifier.padding(top=8.dp),fontFamily=Serif,fontSize=22.sp,color=Ink)
            Minor("One .zip file with every profile and letter, plus photos, meetings and preferences. You choose where it goes. If that is a cloud folder, its service keeps the file.",
                Modifier.padding(top=8.dp))
            ChoiceRow("Include meeting audio",
                if(model.audioCount==0)"No meeting recordings on this phone."
                else copyCount(model.audioCount,"recording")+" · "+copySize(model.audioBytes)+". MP3s make the copy larger.",
                model.includeAudio && model.audioCount>0,idle && model.audioCount>0){model.includeAudio=it}
            if(meeting.active)Minor("Stop the recording to save a copy.",Modifier.padding(bottom=8.dp),Clay)
            MainButton("Save a copy",idle && !meeting.active,false){save.launch("Tally copy "+LocalDate.now()+".zip")}
            if(model.outcome.isNotEmpty())Minor(model.outcome,Modifier.padding(top=10.dp),Leaf)

            Spacer(Modifier.height(24.dp));HorizontalDivider(color=Rule);Spacer(Modifier.height(20.dp))
            Label("Restore from a copy")
            val s=model.staged
            if(s==null){
                Minor("Choose a copy saved by Tally on this or another phone. Tally checks every file in it before anything here changes.",
                    Modifier.padding(top=8.dp))
                OutlinedButton(onClick={open.launch(arrayOf("application/zip","application/x-zip-compressed","application/octet-stream"))},
                    enabled=idle,modifier=Modifier.padding(top=12.dp)){Text("Choose a copy")}
            }else{
                Column(Modifier.padding(top=10.dp).fillMaxWidth().clip(fieldShape).background(Tint).padding(16.dp)){
                    Text("Copy of "+whenText(s.created),fontFamily=Serif,fontSize=20.sp,color=Ink)
                    Minor((if(s.version.isBlank())"" else "Tally "+s.version+" · ")+"Every file checked",color=Leaf)
                    Spacer(Modifier.height(8.dp))
                    Minor(copyCount(s.counts.profiles,"profile")+" · "+copyCount(s.counts.letters,"letter")+
                        (if(s.counts.lastLetter>0)" · last "+day(s.counts.lastLetter) else ""))
                    Minor(copyCount(s.counts.meetings,"meeting")+" · "+copyCount(s.counts.photos,"photo"))
                    copyAudioNote(s)?.let{Minor(it)}
                    copyKeyNote(s)?.let{Minor(it,Modifier.padding(top=6.dp))}
                }
                Spacer(Modifier.height(12.dp))
                MainButton("Replace everything on this phone",idle,false){ask="replace"}
                TextButton(onClick={model.discard()},enabled=idle){Text("Cancel")}
            }
            when(model.last?.first){
                "failed"->Minor("The last restore couldn’t be applied. Nothing was changed.",Modifier.padding(top=10.dp),Clay)
                "stuck"->Minor("The last restore didn’t finish. Tally tries again each time it opens.",Modifier.padding(top=10.dp),Clay)
            }

            model.undo?.let{u->
                val back=u.op!="undo"
                Spacer(Modifier.height(24.dp));HorizontalDivider(color=Rule);Spacer(Modifier.height(20.dp))
                Label(if(back)"Undo the last restore" else "Return to the restored copy")
                Minor(if(back)"Restored "+whenText(u.at)+". What was on this phone before is kept here ("+copySize(u.bytes)+"). Undo puts it back and sets aside what’s here now the same way."
                    else "Undone "+whenText(u.at)+". The restored data is kept here ("+copySize(u.bytes)+") in case you want it back.",
                    Modifier.padding(top=8.dp))
                OutlinedButton(onClick={ask="undo"},enabled=idle,modifier=Modifier.padding(top=12.dp)){
                    Text(if(back)"Undo the last restore" else "Return to the restored copy")
                }
                TextButton(onClick={ask="drop"},enabled=idle){Text("Remove the kept data")}
            }

            Spacer(Modifier.height(24.dp));HorizontalDivider(color=Rule);Spacer(Modifier.height(20.dp))
            Label("What’s in the copy")
            Minor("Letters, prompts, memory choices, agenda, Go games, wagers, records, meetings, photos, enclosures, kept workshop results and preferences. "+
                "Service keys only work on the phone that saved them. On another phone, enter them again in Settings.",Modifier.padding(top=8.dp))
            Minor("The file isn’t encrypted. Anyone who opens it can read your letters, so keep it somewhere private.",Modifier.padding(top=8.dp))
            Spacer(Modifier.height(12.dp))
        }
    }
    if(ask.isNotEmpty()){
        val s=model.staged
        val u=model.undo
        val title=when(ask){
            "replace"->"Replace everything on this phone?"
            "undo"->if(u?.op=="undo")"Return to the restored copy?" else "Undo the last restore?"
            else->"Remove the kept data?"
        }
        val body=when(ask){
            "replace"->"Tally restarts with the copy of "+(s?.let{whenText(it.created)}.orEmpty())+". The letters, photos, meetings and preferences on this phone now are set aside here, so you can undo this until the next restore."
            "undo"->"Tally restarts and puts back what was set aside. What’s on this phone now is set aside the same way."
            else->"This frees "+copySize(u?.bytes ?:0L)+". You won’t be able to undo the last restore."
        }
        val action=when(ask){"replace"->"Replace everything";"undo"->"Restart";else->"Remove"}
        AlertDialog(onDismissRequest={ask=""},containerColor=Paper,title={Text(title,fontFamily=Serif)},text={Text(body)},
            confirmButton={TextButton(onClick={
                val chosen=ask
                ask=""
                val host=context.copyHost() ?:context
                when(chosen){
                    "replace"->model.restore(host)
                    "undo"->model.undoRestore(host)
                    else->model.dropUndo()
                }
            }){Text(action)}},
            dismissButton={TextButton(onClick={ask=""}){Text("Cancel")}})
    }
}
