package org.wholemachine.tally

import android.app.Activity
import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import java.util.Locale

// Lane: the workshop. Optional E2B temporary computers (roadmap Stage 4).
//
// E2B endpoints used by WorkshopBox.kt. Both hosts are fixed constants.
// Sources: https://github.com/e2b-dev/E2B/blob/main/spec/openapi.yml (control plane, header X-API-Key),
//   https://github.com/e2b-dev/E2B/blob/main/spec/envd/envd.yaml and spec/envd/filesystem/filesystem.proto (envd),
//   https://github.com/e2b-dev/code-interpreter/blob/main/template/server/main.py (/execute), the Python SDK e2b 2.51.0
//   and packages/code-interpreter-python (the shared host https://sandbox.e2b.app routed by E2b-Sandbox-Id and E2b-Sandbox-Port).
// Verified live on 2026-12-17 with one two-minute sandbox on the owner's account, killed afterwards:
//   POST   api.e2b.app/v2/sandboxes {"templateID":"code-interpreter-v1","timeout":120,"autoPause":false,"allow_internet_access":false}
//          -> 201 {"alias":"code-interpreter-v1","clientID","cpuCount":2,"envdAccessToken":64 chars,"envdVersion":"0.11.1",
//          "memoryMB":2048,"sandboxID":21 chars,"templateID":internal id}. The reply had no domain or trafficAccessToken.
//   POST   sandbox.e2b.app/files?path=/home/user/input/input.txt&username=user, E2b-Sandbox-Port 49983, X-Access-Token,
//          multipart field "file" -> 200 text/plain [{"name":"input.txt","path":"/home/user/input/input.txt","type":"file"}]
//   POST   sandbox.e2b.app/execute, E2b-Sandbox-Port 49999, {"code","context_id":null,"language":null,"env_vars":null}
//          -> 200 JSON lines without a content type: number_of_executions, stdout and stderr {"text","timestamp"},
//          result {"text","png"?,"chart"?,"extra","is_main_result"}, error {"name","value","traceback"}, keepalive about
//          every 5 s, then end_of_execution. A figure saved with savefig and closed still arrives as a result PNG.
//   POST   sandbox.e2b.app/filesystem.Filesystem/ListDir, Connect JSON {"path":"/home/user/out","depth":1} -> 200
//          {"entries":[{"name","type":"FILE_TYPE_FILE","path","size":"10365","mode","permissions","owner":"root",...}]};
//          a missing folder -> 404 {"code":"not_found"}
//   GET    sandbox.e2b.app/files?path=/home/user/out/chart.png&username=user -> 200 image/png bytes; missing -> 404
//   POST   api.e2b.app/sandboxes/{id}/timeout {"timeout":60} -> 204. Tally sets the limit at creation and doesn't call it.
//   DELETE api.e2b.app/sandboxes/{id} -> 204, and 404 once it is gone
// With allow_internet_access false the interpreter still ran, and an outbound request failed with URLError.

class OutputFile(val name:String,val size:Long,val data:ByteArray?,val note:String=""){
    private val ext get()=name.substringAfterLast('.',"").lowercase()
    val mime get()=outputMime(name)?:"application/octet-stream"
    val image get()=data!=null && ext in setOf("png","jpg","jpeg")
    val text get()=data?.takeIf{ext in setOf("csv","txt","md","json","svg")}?.let(::utf8)
}
fun sizeLabel(n:Long)=when{n<=0->"";n<1024->"$n bytes";n<1048576->"${n/1024} KB";else->String.format(Locale.US,"%.1f MB",n/1048576.0)}
// The Output panel keeps about 200,000 characters. One chunk, such as a printed table, can be megabytes.
fun fitOutput(text:String,logged:Int)=text.take((200_001-logged).coerceAtLeast(0))

class WorkshopModel(application:Application):AndroidViewModel(application){
    private val app=application as TallyApp
    private val desk=WorkshopSessions(app)
    // Compose state: the page waits on this to match the open profile, so a change must redraw it.
    var book by mutableStateOf("")
        private set
    var task by mutableStateOf("")
    var input by mutableStateOf("")
    var inputName by mutableStateOf(DEFAULT_INPUT)
    var plan by mutableStateOf("")
        private set
    var code by mutableStateOf("")
    var expected by mutableStateOf(emptyList<String>())
        private set
    var minutes by mutableIntStateOf(5)
    var busy by mutableStateOf("")
        private set
    var warning by mutableStateOf("")
    var saved by mutableStateOf(false)
        private set
    var stale by mutableStateOf<WorkshopLease?>(null)
        private set
    var lease by mutableStateOf<WorkshopLease?>(null)
        private set
    val lines=mutableStateListOf<RunLine>()
    var files by mutableStateOf(emptyList<OutputFile>())
        private set
    var finished by mutableStateOf(false)
        private set
    var share by mutableStateOf("")
    var question by mutableStateOf("")
    // Kept results and the phone's monthly limit (ResultStore.kt). origin: who drafted the code in the editor.
    var month by mutableStateOf(MonthUse(0,0L))
        private set
    var kept by mutableStateOf("")
        private set
    var keeping by mutableStateOf(false)
        private set
    private var origin:CodeOrigin?=null
    private var from=""
    private var ran:RunFacts?=null
    private var opened=0L
    private var sessionMinutes=5
    private var closed:Pair<String,Long>?=null
    private var refused=""
    var saving:OutputFile?=null
    var away=false
    private val figures=mutableListOf<OutputFile>()
    private var logged=0
    private var api:E2bApi?=null
    private var box:E2bBox?=null
    private var drafter:Transport?=null
    private var work:Job?=null
    val idle get()=busy.isEmpty()
    private fun human(e:Exception)=(e as? RequestIssue)?.human?:"The workshop request didn’t finish."

    fun open(id:String,invite:WorkshopInvite?){
        if(book!=id){
            forgetRun();task="";input="";inputName=DEFAULT_INPUT;plan="";code="";expected=emptyList();warning="";saved=false;stale=null
            origin=null;from=""
            book=id
        }
        if(invite!=null && lease==null){
            if(invite.code.isNotEmpty()){
                // Run again from a kept result: its task, input and code. Nothing runs until approved.
                task=invite.task.take(1200);input=invite.input.take(MAX_INPUT);inputName=inputName(invite.inputName)
                code=invite.code.take(MAX_CODE);origin=invite.origin;from=invite.from
            }else{
                if(invite.task.isNotEmpty())task=invite.task.take(1200)
                if(invite.input.isNotEmpty()){input=invite.input.take(MAX_INPUT);inputName=DEFAULT_INPUT}
                code="";origin=null;from=""
            }
            plan="";expected=emptyList();forgetRun()
        }
        refreshMonth()
        val current=book
        viewModelScope.launch{
            runCatching{withContext(Dispatchers.IO){(desk.key(current)!=null) to desk.pending(current)}}.onSuccess{(key,old)->
                if(book==current){saved=key;stale=old?.takeIf{it.id!=lease?.id}}
            }.onFailure{if(book==current)warning="Could not unlock the E2B key."}
        }
    }
    fun saveKey(value:String){
        val id=book
        if(!idle || lease!=null)return
        busy="Saving…";warning=""
        viewModelScope.launch{
            try{
                withContext(Dispatchers.IO){desk.change(id,value.trim())}
                if(book==id)saved=value.isNotBlank()
            }catch(e:CancellationException){throw e}
            catch(_:Exception){warning="End any open session and check your E2B key."}
            finally{busy=""}
        }
    }
    fun load(resolver:ContentResolver,uri:Uri){
        if(!idle)return
        busy="Reading the file…";warning=""
        viewModelScope.launch{
            try{
                val (name,text)=withContext(Dispatchers.IO){
                    val label=runCatching{resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{c->
                        if(c.moveToFirst())c.getString(0) else null}}.getOrNull().orEmpty()
                    val out=java.io.ByteArrayOutputStream()
                    requireNotNull(resolver.openInputStream(uri)).use{s->
                        val block=ByteArray(8192)
                        while(true){val n=s.read(block);if(n<0)break;require(out.size()+n<=MAX_INPUT);out.write(block,0,n)}
                    }
                    inputName(label) to requireNotNull(utf8(out.toByteArray()))
                }
                input=text;inputName=name
            }catch(e:CancellationException){throw e}
            catch(_:Exception){warning="Choose a text file such as CSV, TXT, MD or JSON, up to 1 MB."}
            finally{busy=""}
        }
    }
    // The selected chat model drafts code from the task and an input preview. Nothing runs.
    fun draft(){
        val id=book
        val words=task.trim()
        if(!idle || words.isEmpty() || !app.allows(Module.WORKSHOP))return
        val t=Transport(app.client)
        drafter=t;warning="";busy="Drafting code…"
        work=viewModelScope.launch{
            try{
                val (d,route)=withContext(Dispatchers.IO){
                    val account=app.tape.account()?:throw RequestIssue("Add a chat provider in Settings to draft code, or write it yourself.")
                    parseDraft(t.receive(draftFrame(words,inputName,input),account){}) to account.route
                }
                if(book==id){plan=d.plan;code=d.code;expected=d.files;origin=CodeOrigin(route.host.label,route.model,d.code);from=""}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(book==id)warning=human(e)}
            finally{if(drafter===t){drafter=null;if(busy=="Drafting code…")busy=""}}
        }
    }
    fun start(){
        val id=book
        if(!idle || code.isBlank() || code.length>MAX_CODE || lease!=null || stale!=null || !saved || !app.allows(Module.WORKSHOP))return
        val l=WorkshopLease(id,until=System.currentTimeMillis()+minutes*60000L)
        val seconds=minutes*60
        forgetRun();warning=""
        sessionMinutes=minutes
        lease=l;busy="Starting a temporary computer…"
        work=viewModelScope.launch{
            var client:E2bApi?=null
            try{
                val made=withContext(Dispatchers.IO){
                    val key=desk.key(id)?:throw RequestIssue("Save your E2B key first.")
                    desk.reserve(l)
                    E2bApi(app.client,key)
                }
                client=made
                api=made
                opened=System.currentTimeMillis()
                val b=withContext(Dispatchers.IO){made.create(seconds).also{desk.attach(l,it.id)}}
                refreshMonth()
                if(lease!=l)return@launch
                box=b
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(lease==l){lease=null;api=null;busy="";warning=human(e)}
                val gone=client==null || client.noBox
                // A computer that never existed counts nothing; one Tally removed at once counts until now.
                val end=if(client?.neverMade!=false)0L else System.currentTimeMillis()
                val left=withContext(NonCancellable+Dispatchers.IO){
                    if(gone)desk.release(l,end) else runCatching{desk.enqueue(l,true)}
                    desk.pending(id)
                }
                if(lease==null && book==id)stale=left
                refreshMonth()
                return@launch
            }
            perform(l)
        }
    }
    fun rerun(){
        val l=lease?:return
        if(!idle || box==null || code.isBlank() || code.length>MAX_CODE || !app.allows(Module.WORKSHOP))return
        work=viewModelScope.launch{perform(l,again=true)}
    }
    private suspend fun perform(l:WorkshopLease,again:Boolean=false){
        val e2b=api?:return
        val b=box?:return
        val script=code
        val text=input
        val data=text.toByteArray()
        val target=WORKSHOP_INPUT+inputName
        forgetRun();warning=""
        val facts=RunFacts(l.id,task.trim(),script,origin?.ran(script),inputName,text,sessionMinutes,opened,System.currentTimeMillis(),from)
        ran=facts
        try{
            // Run again starts from empty input and output folders, as a new computer would.
            if(again){busy="Clearing the last run’s files…";withContext(Dispatchers.IO){e2b.clear(b,(l.until-System.currentTimeMillis())/1000)}}
            if(data.isNotEmpty()){busy="Sending your input…";withContext(Dispatchers.IO){e2b.upload(b,target,data)}}
            busy="Running…"
            channelFlow<RunLine>{e2b.execute(b,script,(l.until-System.currentTimeMillis())/1000){trySend(it)}}
                .buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO).collect{if(lease==l)add(it,b)}
            busy="Checking files…"
            val found=withContext(Dispatchers.IO){gather(e2b,b)}
            // Charts saved as files also arrive as inline figures. Keep figures only when no image file came back.
            if(lease==l)files=found+(if(found.any{it.image})emptyList() else figures.toList())
        }catch(e:CancellationException){throw e}
        catch(e:Exception){if(lease==l){warning=human(e);files=figures.toList()}}
        finally{
            if(lease==l){
                facts.ended=System.currentTimeMillis();facts.problem=warning
                share=summary(b)
                if(question.isBlank())question="What do you make of this result?"
                finished=true;busy=""
            }
        }
    }
    private fun hide(s:String,b:E2bBox)=listOfNotNull(b.token,b.traffic,b.id).fold(s){t,v->t.replace(v,"[hidden]")}
    private fun add(line:RunLine,b:E2bBox){
        if(line.kind=="figure"){
            val data=line.image?:return
            val name="figure-"+(figures.size+1)+"."+line.ext
            if(figures.size<6 && verifyOutput(name,data))figures+=OutputFile(name,data.size.toLong(),data,"Shown by the run")
            return
        }
        if(logged>200_000)return
        val text=fitOutput(hide(line.text,b),logged)
        val last=lines.lastOrNull()
        if(last!=null && last.kind==line.kind && (line.kind=="out" || line.kind=="err"))lines[lines.lastIndex]=RunLine(last.kind,last.text+text)
        else lines.add(RunLine(line.kind,text))
        logged+=text.length
        if(logged>200_000)lines.add(RunLine("err","Output trimmed here. The rest stayed in the temporary computer."))
    }
    private fun gather(e2b:E2bApi,b:E2bBox):List<OutputFile>{
        val listed=try{e2b.list(b,WORKSHOP_OUT)}catch(e:RequestIssue){
            if(e.human=="Stopped.")throw e
            expected.map{BoxEntry(it,WORKSHOP_OUT+"/"+it,0L)}
        }
        var room=25L*1024*1024
        return listed.take(12).map{f->
            val name=outputName(f.name)
            when{
                name==null->OutputFile(f.name.plain(80),f.size,null,"Not brought back · file type")
                f.size>OUTPUT_LIMIT->OutputFile(name,f.size,null,"Not brought back · over 10 MB")
                f.size>room->OutputFile(name,f.size,null,"Not brought back · 25 MB per run")
                else->try{
                    val data=e2b.download(b,WORKSHOP_OUT+"/"+name)
                    room-=data.size
                    if(verifyOutput(name,data))OutputFile(name,data.size.toLong(),data)
                    else OutputFile(name,data.size.toLong(),null,"Didn’t pass the file check")
                }catch(e:RequestIssue){
                    if(e.human=="Stopped.")throw e
                    OutputFile(name,f.size,null,e.human)
                }
            }
        }
    }
    private fun summary(b:E2bBox):String=hide(buildString{
        val out=lines.filter{it.kind=="out"}.joinToString(""){it.text}.trim()
        if(out.isNotEmpty())append(out.take(3500)).append("\n\n")
        lines.lastOrNull{it.kind=="error"}?.let{append("Error · ").append(it.text.lineSequence().first().take(300)).append("\n\n")}
        lines.filter{it.kind=="result"}.takeLast(2).forEach{append("Result · ").append(it.text.take(500)).append("\n\n")}
        for(f in files.filter{it.data!=null}){
            append("File · ").append(f.name).append(", ").append(sizeLabel(f.size)).append("\n")
            if(f.name.substringAfterLast('.').lowercase() in setOf("csv","txt","md","json"))f.text?.let{append(it.take(800).trim()).append("\n")}
            append("\n")
        }
    },b).trim().take(SHARE_LIMIT)
    // Ends the live session, or confirms closure of one left by an earlier run.
    fun end(reason:String="Session ended.",then:(()->Unit)?=null){
        val l=lease?:stale?:return
        if(busy=="Ending the session…")return
        work?.cancel();api?.cancel();drafter?.stop()
        work=null;api=null;box=null;drafter=null;lease=null;stale=l
        busy="Ending the session…"
        viewModelScope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{desk.close(l)}.getOrDefault(false).also{if(!it)runCatching{desk.enqueue(l,true)}}}
            if(ok){
                stale=null;warning=reason
                busy=""
                closed=l.id to System.currentTimeMillis()
                refreshMonth()
                then?.invoke()
            }else{warning=NOT_CONFIRMED;busy="";refreshMonth()}
        }
    }
    // Keeps the last run with its provenance. Its facts were captured when it started.
    fun keepResult(){
        val r=ran?:return
        if(!finished || !idle || keeping || kept.isNotEmpty())return
        val id=book
        val shown=runText(lines)
        val found=files
        val ended=closed?.takeIf{it.first==r.lease}?.second?:0L
        keeping=true
        viewModelScope.launch{
            try{
                val saved=withContext(Dispatchers.IO){ResultStore(app).keep(id,r,shown,found,ended)}
                if(ran===r)kept=saved
            }catch(e:CancellationException){throw e}
            catch(_:Exception){if(ran===r)warning="Couldn’t keep this result. Check the free space on this phone and try again."}
            finally{keeping=false}
        }
    }
    fun refreshMonth(){
        viewModelScope.launch{runCatching{withContext(Dispatchers.IO){WorkshopMonth.usage(app)}}.onSuccess{month=it}}
    }
    fun monthly(limit:Int){
        if(limit !in MONTH_CHOICES)return
        viewModelScope.launch{
            runCatching{withContext(Dispatchers.IO){WorkshopMonth.setLimit(app,limit);WorkshopMonth.usage(app)}}.onSuccess{month=it}
        }
    }
    // Review and run: the month must have room for the whole session, or nothing opens.
    fun review(go:()->Unit){
        val want=minutes
        viewModelScope.launch{
            val use=runCatching{withContext(Dispatchers.IO){WorkshopMonth.usage(app)}}.getOrNull()
            if(use!=null)month=use
            val no=use?.refusal(want)
            if(no!=null){warning=no;refused=no}
            else{
                if(warning==refused)warning=""
                go()
            }
        }
    }
    fun ask(vm:HomeModel){
        val route=vm.latest?.routes?.active?:return
        val quote=WorkshopQuote(book,route,task.trim().take(1200),share.trim())
        val line=question.trim()
        if(!canShareOutput(quote.passage) || line.isBlank())return
        if(lease!=null)end("",then={vm.askFromWorkshop(line,quote)}) else vm.askFromWorkshop(line,quote)
    }
    fun background(){
        drafter?.stop()
        if(lease!=null)end("The session ended when Tally left the screen.")
    }
    fun leave(){
        drafter?.stop()
        if(lease!=null)end("")
        else stale?.let{s->viewModelScope.launch(Dispatchers.IO){runCatching{desk.enqueue(s,true)}}}
        forgetRun()
    }
    private fun forgetRun(){lines.clear();figures.clear();files=emptyList();finished=false;share="";question="";saving=null;logged=0;ran=null;kept=""}
    override fun onCleared(){
        api?.cancel();drafter?.stop()
        lease?.let{runCatching{desk.enqueue(it,true)}}
        super.onCleared()
    }
}

private tailrec fun Context.activity():Activity?=when(this){is Activity->this;is ContextWrapper->baseContext.activity();else->null}
private class SaveOutput:ActivityResultContract<OutputFile,Uri?>(){
    override fun createIntent(context:Context,input:OutputFile)=Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE).setType(input.mime).putExtra(Intent.EXTRA_TITLE,input.name)
    override fun parseResult(resultCode:Int,intent:Intent?):Uri?=if(resultCode==Activity.RESULT_OK)intent?.data else null
}

@Composable private fun OutputImage(data:ByteArray){
    val bitmap=remember(data){runCatching{
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(data,0,data.size,bounds)
        var scale=1
        while(bounds.outWidth/scale>2048 || bounds.outHeight/scale>2048)scale*=2
        BitmapFactory.decodeByteArray(data,0,data.size,BitmapFactory.Options().apply{inSampleSize=scale})?.asImageBitmap()
    }.getOrNull()}
    if(bitmap!=null)Image(bitmap,"Preview",Modifier.fillMaxWidth().heightIn(max=460.dp).clip(fieldShape).background(Color.White))
    else Minor("This image couldn’t be shown. You can still save it.",color=Clay)
}

// The clock lives here so only this line redraws. It also ends the session at the limit.
@Composable private fun TimeLeft(model:WorkshopModel,session:WorkshopLease){
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(session){
        while(model.lease==session){
            now=System.currentTimeMillis()
            if(now>=session.until){model.end("The time limit ended the session.");break}
            delay(500)
        }
    }
    Minor("Time left · "+clockMark((session.until-now).coerceAtLeast(0))+"   ·   No internet",Modifier.padding(vertical=6.dp))
}

// Also previews a kept result's files (Results.kt), which save as one .zip instead.
@Composable fun FileView(file:OutputFile,save:(()->Unit)?,close:()->Unit){
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()){
            Header(file.name,close){if(save!=null)TextButton(onClick=save){Text("Save to phone")}}
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(edge)){
                Minor(sizeLabel(file.size)+" · "+file.mime+" · Checked")
                Spacer(Modifier.height(12.dp))
                val text=remember(file){file.text}
                when{
                    file.image->OutputImage(file.data!!)
                    text!=null->SelectionContainer{
                        Text(text.take(8000),Modifier.horizontalScroll(rememberScrollState()),fontFamily=FontFamily.Monospace,
                            fontSize=12.sp,lineHeight=17.sp,color=Ink)
                    }
                    else->Minor("No preview for this type. Save it to open it with another app.")
                }
            }
        }
    }
}

@Composable fun WorkshopPage(vm:HomeModel){
    val book=vm.book?:return
    val id=book.id
    val app=vm.app
    val model=viewModel<WorkshopModel>()
    val context=LocalContext.current
    val activity=remember(context){context.activity()}
    val scope=rememberCoroutineScope()
    val keyboard=LocalSoftwareKeyboardController.current
    val route=vm.latest?.routes?.active
    var supplied by remember(id){mutableStateOf("")}
    var prompt by remember{mutableStateOf("")}
    var shown by remember{mutableStateOf<OutputFile?>(null)}
    val session=model.lease
    val idle=model.idle
    // Locking the phone ends the session and stops a draft, so the screen stays on while the workshop is busy.
    // Otherwise the screen's own timeout would end a long run or draft that the owner is waiting for.
    val view=LocalView.current
    DisposableEffect(view,idle){
        val before=view.keepScreenOn
        if(!idle)view.keepScreenOn=true
        onDispose{view.keepScreenOn=before}
    }
    LaunchedEffect(id){
        val invite=vm.workshopInvite
        vm.workshopInvite=null
        model.open(id,invite)
    }
    // Rotation keeps the session. Leaving the page or the app ends it.
    DisposableEffect(id){onDispose{if(activity?.isChangingConfigurations!=true)model.leave()}}
    LifecycleEventEffect(Lifecycle.Event.ON_STOP){
        if(activity?.isChangingConfigurations!=true && !model.away)model.background()
        supplied=""
    }
    // The cleanup job may have settled a session's time meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME){model.refreshMonth()}
    val save=rememberLauncherForActivityResult(SaveOutput()){uri->
        model.away=false
        val file=model.saving
        model.saving=null
        val data=file?.data
        if(uri!=null && file!=null && data!=null)scope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{requireNotNull(context.contentResolver.openOutputStream(uri)).use{it.write(data)}}.isSuccess}
            vm.info=if(ok)file.name+" saved." else "Couldn’t save the file."
        }
    }
    fun keep(f:OutputFile){
        model.saving=f;model.away=true
        runCatching{save.launch(f)}.onFailure{model.away=false;model.saving=null;vm.info="No app on this phone can save the file."}
    }
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        model.away=false
        if(uri!=null)model.load(context.contentResolver,uri)
    }
    if(model.book!=id){
        Column(Modifier.fillMaxSize()){Header("Workshop",vm::closePage)}
        return
    }
    Column(Modifier.fillMaxSize()){
        Header("Workshop",vm::closePage)
        if(model.busy.isNotBlank())Minor(model.busy,Modifier.fillMaxWidth().background(Tint).padding(horizontal=edge,vertical=12.dp),Leaf)
        if(model.warning.isNotBlank())Minor(model.warning,Modifier.padding(horizontal=edge,vertical=9.dp),Clay)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
            Label("Temporary computer · "+book.displayName)
            Spacer(Modifier.height(8.dp))
            Text(if(session==null)"What should it do?" else "Session open",fontFamily=Serif,fontSize=27.sp,color=Ink)
            Minor("E2B runs a small Linux computer in the cloud for a few minutes. Your E2B account pays for the time. Nothing runs until you approve.",
                Modifier.padding(vertical=9.dp))
            val old=model.stale
            if(old!=null && session==null){
                Text("A previous session may still be open.",color=Clay)
                TextButton(enabled=idle,onClick={model.end("Closure confirmed.")}){Text("Confirm closure")}
            }
            Column(Modifier.clip(fieldShape).background(Tint).fillMaxWidth().padding(14.dp)){
                Text(if(model.saved)"E2B · Key saved" else "Your E2B API key",color=Leaf,fontWeight=FontWeight.SemiBold)
                if(!model.saved){
                    OutlinedTextField(supplied,{supplied=it.trim()},Modifier.fillMaxWidth().testTag("e2b-key"),
                        singleLine=true,label={Text("API key")},visualTransformation=PasswordVisualTransformation(),
                        colors=lineColors(),shape=fieldShape,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false))
                    Minor("Encrypted for this profile. Sent only to api.e2b.app.",Modifier.padding(top=8.dp))
                    TextButton(onClick={model.saveKey(supplied);supplied=""},
                        enabled=idle && validKey(supplied) && hintFor(supplied)==null && !supplied.startsWith("sk-")){Text("Save E2B key")}
                }else if(session==null && old==null)TextButton(onClick={prompt="Remove key"},enabled=idle){Text("Remove key")}
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(model.task,{model.task=it.take(1200)},Modifier.fillMaxWidth().testTag("workshop-task"),
                label={Text("Task")},placeholder={Text("Chart my running times")},minLines=2,maxLines=5,colors=lineColors(),shape=fieldShape)
            Spacer(Modifier.height(10.dp))
            if(model.input.length>20_000){
                Row(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(model.inputName+" · "+sizeLabel(model.input.length.toLong()),Modifier.weight(1f),color=Ink)
                    TextButton(enabled=idle,onClick={model.input="";model.inputName=DEFAULT_INPUT}){Text("Remove")}
                }
            }else OutlinedTextField(model.input,{model.input=it.take(100_000)},Modifier.fillMaxWidth().testTag("workshop-input"),
                label={Text("Input, optional")},minLines=2,maxLines=8,colors=lineColors(),shape=fieldShape,
                textStyle=LocalTextStyle.current.copy(fontFamily=FontFamily.Monospace,fontSize=13.sp),
                keyboardOptions=KeyboardOptions(autoCorrectEnabled=false))
            Row(verticalAlignment=Alignment.CenterVertically){
                Minor(if(model.input.isEmpty())"Paste text or open a file." else "In the computer: "+WORKSHOP_INPUT+model.inputName,Modifier.weight(1f))
                TextButton(enabled=idle,onClick={
                    model.away=true
                    runCatching{pick.launch(arrayOf("text/*","application/json"))}.onFailure{model.away=false}
                }){Text("Open a file")}
            }
            TextButton(enabled=idle && model.task.isNotBlank() && route!=null && app.allows(Module.WORKSHOP),
                onClick={keyboard?.hide();model.draft()}){Text("Draft code")}
            Minor(if(route==null)"Add a chat provider in Settings to draft code. You can also write it yourself."
                else "Drafting sends your task and the first 3,000 characters of your input to "+route.host.label+". You can also write the code yourself.")
            if(model.plan.isNotBlank())Text(model.plan,Modifier.padding(top=12.dp),fontFamily=Serif,fontSize=18.sp,color=Ink)
            if(model.expected.isNotEmpty())Minor("Expected files · "+model.expected.joinToString(),Modifier.padding(top=4.dp))
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(model.code,{model.code=it.take(MAX_CODE)},Modifier.fillMaxWidth().testTag("workshop-code"),
                label={Text("Python code")},minLines=6,maxLines=22,colors=lineColors(),shape=fieldShape,
                textStyle=LocalTextStyle.current.copy(fontFamily=FontFamily.Monospace,fontSize=13.sp,lineHeight=18.sp),
                keyboardOptions=KeyboardOptions(capitalization=KeyboardCapitalization.None,autoCorrectEnabled=false))
            Minor("Read the code before you run it. You can change anything.",Modifier.padding(vertical=7.dp))
            if(session==null){
                Label("Session limit")
                Spacer(Modifier.height(6.dp))
                OptionLine(listOf(2,5,10),model.minutes,{it.toString()+" min"}){model.minutes=it}
                Minor("E2B stops the computer after this time, even if Tally loses touch. It has no internet access. Leaving this screen or the app ends it sooner.",
                    Modifier.padding(vertical=9.dp))
                Label("Monthly limit")
                Spacer(Modifier.height(6.dp))
                OptionLine(MONTH_CHOICES,model.month.limit,{if(it==0)"No limit" else "$it min"}){model.monthly(it)}
                Text(model.month.usedLine(),Modifier.padding(top=8.dp),fontSize=15.sp,
                    color=if(model.month.refusal(model.minutes)!=null)Clay else Ink)
                Minor("For every profile on this phone. A session counts from its start until Tally confirms it stopped, or in full when that isn’t confirmed. Your E2B bill is the authority.",
                    Modifier.padding(vertical=6.dp))
                if(!model.saved)Minor("Save an E2B key to run code.",color=Clay)
            }else{
                Label("Temporary session")
                TimeLeft(model,session)
                if(model.finished && idle)OutlinedButton(onClick={keyboard?.hide();model.rerun()},enabled=model.code.isNotBlank()){Text("Run again")}
            }
            if(model.lines.isNotEmpty() || model.files.isNotEmpty() || model.finished){
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color=Rule)
                Spacer(Modifier.height(14.dp))
                Label("Output")
                Spacer(Modifier.height(8.dp))
                if(model.lines.isEmpty())Minor(if(model.finished)"No text output." else "Waiting for output…")
                else SelectionContainer{
                    Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(12.dp)){
                        for(line in model.lines)Text(line.text.trimEnd('\n'),fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=17.sp,
                            color=if(line.kind=="out" || line.kind=="result")Ink else Clay)
                    }
                }
                if(model.files.isNotEmpty()){
                    Spacer(Modifier.height(14.dp))
                    Label("Files")
                    Minor("Tally brings back PNG, JPG, SVG, PDF, CSV, TXT, MD and JSON files up to 10 MB and checks their contents. Nothing is saved until you choose.",
                        Modifier.padding(vertical=6.dp))
                    for(f in model.files){
                        HorizontalDivider(color=Rule)
                        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){
                                Text(f.name,color=Ink,fontSize=16.sp)
                                Minor(listOf(sizeLabel(f.size),f.note.ifEmpty{if(f.data!=null)"Checked" else ""}).filter{it.isNotEmpty()}.joinToString(" · "))
                            }
                            if(f.data!=null){
                                TextButton(onClick={shown=f}){Text("Preview")}
                                TextButton(onClick={keep(f)}){Text("Save to phone")}
                            }
                        }
                    }
                }
                if(model.finished){
                    Spacer(Modifier.height(14.dp))
                    if(model.kept.isEmpty()){
                        OutlinedButton(onClick={model.keepResult()},enabled=idle && !model.keeping){Text("Keep this result")}
                        Minor("Saves the task, the code that ran, the input, the output and the checked files on this phone, with where they came from.",
                            Modifier.padding(top=6.dp))
                    }else Minor("Kept · Library → Workshop results",color=Leaf)
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color=Rule)
                    Spacer(Modifier.height(14.dp))
                    Label("Ask "+book.displayName)
                    OutlinedTextField(model.share,{model.share=it.take(SHARE_LIMIT)},Modifier.fillMaxWidth().testTag("workshop-share").padding(vertical=8.dp),
                        minLines=3,maxLines=8,shape=fieldShape,colors=lineColors(),label={Text("Output to share")})
                    Minor("Edit the output to remove anything private. This covers up to 6,000 characters. Nothing is shared automatically.")
                    OutlinedTextField(model.question,{model.question=it.take(2000)},Modifier.fillMaxWidth().testTag("workshop-question").padding(top=10.dp),
                        maxLines=4,colors=lineColors(),shape=fieldShape,label={Text("Your question")})
                    if(!canShareOutput(model.share))Minor("Use ordinary text without keys or tokens, up to 6,000 characters.",color=Clay)
                    val clear=vm.draft.isEmpty() && book.pending==null && book.queued.isEmpty() && vm.photo==null
                    if(!clear)Minor("Finish your open chat draft or attachment before sharing.",color=Clay)
                    if(route==null)Minor("Add a chat provider before asking about this.",color=Clay)
                    TextButton(enabled=idle && clear && route!=null && canShareOutput(model.share) && model.question.isNotBlank(),
                        onClick={prompt="Close and ask"}){Text("Ask "+book.displayName+" about this")}
                }
            }
        }
        Box(Modifier.padding(horizontal=edge,vertical=10.dp)){
            if(session!=null)MainButton("End session",true,false){model.end()}
            else MainButton("Review and run",idle && model.saved && model.code.isNotBlank() && model.code.length<=MAX_CODE &&
                model.stale==null && app.allows(Module.WORKSHOP),false){keyboard?.hide();model.review{prompt="Run"}}
        }
    }
    shown?.let{f->FileView(f,{keep(f)}){shown=null}}
    if(prompt.isNotEmpty())AlertDialog(onDismissRequest={prompt=""},containerColor=Paper,
        title={Text(when(prompt){"Run"->"Run in a temporary computer?";"Close and ask"->"Close and ask?";else->"Remove key?"},fontFamily=Serif)},
        text={Text(when(prompt){
            "Run"->"Run in a temporary computer for up to "+model.minutes+" minutes on your E2B account. The code, your input and nothing else go to E2B.\n\n"+
                "The computer has no internet access. E2B stops it after "+model.minutes+" minutes, even if Tally loses touch. Leaving this screen or the app ends it sooner. Android may delay cleanup."+
                (if(model.month.limit>0)"\n\nIt counts up to "+model.minutes+" minutes toward this phone’s monthly limit. "+model.month.usedLine()+"." else "")
            "Close and ask"->"End the session if it’s still open, then send your question, the task and the edited output with the usual chat context to "+
                route?.host?.label+" at "+route?.base()?.host+". The answer stays on your tape."+(if(vm.latest?.typed==true)" Spoken playback sends the reply to Deepgram." else "")
            else->"Remove the saved E2B key for this profile?"
        },Modifier.verticalScroll(rememberScrollState()))},
        confirmButton={TextButton(onClick={
            val action=prompt
            prompt=""
            when(action){
                "Run"->model.start()
                "Close and ask"->model.ask(vm)
                else->model.saveKey("")
            }
        }){Text(prompt)}},dismissButton={TextButton(onClick={prompt=""}){Text("Cancel")}})
}
