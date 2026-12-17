package org.wholemachine.tally

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

// Lane results: workshop results kept with provenance, and the phone's monthly workshop limit.
// ResultStore.kt keeps, exports and counts. This page lists the open profile's kept results.

// Schema 6 is additive. Keep IF NOT EXISTS: resultsReady runs this again on a database made by
// the 0.12 wiring stub, then adds the columns that stub lacked.
fun createResults(db:SQLiteDatabase){
    db.execSQL("""CREATE TABLE IF NOT EXISTS results(
        id TEXT PRIMARY KEY, book TEXT NOT NULL, created INTEGER NOT NULL,
        task TEXT NOT NULL DEFAULT '', code TEXT NOT NULL DEFAULT '', input_name TEXT NOT NULL DEFAULT '',
        input TEXT NOT NULL DEFAULT '', output TEXT NOT NULL DEFAULT '', files INTEGER NOT NULL DEFAULT 0,
        provenance TEXT NOT NULL DEFAULT '')""")
    db.execSQL("CREATE INDEX IF NOT EXISTS results_by_book ON results(book,created)")
    // One row per E2B session for the monthly limit. used_s stays null until its closure is settled.
    db.execSQL("""CREATE TABLE IF NOT EXISTS workshop_time(
        lease TEXT PRIMARY KEY, month TEXT NOT NULL, started INTEGER NOT NULL, limit_s INTEGER NOT NULL, used_s INTEGER)""")
}
private val resultColumns=listOf("task" to "TEXT NOT NULL DEFAULT ''","code" to "TEXT NOT NULL DEFAULT ''",
    "input_name" to "TEXT NOT NULL DEFAULT ''","input" to "TEXT NOT NULL DEFAULT ''","output" to "TEXT NOT NULL DEFAULT ''",
    "files" to "INTEGER NOT NULL DEFAULT 0","provenance" to "TEXT NOT NULL DEFAULT ''")
private val resultsChecked=AtomicBoolean(false)
fun resultsReady(db:SQLiteDatabase){
    if(resultsChecked.get())return
    synchronized(resultsChecked){
        if(resultsChecked.get())return
        createResults(db)
        val have=db.rawQuery("PRAGMA table_info(results)",null).use{c->buildSet{while(c.moveToNext())add(c.getString(1))}}
        for((name,type) in resultColumns)if(name !in have)db.execSQL("ALTER TABLE results ADD COLUMN $name $type")
        resultsChecked.set(true)
    }
}

// The workshop's quote path (askFromWorkshop), from this page: the same checks, then the same send.
fun HomeModel.askAboutResult(question:String,clip:WorkshopQuote){
    if(page!=Page.RESULTS || busy || sending || clip.book!=book?.id || !app.allows(Module.WORKSHOP) ||
        latest?.routes?.active!=clip.provider || photo!=null || book?.pending!=null || book?.queued?.isNotEmpty()==true ||
        question.isBlank() || !canShareOutput(clip.passage))return
    page=Page.CHAT
    changeDraft(question)
    send(clip=clip)
}
// The text offered for sharing: one line of provenance, then the saved output.
fun resultShare(r:SavedResult)=(provenanceLine(r.provenance)+"\n\n"+r.output.trim()).take(SHARE_LIMIT).trim()
private fun filesWord(n:Int)=if(n==1)"1 file" else "$n files"

// Lives with the activity, so an export survives rotation.
class ResultsModel(application:Application):AndroidViewModel(application){
    private val app=application as TallyApp
    private val store=ResultStore(app)
    var book by mutableStateOf("")
        private set
    var rows by mutableStateOf<List<ResultRow>?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var shown by mutableStateOf<SavedResult?>(null)
        private set
    var working by mutableStateOf("")
        private set
    var note by mutableStateOf("")
    var trouble by mutableStateOf("")
    var exporting:String?=null

    fun open(id:String){
        if(book!=id){book=id;rows=null;shown=null;failed=false}
        reload()
    }
    private fun reload(){
        val id=book
        viewModelScope.launch{
            val got=withContext(Dispatchers.IO){runCatching{store.list(id)}.getOrNull()}
            if(book!=id)return@launch
            failed=got==null
            if(got!=null)rows=got
        }
    }
    fun show(id:String){
        val profile=book
        viewModelScope.launch{
            val r=withContext(Dispatchers.IO){runCatching{store.load(id)}.getOrNull()}
            if(book!=profile)return@launch
            if(r==null || r.book!=profile){trouble="This result is no longer on this phone.";reload()} else shown=r
        }
    }
    fun close(){shown=null}
    fun preview(r:SavedResult,f:ResultFile,then:(OutputFile)->Unit){
        viewModelScope.launch{
            val data=withContext(Dispatchers.IO){runCatching{store.fileOf(r.id,f)?.readBytes()}.getOrNull()}
            if(data==null)trouble="This file isn’t on this phone." else then(OutputFile(f.name,data.size.toLong(),data))
        }
    }
    fun export(uri:Uri){
        val id=exporting ?:return
        exporting=null
        if(working.isNotEmpty())return
        working="Saving the result…"
        viewModelScope.launch{
            val resolver=app.contentResolver
            try{
                val missing=withContext(Dispatchers.IO){
                    val sink=runCatching{resolver.openOutputStream(uri,"wt")}.getOrNull() ?:resolver.openOutputStream(uri)
                        ?:throw IOException("Tally couldn’t write there.")
                    store.export(id,sink)
                }
                note=when(missing){0->"Result saved.";1->"Result saved. One kept file isn’t on this phone.";else->"Result saved. $missing kept files aren’t on this phone."}
            }catch(e:CancellationException){throw e}
            catch(_:Exception){
                trouble="Couldn’t save the result. Check the place you chose and try again."
                withContext(Dispatchers.IO){runCatching{DocumentsContract.deleteDocument(resolver,uri)}}
            }finally{working=""}
        }
    }
    fun remove(id:String){
        if(working.isNotEmpty())return
        working="Removing…"
        viewModelScope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{store.remove(id)}.isSuccess}
            working=""
            if(ok){shown=null;note="Result removed."} else trouble="Couldn’t remove this result."
            reload()
        }
    }
}

@Composable fun ResultsPage(vm:HomeModel){
    val book=vm.book ?:return
    val model=viewModel<ResultsModel>()
    var preview by remember{mutableStateOf<OutputFile?>(null)}
    var asking by rememberSaveable{mutableStateOf(false)}
    var removing by rememberSaveable{mutableStateOf(false)}
    LaunchedEffect(book.id){model.open(book.id)}
    LaunchedEffect(model.note){if(model.note.isNotEmpty()){vm.info=model.note;model.note=""}}
    LaunchedEffect(model.trouble){if(model.trouble.isNotEmpty()){vm.problem=model.trouble;model.trouble=""}}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")){uri->
        if(uri!=null)model.export(uri) else model.exporting=null
    }
    val r=model.shown?.takeIf{it.book==book.id && model.book==book.id}
    LaunchedEffect(r?.id){if(r==null){asking=false;removing=false}}
    BackHandler(r!=null){model.close()}
    if(r==null)ResultList(vm,model,book.displayName)
    else ResultView(vm,model,r,book.displayName,{f->model.preview(r,f){preview=it}},{
        model.exporting=r.id
        runCatching{save.launch("Workshop result "+LocalDate.now()+".zip")}
            .onFailure{model.exporting=null;vm.info="No app on this phone can save the file."}
    },{asking=true},{removing=true})
    preview?.let{f->FileView(f,null){preview=null}}
    if(asking && r!=null)ResultAsk(vm,r,book.displayName,{model.close()}){asking=false}
    if(removing && r!=null)AlertDialog(onDismissRequest={removing=false},containerColor=Paper,
        title={Text("Remove this result?",fontFamily=Serif)},
        text={Text("This deletes its code, input, output and files from Tally on this phone. Copies you saved elsewhere stay.")},
        confirmButton={TextButton(onClick={removing=false;model.remove(r.id)}){Text("Remove")}},
        dismissButton={TextButton(onClick={removing=false}){Text("Cancel")}})
}

@Composable private fun ResultList(vm:HomeModel,model:ResultsModel,name:String){
    Column(Modifier.fillMaxSize()){
        Header("Workshop results",vm::closePage)
        val rows=model.rows
        when{
            rows==null && model.failed->Minor("Couldn’t read the kept results on this phone. Open this page again to retry.",Modifier.padding(edge),Clay)
            rows==null->LinearProgressIndicator(Modifier.fillMaxWidth())
            else->LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=edge,vertical=17.dp)){
                item{
                    Label("Kept runs · $name")
                    Spacer(Modifier.height(7.dp))
                    Minor("Results you kept from the workshop, each with where it came from. They stay on this phone until you remove them.")
                    Spacer(Modifier.height(10.dp))
                }
                if(rows.isEmpty())item{
                    Text("Nothing kept yet",color=Ink,fontFamily=Serif,fontSize=22.sp,modifier=Modifier.padding(top=12.dp,bottom=6.dp))
                    Minor("After a run in the workshop, tap Keep this result.")
                }
                items(rows,key={it.id}){row->
                    Row(Modifier.fillMaxWidth().clickable(enabled=model.working.isEmpty()){model.show(row.id)}.padding(vertical=13.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Icon(Icons.Outlined.Inventory2,null,Modifier.padding(end=14.dp).size(21.dp),tint=Leaf)
                        Column(Modifier.weight(1f)){
                            Text(row.task.ifBlank{"A workshop run"},color=Ink,fontSize=16.sp,lineHeight=22.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Minor(whenText(row.created)+" · "+filesWord(row.files))
                        }
                        Icon(Icons.Outlined.ChevronRight,null,tint=Muted)
                    }
                    HorizontalDivider(color=Rule)
                }
            }
        }
    }
}

@Composable private fun ResultView(vm:HomeModel,model:ResultsModel,r:SavedResult,name:String,preview:(ResultFile)->Unit,
                                   save:()->Unit,ask:()->Unit,remove:()->Unit){
    val on=vm.app.allows(Module.WORKSHOP)
    val idle=model.working.isEmpty()
    val words=remember(r.id){provenanceWords(r.provenance)}
    val files=remember(r.id){r.files}
    val code=remember(r.id){r.code.toByteArray()}
    Column(Modifier.fillMaxSize()){
        Header("Workshop result",model::close)
        if(!idle)Minor(model.working,Modifier.fillMaxWidth().background(Tint).padding(horizontal=edge,vertical=12.dp),Leaf)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
            Label("Kept "+whenText(r.created))
            Spacer(Modifier.height(8.dp))
            Text(r.task.ifBlank{"A workshop run"},fontFamily=Serif,fontSize=24.sp,lineHeight=30.sp,color=Ink)
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(14.dp)){
                Text("Where it came from",color=Leaf,fontWeight=FontWeight.SemiBold)
                for(line in words)Text(line,Modifier.padding(top=6.dp),color=Ink,fontSize=14.sp,lineHeight=20.sp)
            }
            Spacer(Modifier.height(18.dp))
            Label("Code that ran")
            Minor("code.py · "+bytesWord(code.size.toLong())+" · "+shortSha(sha256Hex(code)),Modifier.padding(vertical=6.dp))
            SelectionContainer{
                Text(r.code.take(6000),Modifier.fillMaxWidth().clip(fieldShape).background(Tint).horizontalScroll(rememberScrollState()).padding(12.dp),
                    fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=17.sp,color=Ink)
            }
            if(r.code.length>6000)Minor("Showing the start. Save to phone for all of it.",Modifier.padding(top=6.dp))
            Spacer(Modifier.height(18.dp))
            Label("Output")
            Spacer(Modifier.height(6.dp))
            if(r.output.isBlank())Minor("No text output.")
            else SelectionContainer{
                Text(r.output.take(8000),Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(12.dp),
                    fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=17.sp,color=Ink)
            }
            if(r.output.length>8000)Minor("Showing the start. Save to phone for all of it.",Modifier.padding(top=6.dp))
            Spacer(Modifier.height(18.dp))
            Label("Files")
            if(files.isEmpty())Minor("No files came back.",Modifier.padding(top=6.dp))
            for(f in files){
                Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text(f.name,color=Ink,fontSize=16.sp)
                        Minor(listOf(sizeLabel(f.size),f.type,if(f.path.isNotEmpty())"Checked" else f.note.ifEmpty{"Not kept"})
                            .filter{it.isNotEmpty()}.joinToString(" · "))
                        if(f.path.isNotEmpty())Minor(shortSha(f.sha))
                    }
                    if(f.path.isNotEmpty())TextButton(onClick={preview(f)},enabled=idle){Text("Preview")}
                }
                HorizontalDivider(color=Rule)
            }
            Spacer(Modifier.height(10.dp))
            TextButton(onClick=remove,enabled=idle){Text("Remove")}
            if(!on)Minor("The workshop is off in Circuit breakers. Run again and Ask need it on.",color=Clay)
        }
        Column(Modifier.padding(horizontal=edge,vertical=10.dp)){
            MainButton("Save to phone",idle,false,save)
            Row(Modifier.fillMaxWidth().padding(top=4.dp),horizontalArrangement=Arrangement.SpaceBetween){
                TextButton(enabled=on && idle && !vm.sending && !vm.busy,onClick={
                    // Opens the workshop prefilled. Nothing runs until Review and run is approved.
                    vm.openWorkshop(null)
                    if(vm.page==Page.WORKSHOP){
                        vm.workshopInvite=WorkshopInvite(r.task,r.input,r.code,r.inputName,r.origin,r.id)
                        model.close()
                    }
                }){Text("Run again")}
                TextButton(onClick=ask,enabled=on && idle){Text("Ask $name about this")}
            }
        }
    }
}

@Composable private fun ResultAsk(vm:HomeModel,r:SavedResult,name:String,sent:()->Unit,close:()->Unit){
    val route=vm.latest?.routes?.active
    var share by remember(r.id){mutableStateOf(resultShare(r))}
    var question by remember(r.id){mutableStateOf("What do you make of this result?")}
    val clear=vm.draft.isEmpty() && vm.book?.pending==null && vm.book?.queued?.isEmpty()!=false && vm.photo==null
    val ready=route!=null && clear && canShareOutput(share) && question.isNotBlank() && !vm.busy && !vm.sending && vm.app.allows(Module.WORKSHOP)
    AlertDialog(onDismissRequest=close,containerColor=Paper,
        title={Text("Ask $name about this",fontFamily=Serif)},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            OutlinedTextField(share,{share=it.take(SHARE_LIMIT)},Modifier.fillMaxWidth().testTag("result-share"),
                minLines=3,maxLines=8,shape=fieldShape,colors=lineColors(),label={Text("Output to share")})
            Minor("The first line says where it came from. Edit out anything private. Up to 6,000 characters.",Modifier.padding(top=6.dp))
            OutlinedTextField(question,{question=it.take(2000)},Modifier.fillMaxWidth().testTag("result-question").padding(top=10.dp),
                maxLines=4,shape=fieldShape,colors=lineColors(),label={Text("Your question")})
            if(!canShareOutput(share))Minor("Use ordinary text without keys or tokens, up to 6,000 characters.",Modifier.padding(top=6.dp),Clay)
            if(!clear)Minor("Finish your open chat draft or attachment before sharing.",Modifier.padding(top=6.dp),Clay)
            if(route==null)Minor("Add a chat provider before asking about this.",Modifier.padding(top=6.dp),Clay)
            else Minor("Sends your question, the task and this text with the usual chat context to "+route.host.label+" at "+
                runCatching{route.base().host}.getOrDefault(route.host.label)+". The answer stays on your tape."+
                (if(vm.latest?.typed==true)" Spoken playback sends the reply to Deepgram." else ""),Modifier.padding(top=10.dp))
        }},
        confirmButton={TextButton(enabled=ready,onClick={
            if(route!=null){
                close()
                vm.askAboutResult(question.trim(),WorkshopQuote(r.book,route,r.task.trim().take(1200),share.trim()))
                if(vm.page!=Page.RESULTS)sent()
            }
        }){Text("Ask")}},
        dismissButton={TextButton(onClick=close){Text("Cancel")}})
}
