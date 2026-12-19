package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.*

@Composable fun Setup(vm:HomeModel) {
    val ctx=LocalContext.current
    val first=vm.page==Page.START
    val editing=vm.page==Page.SETTINGS
    val historical=vm.newWay!=null
    // A connection is saved (a profile of another time can write without one, Era.kt).
    val has=vm.latest?.routes?.active!=null
    var reveal by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf(false) }
    var switching by remember{mutableStateOf(false)}
    val route=vm.route
    val old=vm.latest?.routes?.active
    val saved=vm.latest?.routes?.saved?.any{it.sameDestination(route)}==true
    val focus=LocalFocusManager.current
    Column(Modifier.fillMaxSize()) {
        if(!first) Header(if(editing) "Settings" else "New correspondence",vm::closePage)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge)) {
            if(first) {
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Mark(Modifier.size(36.dp),motion=if(vm.app.allows(Module.MOTION))Motion.REST else Motion.STILL)
                    Spacer(Modifier.width(10.dp))
                    Text("Tally",fontSize=36.sp,fontFamily=Serif,color=Ink,letterSpacing=(-1.3).sp)
                }
                Spacer(Modifier.height(21.dp))
                Landscape(Modifier.fillMaxWidth().height(136.dp))
                Spacer(Modifier.height(23.dp))
                Text("A voice of your own",color=Ink,fontSize=28.sp,lineHeight=34.sp,fontFamily=Serif,letterSpacing=(-.65).sp)
                Spacer(Modifier.height(6.dp))
                Text("Keep Tally’s voice or write a different one. You can change it anytime.",color=Muted,fontSize=15.sp,lineHeight=21.sp)
                TextButton(onClick={vm.page=Page.BACKUP},contentPadding=PaddingValues(0.dp)){Text("Restore from a copy",color=Clay)}
            } else {
                Spacer(Modifier.height(16.dp))
                Minor(if(editing && historical)"This is a Y2K correspondence. Your other chats keep their own provider." else if(editing) "Your key works across correspondences. Changes to the prompt apply to this one only."
                    else "Start with an empty history. You can still return to this conversation in your library.")
                Spacer(Modifier.height(15.dp))
                OutlinedTextField(vm.profileName,{v->if(v.length<=36 && v.none{it.isISOControl()})vm.profileName=v},
                    label={Text("Profile name · optional")},placeholder={Text("Tally")},singleLine=true,
                    colors=lineColors(),shape=fieldShape,modifier=Modifier.fillMaxWidth().testTag("profileName"))
                Spacer(Modifier.height(5.dp))
                Minor("This name stays on your phone. Write who they are in the system prompt.")
            }
            if(!editing)Features.all.forEach{f->key(f.id){f.NewBookRows(vm)}}
            if(historical)Y2kKey(vm)
            else if(editing || !has || first) {
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("AI provider key",fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=Ink)
                    Spacer(Modifier.weight(1f))
                    if(saved && vm.key.isBlank()) Text("Saved",color=Leaf,fontSize=13.sp)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value=vm.key,onValueChange=vm::updatedKey,modifier=Modifier.fillMaxWidth().testTag("key")
                    .semantics{contentDescription="AI provider key"},colors=lineColors(),shape=fieldShape,
                    singleLine=true,enabled=!vm.busy,placeholder={Text(if(saved)"Enter a replacement key" else "Paste your key",color=Muted)},
                    leadingIcon={Icon(Icons.Outlined.Key,null,tint=Muted,modifier=Modifier.size(21.dp))},
                    trailingIcon={Action(if(reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        if(reveal)"Hide key" else "Show key"){reveal=!reveal}},
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false,imeAction=ImeAction.Done),
                    keyboardActions=KeyboardActions(onDone={focus.clearFocus()}),
                    visualTransformation=if(reveal) VisualTransformation.None else PasswordVisualTransformation())
                ConnectionCard(vm)
            }
            Spacer(Modifier.height(19.dp))
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("System prompt",fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=Ink)
                Spacer(Modifier.weight(1f))
                Text(if(vm.prompt==vm.seed || historical && vm.prompt==y2kVoice(vm.seed))"Tally original" else "Custom",fontSize=12.sp,color=Muted)
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.fillMaxWidth().clip(fieldShape).background(Sheet).border(1.dp,Rule,fieldShape)
                .clickable(enabled=!vm.busy){focus.clearFocus();vm.editPrompt()}.padding(horizontal=16.dp,vertical=14.dp).testTag("prompt")) {
                Text(vm.prompt.ifBlank{"Write a system prompt"},maxLines=3,overflow=TextOverflow.Ellipsis,
                    fontFamily=Serif,color=Ink,fontSize=16.sp,lineHeight=23.sp)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Edit,null,tint=Clay,modifier=Modifier.size(16.dp))
                    Text("Edit prompt",color=Clay,modifier=Modifier.padding(start=6.dp),fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                }
            }
            Spacer(Modifier.height(18.dp))
            if(historical){
                Minor("General Reasoning · Relic Y2K · 128K context",color=Leaf)
                Minor("Ask Tally to look something up, or tap the globe for one letter. She can search only the web of 1999.")
                if(editing){
                    if(vm.app.allows(Module.MEMORY))Options("Memory","Earlier letters in this chat",Icons.Outlined.Bookmarks){vm.openMemory()}
                    Options("View context","Check the system prompt and letters sent to Relic",Icons.Outlined.Notes){vm.preview()}
                    Options("Usage","Relic and archive requests",Icons.Outlined.DataUsage){vm.page=Page.USAGE}
                    Options("Circuit breakers","Y2K and other feature switches",Icons.Outlined.Tune){vm.page=Page.CONTROLS}
                    Options("Keep a copy",lastCopyNote(vm.app),Icons.Outlined.Backup){vm.page=Page.BACKUP}
                }
            }else{
            Minor(route.host.label+" · "+(runCatching{route.base().host}.getOrNull() ?: "Set an endpoint"),color=Leaf)
            Spacer(Modifier.height(3.dp))
            Minor("Your chosen provider receives the prompt, selected conversation and any photo you send. Usage charges apply.")
            if (editing) {
                Spacer(Modifier.height(21.dp))
                HorizontalDivider(color=Rule)
                Spacer(Modifier.height(18.dp))
                Label("On this phone")
                if(vm.app.allows(Module.STYLE) || vm.app.allows(Module.REVIEW) || vm.app.allows(Module.TIMING) || vm.app.allows(Module.TURNS))Options("Reply style",
                    (if(vm.app.allows(Module.STYLE))vm.book?.replies?.length?.title else "Original").orEmpty()+" · Timing and optional JEV review",
                    Icons.Outlined.Forum){if(!vm.busy && !vm.sending)vm.page=Page.REPLIES}
                if(vm.app.allows(Module.PHOTO))Options("Hands-free photos",
                    if(vm.app.findAllowed(vm.book!!.id) && vm.app.allows(Module.LOCATE) && vm.latest?.jev==true)"Automatic close-ups on" else "Named shots wait for Find · Set up close-ups",
                    Icons.Outlined.PhotoCamera){vm.page=Page.PHOTO_SETUP}
                if((vm.app.allows(Module.SEARCH) || vm.app.allows(Module.FETCH)) && vm.app.era(vm.book!!.id)==null){
                    val access=vm.app.webAccess(vm.book!!.id)
                    val hasDirect=vm.latest?.routes?.saved?.any{it.host==ModelHost.DEEPSEEK}==true
                    Options("Web access",when{
                        !hasDirect->"Set up a direct DeepSeek key"
                        !access.search && !access.fetch->"Key saved · Search and page reading off"
                        else->listOfNotNull(if(access.search)"Search on" else null,if(access.fetch)"Read on" else null,if(access.auto)"Auto" else null,if(access.auto && access.jev)"JEV "+access.threshold+"%" else null).joinToString(" · ")
                    },Icons.Outlined.Language){vm.webSettings=true}
                }
                if(vm.app.allows(Module.MEMORY))Options("Memory",
                    if(vm.book?.memory?.enabled==true)"Long memory on · inspect earlier letters" else "Choose what this profile can recall",
                    Icons.Outlined.Bookmarks){vm.openMemory()}
                // The features' own rows, together (Kernel, connected records, meetings), those of the profile's (Era.kt).
                Features.inBook(vm.app,vm.book?.id).forEach{f->key(f.id){f.SettingsRows(vm)}}
                Options("Keep a copy",lastCopyNote(vm.app),Icons.Outlined.Backup){vm.page=Page.BACKUP}
                Options("Usage","Calls and data by service on this phone",Icons.Outlined.DataUsage){vm.page=Page.USAGE}
                Options("Quiet hours and budget",quietNote(vm.app),Icons.Outlined.Bedtime){vm.page=Page.QUIET}
                Options("Circuit breakers","Text only and individual feature switches",Icons.Outlined.Tune){vm.page=Page.CONTROLS}
                if(!vm.app.switches.plain)Options("Voice & JEV","Deepgram, Hey Tally and optional checks",Icons.Outlined.Mic){vm.page=Page.VOICE}
                Options((vm.book?.displayName ?:"Tally")+"’s world","What the app tells "+(vm.book?.displayName ?:"Tally")+" around each letter",Icons.Outlined.Landscape){vm.page=Page.WORLD}
                Options("View context","See the words selected for the next reply",Icons.Outlined.Notes){vm.preview()}
                Options("Check tape","Verify the local sequence and hashes",Icons.Outlined.FactCheck){vm.verify()}
                if(vm.latest?.routes?.saved?.isNotEmpty()==true || vm.latest?.locked==true) Options("Remove all provider keys","Keep your writing and pause automatic letters",Icons.Outlined.KeyOff){forget=true}
                Spacer(Modifier.height(12.dp))
                SelectionContainer { Text("Tally "+ctx.packageManager.getPackageInfo(ctx.packageName,0).versionName+"\n"+route.model,fontSize=12.sp,lineHeight=18.sp,fontFamily=FontFamily.Monospace,color=Muted) }
            }
            }
            Spacer(Modifier.height(18.dp))
        }
        Box(Modifier.padding(horizontal=edge,vertical=14.dp)) {
            MainButton(if(first)"Begin" else if(editing)"Save changes" else "Start writing",!vm.busy && !vm.sending,next=!editing){
                focus.clearFocus()
                // A new book begun another way, with no key typed, keeps the connection as it is (HomeModel.newWay).
                val way=vm.newWay
                val issue=if(way==null)vm.providerProblem() else null
                if(issue!=null)vm.problem=issue
                else if(way==null && ((old!=null && !old.sameDestination(route)) || (route.host.origin.isEmpty() && (vm.key.isNotBlank() || old==null)) || vm.checksModel()))switching=true
                else vm.saveSettings()
            }
        }
    }
    if(vm.webSettings && editing)WebPanel(vm){vm.webSettings=false}
    if(switching)ConnectDialog(vm,route){switching=false}
    if(forget) AlertDialog(onDismissRequest={forget=false},title={Text("Remove all provider keys?")},text={Text("Letters and prompts stay on this phone. Automatic letters pause. Voice and JEV keys stay separate.")},
        confirmButton={TextButton(onClick={forget=false;vm.clearKey()}){Text("Remove")}},
        dismissButton={TextButton(onClick={forget=false}){Text("Cancel")}})
}

@Composable fun Options(title:String,description:String,image:androidx.compose.ui.graphics.vector.ImageVector,block:()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=block).padding(vertical=15.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Icon(image,null,modifier=Modifier.size(22.dp),tint=Leaf)
        Column(Modifier.weight(1f).padding(horizontal=14.dp)) {
            Text(title,color=Ink,fontWeight=FontWeight.Medium,fontSize=16.sp)
            Minor(description)
        }
        Icon(Icons.Outlined.ChevronRight,null,tint=Muted)
    }
}

@Composable fun EditPrompt(vm:HomeModel) {
    var local by vm::promptEdit
    var history by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val old=if(vm.returnTo==Page.SETTINGS) vm.book?.versions.orEmpty() else emptyList()
    Column(Modifier.fillMaxSize()) {
        Header("System prompt",vm::closePage) {
            if(old.size>1)Action(Icons.Outlined.History,"Versions"){history=true}
            TextButton(enabled=local.isNotBlank() && local.length<=MAX_PROMPT,onClick={ vm.prompt=local;vm.closePage() }) {Text("Done")}
        }
        TextField(value=local,onValueChange={local=it},modifier=Modifier.fillMaxWidth().weight(1f).testTag("fullPrompt"),
            textStyle=TextStyle(fontFamily=Serif,fontSize=18.sp,lineHeight=28.sp,color=Ink),placeholder={Text("Write in your own words…")},
            colors=TextFieldDefaults.colors(focusedContainerColor=Paper,unfocusedContainerColor=Paper,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent))
        HorizontalDivider(color=Rule)
        // The features' tools for the prompt being written (Try a voice).
        if(vm.newWay==null)Features.all.forEach{f->key(f.id){f.PromptTools(vm)}}
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp), verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={local=""}) { Text("Clear") }
            TextButton(onClick={confirm=true}, enabled=local!=vm.seed) { Text("Restore Tally") }
            Spacer(Modifier.weight(1f))
            Minor(if(local.length>MAX_PROMPT)"Too long" else local.length.toString()+" characters",color=if(local.length>MAX_PROMPT) Clay else Muted)
        }
    }
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("Restore Tally’s voice?")},text={Text("This replaces the draft in this editor.")},
        confirmButton={TextButton(onClick={local=vm.seed;confirm=false}){Text("Restore")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Cancel")}})
    if(history) AlertDialog(onDismissRequest={history=false},title={Text("Load a revision")},text={
        LazyColumn(Modifier.heightIn(max=400.dp)) {
            items(old.reversed()) { item ->
                Text(item,maxLines=3,overflow=TextOverflow.Ellipsis,modifier=Modifier.clickable{local=item;history=false}.padding(vertical=12.dp))
                HorizontalDivider(color=Rule)
            }
        }
    },confirmButton={ TextButton(onClick={history=false}){ Text("Close") } })
}

@Composable fun Library(vm:HomeModel) {
    Column(Modifier.fillMaxSize()){
        Header("Library",vm::closePage)
        LazyColumn(Modifier.weight(1f).padding(horizontal=edge)) {
            item {
                Spacer(Modifier.height(19.dp)); Label("Profiles")
                Spacer(Modifier.height(9.dp))
                Minor("Each profile has its own prompt, letters and memory.")
                Y2kFeature.LibraryRows(vm)
                // The features' rows, in the registry's order (Features.all), those of the open profile's (Era.kt).
                Features.inBook(vm.app,vm.book?.id).filterNot{it==Y2kFeature}.forEach{f->key(f.id){f.LibraryRows(vm)}}
                if(vm.app.allows(Module.MEMORY))Options("Memory","Review the open profile",Icons.Outlined.Bookmarks){vm.openMemory()}
                Spacer(Modifier.height(15.dp))
            }
            items(vm.latest!!.editions,key={it.id}) { b ->
                val here=b.id==vm.book?.id
                Row(Modifier.fillMaxWidth().clickable(enabled=!vm.busy){vm.switch(b.id)}.padding(vertical=16.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end=8.dp)) {
                        Text(b.name.ifBlank{b.label.ifBlank{"Photo"}},color=Ink,maxLines=2,fontFamily=Serif,fontSize=19.sp,lineHeight=24.sp,overflow=TextOverflow.Ellipsis)
                        if(b.name.isNotBlank())Text(b.label.ifBlank{"Photo"},color=Muted,maxLines=1,fontSize=14.sp,overflow=TextOverflow.Ellipsis)
                        Spacer(Modifier.height(5.dp))
                        val profileEra=remember(b.id){vm.app.era(b.id)}
                        Minor((if(profileEra!=null)"Y2K · " else "")+profileEra.shownDay(b.started)+"   ·   "+b.count+if(b.count==1)" reply" else " replies")
                    }
                    if(here)Icon(Icons.Outlined.CheckCircle,"Open",tint=Leaf)
                }
                HorizontalDivider(color=Rule)
            }
        }
        Box(Modifier.padding(horizontal=edge,vertical=12.dp)) {
            MainButton("New correspondence",!vm.busy,action=vm::newBook)
        }
    }
}

@Composable fun Preview(vm:HomeModel) {
    Column(Modifier.fillMaxSize()){
        Header("Next context",vm::closePage)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(edge)) {
            Minor("Based on your saved prompt and current draft. The headings below stay on this phone. Earlier pairs appear before recent letters.")
            Spacer(Modifier.height(9.dp))
            if(vm.previewReasons.isEmpty())Minor("No older letters added.",color=Leaf)
            else for(hit in vm.previewReasons) {
                val row=vm.book?.letters?.firstOrNull{it.id==hit.source} ?:continue
                Minor(vm.app.era(vm.book!!.id).shownDay(row.posted)+" · "+hit.reason.explanation,color=Leaf)
            }
            Spacer(Modifier.height(16.dp)); HorizontalDivider(color=Rule); Spacer(Modifier.height(17.dp))
            SelectionContainer { Text(vm.inspect,color=Ink,fontSize=15.sp,lineHeight=23.sp) }
        }
    }
}
