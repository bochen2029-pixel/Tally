package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.coroutines.*

import android.webkit.*
import android.graphics.Bitmap
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel

// Rotation rebuilds this screen without leaving it. The open session, its client, the viewer link and what was
// read wait here meanwhile, as the workshop's do, so turning the phone doesn't end a paid session. In memory only.
class BrowserSeat:ViewModel(){
    var viewer by mutableStateOf("")
    var control by mutableStateOf(false)
    var lease by mutableStateOf<BrowserLease?>(null)
    var api by mutableStateOf<KernelApi?>(null)
    var hosts by mutableStateOf(emptyList<String>())
    var until by mutableLongStateOf(0)
    var excerpt by mutableStateOf("")
    var origin by mutableStateOf("")
    var question by mutableStateOf("")
    var started by mutableStateOf(false)
}

@Composable private fun KernelLive(url:String,control:Boolean,hide:()->Unit,end:()->Unit){
    val ctx=LocalContext.current
    var message by remember(url){mutableStateOf("")}
    val screen=remember(url){
        runCatching{
            WebView(ctx).apply{
                settings.apply{
                    javaScriptEnabled=true
                    domStorageEnabled=true
                    allowFileAccess=false
                    allowContentAccess=false
                    cacheMode=WebSettings.LOAD_NO_CACHE
                    mediaPlaybackRequiresUserGesture=false
                    mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically=false
                }
                importantForAutofill=android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                webViewClient=object:WebViewClient(){
                    override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean =
                        request.isForMainFrame && !safeViewer(request.url.toString())
                    override fun onPageStarted(view:WebView,url:String,icon:Bitmap?){
                        if(!safeViewer(url))view.stopLoading()
                    }
                    override fun onReceivedError(view:WebView,req:WebResourceRequest,error:WebResourceError){
                        if(req.isForMainFrame)message="The live view could not load. Try opening it again."
                    }
                }
                loadUrl(url)
            }
        }.getOrNull()
    }
    DisposableEffect(screen){onDispose{screen?.apply{stopLoading();clearHistory();destroy()}}}
    Column(Modifier.fillMaxSize()){
        Header(if(control)"Your controls" else "Live view",hide){
            TextButton(onClick=end){Text("End session",color=Clay)}
        }
        if(screen!=null)AndroidView(factory={screen},modifier=Modifier.fillMaxWidth().weight(1f))
        if(screen==null || message.isNotBlank())Minor(message.ifBlank{"Android WebView isn’t available."},Modifier.padding(edge),Clay)
        Minor(if(control)"You control this remote browser. Back returns to Tally."
            else "View only. Back returns to the session.",Modifier.padding(horizontal=14.dp,vertical=8.dp))
    }
}

private fun extraSites(raw:String)=raw.split(Regex("""[,\s]+""")).map{it.trim().lowercase()}.filter{it.isNotEmpty()}.distinct()
private fun privateMessage(e:Exception)=(e as? RequestIssue)?.human ?:"Couldn’t complete this browser request."

@Composable fun BrowserPage(vm:HomeModel){
    val book=vm.book?:return
    val id=book.id
    val app=vm.app
    val store=app.browsers
    val scope=rememberCoroutineScope()
    val keyboard=LocalSoftwareKeyboardController.current
    val route=vm.latest?.routes?.active
    var address by remember(id){mutableStateOf(vm.browserAddress)}
    var extra by remember(id){mutableStateOf("")}
    var supplied by remember(id){mutableStateOf("")}
    var saved by remember(id){mutableStateOf(false)}
    var minutes by remember(id){mutableIntStateOf(5)}
    var busy by remember(id){mutableStateOf("Checking setup…")}
    var warning by remember(id){mutableStateOf("")}
    val seat=viewModel<BrowserSeat>()
    val activity=LocalContext.current as? android.app.Activity
    var viewer by seat::viewer
    var control by seat::control
    var lease by seat::lease
    var api by seat::api
    var hosts by seat::hosts
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    var until by seat::until
    var stale by remember{mutableStateOf<BrowserLease?>(null)}
    var prompt by remember{mutableStateOf("")}
    var excerpt by seat::excerpt
    var origin by seat::origin
    var question by seat::question
    var started by seat::started
    val site=kernelSite(address)
    val also=extraSites(extra)
    val extrasOK=also.size<=5 && also.all{kernelSite(it)?.host==it}
    val idle=busy.isBlank()
    val session=lease
    fun reload(){
        scope.launch{
            runCatching{withContext(Dispatchers.IO){(store.key(id)!=null) to store.pending(id)}}.onSuccess{
                saved=it.first;stale=it.second
            }.onFailure{warning="Could not unlock the browser key."}
            busy=""
        }
    }
    fun leave(){
        api?.cancel()
        (lease?:stale)?.let{runCatching{store.enqueue(it,true)}}
        api=null;viewer="";lease=null;started=false;origin="";excerpt="";question="";prompt=""
    }
    fun exit(){leave();vm.closePage()}
    fun stop(ask:Boolean=false){
        val old=lease?:stale?:return
        val clip=if(ask && route!=null)BrowserQuote(id,route,origin,excerpt) else null
        val line=question.trim()
        api?.cancel();viewer="";api=null;started=false;lease=null;stale=old
        busy="Closing the browser…";prompt="";excerpt="";origin="";question=""
        scope.launch{
            val ok=withContext(Dispatchers.IO){
                runCatching{store.close(old)}.getOrDefault(false).also{if(!it)store.enqueue(old,true)}
            }
            if(!ok)warning="Closure hasn’t been confirmed. Android will retry. Check your Kernel dashboard."
            else{
                warning=if(ask)"" else "Browser closed."
                stale=null
                if(clip!=null && vm.page==Page.BROWSER && app.tape.currentId()==id)vm.askFromBrowser(line,clip)
            }
            busy=""
        }
    }
    fun beginSession(){
        val target=site?:return
        if(!idle || !extrasOK || stale!=null || !saved || !app.allows(Module.BROWSER))return
        val current=BrowserLease(id,until=System.currentTimeMillis()+minutes*60000L)
        val approved=(listOf(target.host)+also).distinct()
        keyboard?.hide();hosts=approved;lease=current;busy="Opening "+target.host+"…";warning=""
        now=System.currentTimeMillis()
        scope.launch{
            try{
                val reader=withContext(Dispatchers.IO){
                    val key=store.key(id)?:throw RequestIssue("Save your Kernel key first.")
                    store.reserve(current)
                    KernelApi(app.client,key)
                }
                if(lease!=current){store.enqueue(current,true);return@launch}
                api=reader
                withContext(Dispatchers.IO){
                    try{reader.create(current,target,approved)}
                    catch(e:Exception){
                        // Kernel refused to make the browser (a rejected key, no credit): nothing is open, and a delete
                        // with that key would be refused too, which left the session unconfirmed and the key locked in.
                        if(reader.refused)runCatching{store.release(current)}
                        throw e
                    }
                }
                if(lease==current){started=true;busy=""}else store.enqueue(current,true)
            }catch(e:CancellationException){
                // A rotation while the browser opens: the cleanup job closes it, so the rebuilt screen has no session.
                store.enqueue(current,true)
                if(lease==current){lease=null;api=null}
                throw e
            }catch(e:Exception){
                if(lease==current){
                    api=null;lease=null;busy="";warning=privateMessage(e)
                    stale=store.pending(id)
                    stale?.let{store.enqueue(it,true)}
                }
            }
        }
    }
    fun run(action:String){
        val reader=api?:return
        val ref=lease?:return
        if(!idle || ref.until<=System.currentTimeMillis() || !app.allows(Module.BROWSER))return
        keyboard?.hide()
        warning="";busy=if(action=="read")"Reading page text…" else "Loading live view…"
        val allowed=hosts
        scope.launch{
            try{
                if(action=="read"){
                    val data=withContext(Dispatchers.IO){reader.read(ref,allowed)}
                    if(lease==ref){
                        origin=data.host;excerpt=data.passage
                        if(question.isBlank())question="What stands out on this page?"
                    }
                }else{
                    val url=withContext(Dispatchers.IO){reader.view(ref,action=="control")}
                    if(lease==ref){
                        control=action=="control";viewer=url
                        until=minOf(ref.until,System.currentTimeMillis()+175000)
                        origin="";excerpt=""
                    }
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(lease==ref)warning=privateMessage(e)}
            finally{if(lease==ref)busy=""}
        }
    }
    fun saveKey(value:String){
        busy="Saving…";warning=""
        scope.launch{
            try{
                withContext(Dispatchers.IO){store.change(id,value)}
                supplied="";saved=value.isNotBlank()
            }catch(_:Exception){warning="End any open session and check your Kernel key."}
            finally{busy=""}
        }
    }
    LaunchedEffect(id){
        if(lease?.book?.let{it!=id}==true)leave()
        reload()
    }
    LaunchedEffect(session){
        if(session!=null)while(lease==session){
            now=System.currentTimeMillis()
            if(now>=session.until){stop();break}
            if(viewer.isNotEmpty() && now>=until)viewer=""
            delay(500)
        }
    }
    // Rotation keeps the session. Leaving the page or the app ends it.
    DisposableEffect(id){onDispose{if(activity?.isChangingConfigurations!=true)leave()}}
    LifecycleEventEffect(Lifecycle.Event.ON_STOP){
        if(activity?.isChangingConfigurations!=true){
            if(lease!=null)stop()
            supplied="";viewer="";excerpt="";origin="";prompt=""
        }
    }
    BackHandler{if(viewer.isNotBlank())viewer="" else exit()}
    if(viewer.isNotBlank()){
        KernelLive(viewer,control,{viewer=""},{stop()})
        return
    }
    Column(Modifier.fillMaxSize()){
        Header("Kernel browser",::exit)
        if(busy.isNotBlank())Minor(busy,Modifier.fillMaxWidth().background(Tint).padding(horizontal=edge,vertical=12.dp),Leaf)
        if(warning.isNotBlank())Minor(warning,Modifier.padding(horizontal=edge,vertical=9.dp),Clay)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
            if(session==null){
                Label("Temporary browser · "+book.displayName)
                Spacer(Modifier.height(8.dp))
                Text("Open a site",fontFamily=Serif,fontSize=27.sp,color=Ink)
                Minor("Kernel runs a separate browser in the cloud. Your project pays for use. It can see the sites you visit and what you enter.",Modifier.padding(vertical=9.dp))
                if(stale!=null){
                    Text("A previous session may still be open.",color=Clay)
                    TextButton(enabled=idle,onClick={stop()}){Text("Confirm closure")}
                }else{
                    Column(Modifier.clip(fieldShape).background(Tint).fillMaxWidth().padding(14.dp)){
                        Text(if(saved)"Kernel · Key saved" else "Your Kernel API key",color=Leaf,fontWeight=FontWeight.SemiBold)
                        if(!saved){
                            OutlinedTextField(supplied,{supplied=it.trim()},Modifier.fillMaxWidth().testTag("kernel-key"),
                                singleLine=true,label={Text("Project key")},visualTransformation=PasswordVisualTransformation(),
                                colors=lineColors(),shape=fieldShape,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false))
                            Minor("Encrypted for this profile. Used only at api.onkernel.com.",Modifier.padding(top=8.dp))
                        }
                        if(saved)TextButton(onClick={prompt="Remove key"},enabled=idle){Text("Remove key")}
                        else TextButton(onClick={saveKey(supplied)},enabled=idle && validKey(supplied) && hintFor(supplied)==null && !supplied.startsWith("sk-")){Text("Save Kernel key")}
                    }
                    Spacer(Modifier.height(13.dp))
                    OutlinedTextField(address,{address=it.take(1800)},Modifier.fillMaxWidth().testTag("browser-url"),
                        colors=lineColors(),shape=fieldShape,singleLine=true,label={Text("Public HTTPS address")},
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri,autoCorrectEnabled=false))
                    Minor(if(site!=null)"Destination · "+site.host else "Enter a public site such as example.org. Leave out passwords and private links.",Modifier.padding(vertical=7.dp))
                    OutlinedTextField(extra,{extra=it.take(700)},Modifier.fillMaxWidth(),shape=fieldShape,colors=lineColors(),
                        label={Text("Extra hosts, optional")},maxLines=3,keyboardOptions=KeyboardOptions(autoCorrectEnabled=false))
                    Minor(if(extrasOK)"Only named hosts can load. If a site needs assets or a redirect, add up to five hostnames separated by commas." else "Enter up to five exact hostnames, without paths.",Modifier.padding(vertical=9.dp))
                    Label("Session limit")
                    OptionLine(listOf(2,5,10),minutes,{it.toString()+" min"}){minutes=it}
                    Minor("Leaving this screen requests closure. An idle browser can expire after two minutes. Set spending limits in your Kernel account.",Modifier.padding(vertical=9.dp))
                }
            }else{
                Label("Temporary session")
                Text(hosts.firstOrNull().orEmpty(),fontFamily=Serif,fontSize=25.sp,color=Ink,modifier=Modifier.padding(vertical=7.dp))
                Minor("Time left · "+clockMark((session.until-now).coerceAtLeast(0))+"   ·   Idle limit 2 min")
                if(hosts.size>1)Minor("Also allowed · "+hosts.drop(1).joinToString())
                if(started){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        OutlinedButton(onClick={run("watch")},enabled=idle){Text("Live view")}
                        OutlinedButton(onClick={prompt="Take control"},enabled=idle){Text("Take control")}
                    }
                    Minor("The live browser runs remotely. After navigating, read the page again to update the preview.",Modifier.padding(vertical=5.dp))
                    TextButton(onClick={run("read")},enabled=idle){Text("Read page text")}
                    if(origin.isNotEmpty()){
                        HorizontalDivider(color=Rule)
                        Spacer(Modifier.height(14.dp))
                        Label("From "+origin)
                        OutlinedTextField(excerpt,{excerpt=it.take(6000)},Modifier.fillMaxWidth().testTag("browser-passage").padding(vertical=8.dp),
                            minLines=3,maxLines=8,shape=fieldShape,colors=lineColors(),label={Text("Passage to share")})
                        Minor("Edit the passage to remove anything private. This preview covers up to 6,000 characters. No automatic sharing.")
                        OutlinedTextField(question,{question=it.take(2000)},Modifier.fillMaxWidth().testTag("browser-question").padding(top=10.dp),
                            maxLines=4,colors=lineColors(),shape=fieldShape,label={Text("Your question")})
                        if(!canSharePassage(excerpt) || !canSharePassage(question))Minor("Use ordinary text without keys, tokens or private links.",color=Clay)
                        val clear=vm.draft.isEmpty() && book.pending==null && book.queued.isEmpty() && vm.photo==null
                        if(!clear)Minor("Finish your open chat draft or attachment before sharing.",color=Clay)
                        if(route==null)Minor("Add a chat provider before asking about this page.",color=Clay)
                        TextButton(enabled=idle && clear && route!=null && canSharePassage(excerpt) && canSharePassage(question),
                            onClick={prompt="Close and ask"}){Text("Ask "+book.displayName+" about this")}
                    }
                }
            }
        }
        Box(Modifier.padding(horizontal=edge,vertical=10.dp)){
            if(session!=null)MainButton("End session",true,false){stop()}
            else MainButton("Review destination",idle && saved && site!=null && extrasOK && stale==null,false){prompt="Start browser"}
        }
    }
    if(prompt.isNotEmpty())AlertDialog(onDismissRequest={prompt=""},containerColor=Paper,title={Text(prompt+"?",fontFamily=Serif)},
        text={Text(when(prompt){
            "Start browser"->"Open "+site+" in a new paid Kernel session for up to "+minutes+" minutes.\n\nAllowed hosts\n"+(listOfNotNull(site?.host)+also).distinct().joinToString("\n")+"\n\nThe browser is temporary. Android may delay cleanup. Review any account or payment actions yourself."
            "Take control"->"You’ll control the remote browser directly. Kernel and the website can see input. Check the destination yourself. Never paste a vault key or sign-in code into Tally."
            "Close and ask"->"Close the browser and send your question, edited passage and site name with the usual chat context to "+route?.host?.label+" at "+route?.base()?.host+". The answer stays on your tape."+(if(vm.latest?.typed==true)" Spoken playback sends the reply to Deepgram." else "")
            else->"Remove the saved Kernel key for this profile?"
        },Modifier.verticalScroll(rememberScrollState()))},
        confirmButton={TextButton(onClick={
            val action=prompt;prompt=""
            when(action){
                "Start browser"->beginSession()
                "Take control"->run("control")
                "Close and ask"->stop(true)
                "Remove key"->saveKey("")
            }
        }){Text(prompt)}},dismissButton={TextButton(onClick={prompt=""}){Text("Cancel")}})
}
