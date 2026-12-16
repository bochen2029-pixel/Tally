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

internal class RecordDesk(val app:TallyApp,val book:String,private val scope:CoroutineScope){
    val cache=app.records
    var shelf by mutableStateOf<RecordShelf?>(null)
    var accounts by mutableStateOf<List<SourceAccount>?>(null)
    var busy by mutableStateOf("")
    var status by mutableStateOf("")
    var failed by mutableStateOf(false)
    @Volatile private var api:ConnectedReader?=null
    @Volatile private var cancelled=false
    fun cancel(){cancelled=true;api?.cancel()}
    private fun active(){
        if(cancelled || !app.allows(Module.RECORDS) || app.tape.currentId()!=book)throw RequestIssue("Stopped.")
    }
    fun run(name:String,work:()->String,success:(String)->Unit={}){
        if(busy.isNotEmpty())return
        cancelled=false
        busy=name
        failed=false
        status=""
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){active();work()}
                val fresh=withContext(Dispatchers.IO){cache.shelf(book,app.allows(Module.SCHEDULE))}
                if(shelf?.owner!=fresh.owner)accounts=null
                shelf=fresh
                if(cancelled)status="Stopped." else success(result)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                failed=true
                status=if(cancelled)"Stopped." else (e as? RequestIssue)?.human ?:"Couldn’t update this copy. Please try again."
            }finally{api=null;busy=""}
        }
    }
    fun reload(){run("Reading saved records…",{""})}
    private fun client(owner:RecordOwner)=cache.reader(app,owner).also{api=it;active()}
    fun check(owner:RecordOwner){
        var available=listOf<SourceAccount>()
        run("Checking this user’s accounts…",{available=client(owner).list();""}){
            accounts=available
            status=if(available.isEmpty())"No active Google connections for this user ID. Connect a source below."
                else "Select an account below to save a copy."
        }
    }
    fun link(owner:RecordOwner,kind:RecordSource,open:(String)->Unit){
        run("Preparing sign-in…",{client(owner).connect(kind)}){
            status="Finish in your browser, return here and tap Check accounts."
            open(it)
        }
    }
    fun sync(owner:RecordOwner,account:SourceAccount,prior:RecordStream?,more:Boolean=false){
        run("Reading "+account.kind.title+"…",{
            cache.sync(client(owner),owner,prior,account,more)
            account.kind.title+" updated."
        }){status=it}
    }
    fun refreshAll(owner:RecordOwner,streams:List<RecordStream>){
        run("Refreshing selected accounts…",{
            val skipped=mutableListOf<String>()
            val reader=client(owner)
            for(stream in streams){
                active()
                try{cache.sync(reader,owner,stream,stream.account,false)}
                catch(_:RequestIssue){skipped+=stream.account.kind.title}
            }
            if(skipped.isEmpty())"All selected accounts refreshed." else "Kept older copies for "+skipped.joinToString()+". Retry each source below."
        }){status=it;failed=it.startsWith("Kept")}
    }
}
private class ConfirmCopy(val heading:String,val text:String,val button:String,val action:()->Unit)

@Composable internal fun ConnectionPage(desk:RecordDesk,view:RecordShelf,onBrowse:()->Unit){
    val owner=view.owner
    var input by remember(owner){mutableStateOf(owner?.owner ?: "tally-"+desk.book)}
    var key by remember(owner){mutableStateOf("")}
    var replace by remember(owner){mutableStateOf(false)}
    var prompt by remember{mutableStateOf<ConfirmCopy?>(null)}
    val uri=LocalUriHandler.current
    val idle=desk.busy.isBlank()
    val online=desk.app.allows(Module.CONNECTED)
    val canRead=idle && online
    val accounts=desk.accounts
    fun save(){
        desk.run("Saving connection…",{desk.cache.configure(desk.book,owner,input.trim(),key.trim());""}){
            key=""
            desk.status="Saved on this phone. Check accounts or connect a source."
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=15.dp)){
        Label("This profile only")
        Spacer(Modifier.height(8.dp))
        Text("One place to look",fontFamily=Serif,fontSize=26.sp,color=Ink)
        Minor("Search Gmail, your primary calendar, Google Tasks and local Agenda together. Tally only reads the Google sources you choose.",Modifier.padding(vertical=10.dp))
        if(!online)Minor("Composio is off in Circuit breakers. Existing copies are still here.",color=Clay)
        if(owner==null || replace){
            OutlinedTextField(input,{input=it.take(128)},label={Text("Composio user ID")},singleLine=true,
                colors=lineColors(),shape=fieldShape,modifier=Modifier.fillMaxWidth().testTag("record-owner"))
            Minor("Use your existing Composio user ID to find earlier connections, or keep this new ID.",Modifier.padding(vertical=7.dp))
            OutlinedTextField(key,{key=it.trim()},label={Text("Composio project key")},singleLine=true,
                visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false),
                colors=lineColors(),shape=fieldShape,modifier=Modifier.fillMaxWidth().testTag("record-key"))
            Minor("Encrypted on this phone. The key goes only to backend.composio.dev. Use a personal project and check its permissions. Requests may cost credit.",Modifier.padding(vertical=11.dp))
            val valid=validKey(key) && hintFor(key)==null && !key.startsWith("sk-") && key!=input.trim()
            if(key.isNotEmpty() && !valid)Minor("Use a Composio project key here.",color=Clay)
            MainButton("Save connection",canRead && ownerOk(input.trim()) && valid,false){
                if(owner==null)save()
                else prompt=ConfirmCopy("Replace connection?","This removes this profile’s saved Google records. Existing letters and local to-dos stay on the phone.","Replace",::save)
            }
            TextButton(onClick={runCatching{uri.openUri("https://platform.composio.dev/")}.onFailure{desk.status="Couldn’t open the Composio dashboard."}}){Text("Open Composio dashboard")}
            if(owner!=null)TextButton(onClick={replace=false;key="";input=owner.owner}){Text("Cancel replacement")}
        }else{
            Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(14.dp)){
                Text("Composio · Key saved",color=Leaf,fontWeight=FontWeight.SemiBold)
                Minor("User ID · "+owner.owner,Modifier.padding(top=3.dp))
                TextButton(enabled=canRead,onClick={desk.check(owner)}){Text("Check accounts")}
            }
            if(view.streams.isNotEmpty())TextButton(enabled=canRead,onClick={desk.refreshAll(owner,view.streams)}){Text("Refresh all saved sources")}
            for(kind in RecordSource.connected){
                val prior=view.streams.find{it.account.kind==kind}
                val possible=accounts.orEmpty().filter{it.kind==kind && it.id!=prior?.account?.id}
                Spacer(Modifier.height(11.dp))
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(kind.title,fontFamily=Serif,fontSize=21.sp,color=Ink,modifier=Modifier.weight(1f))
                    TextButton(enabled=canRead,onClick={
                        prompt=ConfirmCopy("Connect "+kind.title+"?","Composio opens a Google sign-in in your browser. Check the account and scopes before agreeing. Return here and tap Check accounts. Tally will wait for you to choose what to save.","Continue"){
                            desk.link(owner,kind){url->runCatching{uri.openUri(url)}.onFailure{desk.status="No browser could open this sign-in."}}
                        }
                    }){Text("Connect")}
                }
                Minor(kind.scope)
                if(prior!=null){
                    val count=view.rows.count{it.kind==kind}
                    Minor(prior.account.shortName+"  ·  "+count+" saved",Modifier.padding(top=9.dp),Leaf)
                    Minor("As of "+whenText(prior.readAt))
                    if(prior.cursor!=null)Minor(if(prior.more)"Partial copy · more available" else "Showing the first eight pages",color=Clay)
                    Row(Modifier.horizontalScroll(rememberScrollState())){
                        TextButton(enabled=canRead,onClick={desk.sync(owner,prior.account,prior)}){Text("Refresh")}
                        if(prior.more)TextButton(enabled=canRead,onClick={desk.sync(owner,prior.account,prior,true)}){Text("Load more")}
                        TextButton(enabled=idle,onClick={
                            prompt=ConfirmCopy("Remove "+kind.title+"?","This clears its saved records for this profile. It leaves the Google connection in Composio.","Remove"){
                                desk.run("Removing…",{desk.cache.detach(owner,prior);""}){desk.status="Local copy removed."}
                            }
                        }){Text("Remove",color=Clay)}
                    }
                }
                for(a in possible){
                    TextButton(enabled=canRead,onClick={
                        val warning=if(prior!=null)" This replaces the other account’s saved copy." else ""
                        prompt=ConfirmCopy("Save "+kind.title+" records?",a.shortName+"\n\n"+kind.scope+". Tally stores a searchable copy here. Nothing goes to the chat model during refresh."+warning,"Save a copy"){
                            desk.sync(owner,a,prior)
                        }
                    }){Text("Use "+a.shortName)}
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color=Rule)
            }
            Minor("Refresh is manual. Saved copies can be incomplete or out of date. Sign-in may grant Composio wider permissions. Manage or revoke them in Composio or Google.",Modifier.padding(vertical=12.dp))
            TextButton(enabled=idle,onClick={replace=true}){Text("Replace key or user ID")}
            TextButton(enabled=idle,onClick={
                prompt=ConfirmCopy("Forget this connection?","Clear this profile’s key and all saved Google records. Existing letters and Agenda stay. Revoke access separately in Composio or Google.","Forget"){
                    desk.run("Forgetting connection…",{desk.cache.forget(owner);""}){desk.status="Connection removed from this profile."}
                }
            }){Text("Forget connection",color=Clay)}
        }
        TextButton(enabled=idle,onClick=onBrowse){Text("Browse saved records")}
        Spacer(Modifier.height(18.dp))
    }
    prompt?.let{p->AlertDialog(onDismissRequest={prompt=null},containerColor=Paper,
        title={Text(p.heading,fontFamily=Serif)},text={Text(p.text)},
        confirmButton={TextButton(onClick={prompt=null;p.action()}){Text(p.button)}},
        dismissButton={TextButton(onClick={prompt=null}){Text("Cancel")}})}
}
