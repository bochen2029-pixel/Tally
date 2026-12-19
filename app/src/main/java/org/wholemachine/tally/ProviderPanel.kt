package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.coroutines.*

@Composable fun ConnectionCard(vm:HomeModel){
    val selected=vm.route
    val k=vm.key.trim()
    val known=vm.latest?.routes?.saved.orEmpty().any{it.sameDestination(selected)}
    var open by remember{mutableStateOf(false)}
    val unsure=k.isNotEmpty() && hintFor(k)!=selected.host && !vm.confirmedHost
    // A sign-in token or an admin key gets a plain answer. A format several services share gets a short list.
    val note=if(k.isEmpty())null else notAnApiKey(k,selected.host)
    val choices=if(unsure && note==null)candidatesFor(k) else emptyList()
    val keyboard=LocalSoftwareKeyboardController.current
    if(vm.latest?.locked==true){
        Minor("The phone couldn't unlock the provider keys. Reset them to start again.",color=Clay)
        return
    }
    Row(Modifier.padding(top=9.dp).fillMaxWidth().clip(fieldShape).background(Tint)
        .clickable(enabled=!vm.busy){keyboard?.hide();open=true}
        .semantics{contentDescription="Choose provider and model"}.padding(horizontal=14.dp,vertical=12.dp),
        verticalAlignment=Alignment.CenterVertically){
        Mark(Modifier.size(21.dp),gap=Tint)
        Column(Modifier.weight(1f).padding(horizontal=12.dp)){
            Text(if(note!=null)"Not an API key" else if(unsure)"Choose the provider" else selected.host.label+
                (if(k.isNotBlank() && !vm.confirmedHost)" · Detected" else if(k.isBlank() && known)" · Saved" else ""),
                color=if(unsure || note!=null)Clay else Leaf,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
            Text(if(note!=null)"Paste an API key instead" else if(unsure)"Keys like this come from several services" else selected.model.ifBlank{"Set a model"}+
                (if(selected.effort!="auto")" · "+selected.effort else ""),fontSize=12.sp,
                color=Muted,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.ChevronRight,null,tint=Leaf)
    }
    if(note!=null)Minor(note,Modifier.padding(top=6.dp),Clay)
    if(choices.isNotEmpty()){
        Minor("Which service issued this key?",Modifier.padding(top=8.dp))
        FlowRow(Modifier.fillMaxWidth().padding(top=2.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
            for(host in choices)FilterChip(false,{
                vm.selectedRoute=vm.latest?.routes?.route(host) ?:ModelRoute(host)
                // Azure and Other need an address first, so their choice is made in the panel.
                if(host.origin.isEmpty()){keyboard?.hide();open=true} else vm.confirmedHost=true
            },label={Text(host.label,fontSize=13.sp)},enabled=!vm.busy)
        }
    }
    vm.listingFor?.let{label->
        Minor("Asking "+label+" which models this key can use…",Modifier.padding(top=8.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=6.dp))
    }
    if(open)ProviderPanel(vm){open=false}
}

// The one confirmation before a destination is saved. A key Tally recognized is checked against the model list here.
@Composable fun ConnectDialog(vm:HomeModel,route:ModelRoute,dismiss:()->Unit){
    val check=vm.checksModel()
    val list=runCatching{route.catalog().toString()}.getOrDefault(route.host.label)
    AlertDialog(onDismissRequest=dismiss,title={Text("Use "+route.host.label+"?",fontFamily=Serif)},
        text={Text((if(check)"Tally first sends this key alone to "+list+" to choose a model it can use, with Auto effort. No letter, prompt or photo goes with it. " else "")+
            "All profiles will use "+route.address()+" for future requests, including selected history and enabled background features. Existing letters stay on this phone. Confirm that you trust this destination.")},
        confirmButton={TextButton(onClick={dismiss();vm.saveSettings()}){Text("Save connection")}},
        dismissButton={TextButton(onClick=dismiss){Text("Cancel")}})
}

@Composable private fun ProviderPanel(vm:HomeModel,exit:()->Unit){
    val routes=vm.latest?.routes?:RouteList()
    val scope=rememberCoroutineScope()
    var r by remember{mutableStateOf(vm.route)}
    var working by remember{mutableStateOf(false)}
    var ids by remember{mutableStateOf(emptyList<String>())}
    var levels by remember{mutableStateOf(emptyMap<String,Set<String>>())}
    var status by remember{mutableStateOf("")}
    var picking by remember{mutableStateOf(false)}
    var remove by remember{mutableStateOf(false)}
    var confirm by remember{mutableStateOf(false)}
    val lookup=remember{ModelDirectory(vm.app.client)}
    DisposableEffect(lookup){onDispose{lookup.stop()}}
    val supplied=vm.key.trim()
    val existing=routes.saved.firstOrNull{it.host==r.host}
    val saved=existing?.sameDestination(r)==true
    val warning=hintFor(supplied)?.takeUnless{it==r.host}
    val note=notAnApiKey(supplied,r.host)
    val address=runCatching{r.address()}.getOrNull()
    fun select(next:ModelRoute){
        if(next.host!=r.host || next.endpoint!=r.endpoint || next.protocol!=r.protocol){
            ids=emptyList();status="";levels=emptyMap()
        }
        r=if(next.effort in next.modes())next else next.copy(effort="auto")
    }
    fun lookup(){
        if(working || address==null)return
        working=true;status="Checking the model list…"
        val target=r
        scope.launch {
            try{
                val auth=vm.listAccount(target,supplied)
                val remote=withContext(Dispatchers.IO){lookup.list(auth)}
                ids=remote
                levels=lookup.effortOptions
                val choice=chooseModel(target.host,remote,r.model)
                if(r.model !in remote && (r.model.isBlank() || r.model==r.host.suggested) && choice!=null)
                    select(r.copy(model=choice,effort="auto"))
                status=remote.size.toString()+" models listed. Listing does not test generation."
                picking=true
            }catch(e:CancellationException){throw e}
            catch(e:Exception){status=(e as? RequestIssue)?.human?:"Couldn’t load the list. Enter an ID manually."}
            finally{working=false}
        }
    }
    Dialog(onDismissRequest=exit,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()){
            Header("Provider and model",exit)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=12.dp)){
                Label("AI connection")
                Spacer(Modifier.height(7.dp))
                Text("Who writes back?",fontFamily=Serif,color=Ink,fontSize=26.sp)
                Spacer(Modifier.height(5.dp))
                Minor("Choose a destination for all profiles. No automatic failover.")
                FlowRow(Modifier.fillMaxWidth().padding(top=9.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    for(host in ModelHost.entries.filter{it.offered})FilterChip(r.host==host,{select(routes.route(host))},
                        label={Text(host.label,fontSize=13.sp)},enabled=!working,
                        trailingIcon=if(routes.saved.any{it.host==host}){{Icon(Icons.Outlined.Check,null,Modifier.size(14.dp))}}else null,
                        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color=Rule)
                Spacer(Modifier.height(14.dp))
                if(r.host==ModelHost.CUSTOM){
                    Label("API format")
                    OptionLine(listOf(Wire.CHAT,Wire.RESPONSES,Wire.MESSAGES),r.protocol,{it.title}){if(!working)select(r.copy(protocol=it))}
                }
                if(r.host.origin.isEmpty()){
                    OutlinedTextField(r.endpoint,{select(r.copy(endpoint=it.trim().take(512)))},
                        modifier=Modifier.fillMaxWidth().testTag("api-base"),shape=fieldShape,colors=lineColors(),
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri,autoCorrectEnabled=false),
                        singleLine=true,enabled=!working,label={Text(if(r.host==ModelHost.AZURE)"Azure resource URL" else "HTTPS API base")},
                        placeholder={Text(if(r.host==ModelHost.AZURE)"https://name.openai.azure.com" else "https://api.example.com/v1")})
                    Spacer(Modifier.height(7.dp))
                }
                Text(address ?: "Enter a trusted endpoint",fontSize=14.sp,fontWeight=FontWeight.Medium,color=Leaf)
                Minor(when{
                    note!=null->note
                    warning!=null->"The pasted key looks like "+warning.label+". Clear it before changing providers."
                    supplied.isNotBlank()->"The pasted key will be used here."
                    saved->"A saved key is available here."
                    else->"Paste a new key on the previous screen."
                },Modifier.padding(top=4.dp),if(warning!=null || note!=null)Clay else Muted)
                Spacer(Modifier.height(13.dp))
                OutlinedTextField(r.model,{select(r.copy(model=it.trim().take(190),effort="auto"))},
                    modifier=Modifier.fillMaxWidth().testTag("model-id"),singleLine=true,shape=fieldShape,enabled=!working,
                    colors=lineColors(),keyboardOptions=KeyboardOptions(autoCorrectEnabled=false),
                    label={Text(if(r.host==ModelHost.AZURE)"Deployment name" else "Model ID")})
                if(r.host==ModelHost.AZURE)Minor("Use the deployment name you chose in Azure.",Modifier.padding(top=8.dp))
                else {
                    Row(verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={confirm=true},enabled=!working && warning==null && note==null && r.issue(false)==null &&
                            ((supplied.isNotEmpty() && validKey(supplied)) || (supplied.isBlank() && saved))){Text("List models")}
                        if(ids.isNotEmpty())TextButton(onClick={picking=true}){Text("Choose model")}
                    }
                    Minor(status.ifBlank{"Listing sends just the key to this provider. You can enter an ID directly."})
                }
                if(working)LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=12.dp))
                val modes=r.offeredModes(levels)
                if(modes.size>1){
                    Spacer(Modifier.height(18.dp))
                    Label("Reasoning effort")
                    OptionLine(modes,r.effort,{it.replaceFirstChar{it.titlecase()}}){if(!working)select(r.copy(effort=it))}
                    Minor(if("off" in modes)"Auto keeps the model’s default. Off skips the thinking phase for a quicker start. Higher effort may take longer and cost more."
                        else "Auto lets the provider decide. High effort can increase cost and latency. Short background decisions may use lower effort.")
                }else if(r.host==ModelHost.REFUSELESS && ids.isEmpty()){
                    Minor("List models to see which thinking speeds this model offers.",Modifier.padding(top=8.dp))
                }
                if(existing!=null)TextButton(onClick={remove=true},enabled=!working && !vm.app.meeting.value.active){
                    Text("Remove saved "+r.host.label+" key",color=Clay)
                }
                Spacer(Modifier.height(14.dp))
            }
            Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
                MainButton("Use this provider",!working && r.issue()==null && warning==null && note==null,false){
                    vm.selectedRoute=r;vm.confirmedHost=true;vm.modelChosen=true;exit()
                }
            }
        }
    }
    if(picking)ModelPicker(ids,r.model,{picking=false}){select(r.copy(model=it,effort="auto"));picking=false}
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("List available models?",fontFamily=Serif)},
        text={Text("Send the key to "+address+"/models. No conversation, photo or prompt is included.")},
        confirmButton={TextButton(onClick={confirm=false;lookup()}){Text("List now")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Cancel")}})
    if(remove)AlertDialog(onDismissRequest={remove=false},title={Text("Remove saved key?",fontFamily=Serif)},
        text={Text("This removes the "+r.host.label+" credential from this phone. Removing the active key also pauses automatic letters. Letters remain.")},
        confirmButton={TextButton(onClick={vm.forgetProvider(r.host);exit()}){Text("Remove")}},
        dismissButton={TextButton(onClick={remove=false}){Text("Cancel")}})
}

@Composable private fun ModelPicker(ids:List<String>,current:String,back:()->Unit,choose:(String)->Unit){
    var search by remember{mutableStateOf("")}
    Dialog(onDismissRequest=back,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()){
            Header("Available models",back)
            OutlinedTextField(search,{search=it},Modifier.fillMaxWidth().padding(horizontal=edge),shape=fieldShape,
                colors=lineColors(),singleLine=true,placeholder={Text("Filter by model ID")})
            Minor("Choose a chat model. Access, features and prices vary.",Modifier.padding(horizontal=edge,vertical=12.dp))
            val filtered=ids.filter{it.contains(search.trim(),true)}
            LazyColumn(Modifier.fillMaxWidth().weight(1f)){
                if(filtered.isEmpty())item{Minor("No matches",Modifier.padding(edge))}
                items(filtered,key={it}){id->
                    Row(Modifier.fillMaxWidth().clickable{choose(id)}.padding(horizontal=edge,vertical=16.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Text(id,color=Ink,modifier=Modifier.weight(1f))
                        if(id==current)Icon(Icons.Outlined.Done,"Selected",tint=Leaf)
                    }
                    HorizontalDivider(color=Rule)
                }
            }
        }
    }
}
