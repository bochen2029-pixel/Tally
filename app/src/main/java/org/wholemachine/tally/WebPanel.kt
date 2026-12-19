package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*

@Composable fun WebComposer(vm:HomeModel,access:WebAccess,exit:()->Unit){
    val parsed=remember{requestedWeb(vm.draft)}
    var fetch by remember{mutableStateOf(access.fetch && (!access.search || parsed?.fetch==true || vm.draft.trim().startsWith("https://")))}
    var terms by remember{mutableStateOf(if(parsed?.fetch==true)vm.draft.trim().substringAfter(parsed.term, "").let{parsed.term+it} else parsed?.term ?:vm.draft.trim())}
    val label=if(fetch)"Read " else "Search the web for "
    val draft=label+terms.trim()
    val command=requestedWeb(draft)
    val valid=command!=null && command.fetch==fetch && command.valid() && draft.length<=MAX_LETTER
    AlertDialog(onDismissRequest=exit,title={Text("Web lookup",fontFamily=Serif)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            if(access.search && access.fetch)OptionLine(listOf(false,true),fetch,{if(it)"Read page" else "Search"}){fetch=it}
            OutlinedTextField(terms,{terms=it.take(2400)},Modifier.fillMaxWidth().testTag("lookupText"),
                minLines=2,maxLines=5,shape=fieldShape,colors=lineColors(),
                label={Text(if(fetch)"Public URL, then a question" else "What to search for")})
            Minor(if(valid)"DeepSeek receives “"+command!!.term+"” when you send. Results go to your chat provider."
                else if(fetch)"Start with a public URL. Avoid personal or signed links."
                else "Enter short public search terms. Keep private information out.",Modifier.padding(top=10.dp))
            TextButton(onClick={exit();vm.webSettings=true}){Text("Web access")}
        }
    },confirmButton={TextButton(enabled=valid,onClick={vm.changeDraft(draft);exit()}){Text("Use in message")}},
        dismissButton={TextButton(onClick=exit){Text("Cancel")}})
}

@Composable fun WebPanel(vm:HomeModel,exit:()->Unit){
    val b=vm.book?:return
    val app=vm.app
    val routes=vm.latest?.routes ?:return
    val direct=routes.active?.host==ModelHost.DEEPSEEK
    val saved=routes.saved.any{it.host==ModelHost.DEEPSEEK}
    val initial=app.webChoices(b.id)
    var search by remember(b.id){mutableStateOf(initial.search)}
    var fetch by remember(b.id){mutableStateOf(initial.fetch)}
    var auto by remember(b.id){mutableStateOf(initial.auto)}
    var useJev by remember(b.id){mutableStateOf(initial.jev)}
    var threshold by remember(b.id){mutableIntStateOf(initial.threshold)}
    val canJudge=vm.latest?.jev==true && app.allows(Module.WEB_CHECK)
    var pasted by remember{mutableStateOf("")}
    val keyOk=pasted.isEmpty() || (validKey(pasted) && hintFor(pasted)==null)
    val canSave=keyOk && (saved || pasted.isNotBlank() || (!search && !fetch))
    Dialog(onDismissRequest=exit,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()){
            Header("Web access",exit)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
                Label("For "+b.displayName)
                Spacer(Modifier.height(9.dp))
                Text("Look it up",fontFamily=Serif,color=Ink,fontSize=26.sp)
                Spacer(Modifier.height(8.dp))
                Minor("Use the globe, type a request or use the ear. Saving a key alone leaves these tools off.")
                ChoiceRow("Search the web","Try “Actually, search online and find news about night trains.”",
                    search,app.allows(Module.SEARCH)){search=it}
                HorizontalDivider(color=Rule)
                ChoiceRow("Read a page","Start with “Read” and paste a public URL. You can add a question after the link.",
                    fetch,app.allows(Module.FETCH)){fetch=it}
                if(search){
                    HorizontalDivider(color=Rule)
                    ChoiceRow("Let Tally decide","A separate model call can check whether a short typed or spoken question needs outside facts, including historical details. The question may go to DeepSeek without a direct request. Extra charges apply.",
                        auto,app.allows(Module.AUTO_SEARCH)){auto=it}
                    if(auto){
                        ChoiceRow("Use JEV first","TypeSafe sees the current question. A confident yes goes straight to search. Otherwise Tally decides.",
                            useJev,canJudge || useJev){useJev=it}
                        if(!canJudge)Minor("Optional. Add a TypeSafe key in Voice & JEV and enable JEV · web in Circuit breakers.",color=Clay)
                        if(useJev){
                            Text("JEV threshold",color=Ink,fontSize=15.sp)
                            OptionLine(listOf(85,90,95,98),threshold,{it.toString()+"%"}){threshold=it}
                        }
                        Minor("Automatic search sends only the current question as a query. Keep private details out. Say “don’t search” to skip it.")
                    }
                }
                if(!app.allows(Module.FETCH) || !app.allows(Module.SEARCH))Minor("A web tool is off in Circuit breakers.",color=Clay)
                Spacer(Modifier.height(9.dp))
                Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(15.dp)){
                    Text("DeepSeek · api.deepseek.com",fontFamily=Serif,fontSize=18.sp,color=Leaf)
                    Spacer(Modifier.height(5.dp))
                    Minor(when{
                        direct->"Your direct DeepSeek chat key also covers these tools."
                        saved->"A direct DeepSeek key is saved. Chat stays with your selected provider."
                        else->"Use a direct DeepSeek API key. A Refuseless key works only on Refuseless."
                    })
                }
                if(!direct){
                    Spacer(Modifier.height(13.dp))
                    OutlinedTextField(pasted,{pasted=it.trim()},label={Text(if(saved)"Replace DeepSeek key" else "DeepSeek API key")},
                        singleLine=true,shape=fieldShape,colors=lineColors(),modifier=Modifier.fillMaxWidth().testTag("webKey"),
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false),
                        visualTransformation=PasswordVisualTransformation())
                    if(!keyOk)Minor("This does not look like a direct DeepSeek key.",color=Clay)
                    Minor("This saves the DeepSeek connection across profiles. It does not change your active chat provider.",Modifier.padding(top=6.dp))
                }
                Spacer(Modifier.height(16.dp))
                Minor("Explicit requests send search terms or the supplied address to DeepSeek. Results go to your chat provider. Titles and links stay with the reply. Both services can charge you, including for retries. Avoid personal and signed links.")
                Spacer(Modifier.height(14.dp))
            }
            Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
                MainButton("Save web access",canSave && !vm.busy,false){vm.saveWeb(WebAccess(search,fetch,search && auto,threshold,useJev),pasted)}
            }
        }
    }
}

// via: where the pages came from, when another writer read them (a profile of another time, Era.sources).
@Composable fun WebLinks(refs:String,browser:Boolean=false,via:String?=null){
    if(via!=null){
        if(refs=="no-pages" || refs=="unavailable"){
            Minor(if(refs=="no-pages")"Web of 1999 · No matching pages" else "Web of 1999 · Unavailable",
                Modifier.padding(vertical=7.dp))
            return
        }
        val notes=remember(refs){y2kReadings(refs)}
        if(notes.isNotEmpty()){
            var showing by remember{mutableStateOf(false)}
            TextButton(onClick={showing=!showing},contentPadding=PaddingValues(horizontal=3.dp)){
                Icon(Icons.Outlined.Language,null,Modifier.size(17.dp))
                Text(if(showing)"Hide sources" else "Web of 1999 · "+notes.size,Modifier.padding(start=6.dp))
            }
            if(showing)Dialog(onDismissRequest={showing=false},properties=DialogProperties(usePlatformDefaultWidth=false)){
                Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()){
                    Header("Web of 1999",{showing=false})
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(edge)){
                        Minor("Passages Tally saw for this reply",color=Leaf)
                        for(item in notes){
                            Spacer(Modifier.height(16.dp))
                            HorizontalDivider(color=Rule)
                            Spacer(Modifier.height(14.dp))
                            Text(item.title,fontFamily=Serif,color=Ink,fontSize=19.sp)
                            Minor(publicLink(item.url)?.host.orEmpty()+" · "+item.day+if(item.opened)"" else " · Excerpt")
                            Spacer(Modifier.height(8.dp))
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(item.passage,color=Ink,fontSize=15.sp,lineHeight=22.sp)
                            }
                        }
                    }
                }
            }
            return
        }
    }
    val items=remember(refs){references(refs)}
    if(items.isEmpty())return
    var open by remember {mutableStateOf(false)}
    val uri=LocalUriHandler.current
    var issue by remember{mutableStateOf(false)}
    TextButton(onClick={open=true},contentPadding=PaddingValues(horizontal=3.dp)){
        Icon(Icons.Outlined.Language,null,Modifier.size(17.dp))
        Text("Web sources · "+items.size,Modifier.padding(start=6.dp))
    }
    if(open)Dialog(onDismissRequest={open=false},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()){
            Header("Web sources",{open=false})
            Column(Modifier.verticalScroll(rememberScrollState()).padding(edge)){
                Label(via ?:if(browser)"Read in Kernel · site only" else "Retrieved through DeepSeek")
                Minor(if(browser)"Only the site address was saved. The temporary browser was closed." else "Tap a link to open it in your browser. The list shows sources retrieved for this answer.",Modifier.padding(vertical=10.dp))
                if(issue)Minor("No browser could open that link.",color=Clay)
                items.forEachIndexed{i,item->
                    HorizontalDivider(color=Rule)
                    Column(Modifier.fillMaxWidth().clickable{
                        runCatching{uri.openUri(item.url)}.onFailure{issue=true}
                    }.padding(vertical=17.dp)){
                        Text("["+(i+1)+"] "+item.title,color=Ink,fontFamily=Serif,fontSize=19.sp)
                        if(item.date.isNotBlank())Minor(item.date,Modifier.padding(top=6.dp))
                        Minor(item.url,Modifier.padding(top=7.dp),Leaf)
                    }
                }
            }
        }
    }
}
