package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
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

@Composable private fun RecordCard(row:RecordItem,number:Int?=null,selected:Boolean=false,
    whole:Boolean=false,choose:(()->Unit)?=null,todo:(()->Unit)?=null){
    var expanded by remember(row.fingerprint){mutableStateOf(false)}
    val uri=LocalUriHandler.current
    var linkFailed by remember{mutableStateOf(false)}
    Column(Modifier.fillMaxWidth().clip(fieldShape).background(if(selected)Tint else Sheet)
        .border(1.dp,if(selected)Leaf else Rule,fieldShape)
        .clickable{if(choose!=null)choose() else expanded=!expanded}.padding(14.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            val image=when(row.kind){
                RecordSource.MAIL->Icons.Outlined.MailOutline
                RecordSource.CALENDAR->Icons.Outlined.CalendarToday
                else->Icons.Outlined.CheckCircleOutline
            }
            Icon(image,null,Modifier.size(16.dp),tint=Leaf)
            val prefix=if(number!=null)"[$number] " else ""
            Text(prefix+row.kind.title,Modifier.padding(start=6.dp).weight(1f),fontSize=13.sp,
                color=Leaf,fontWeight=FontWeight.SemiBold)
            Text(row.state,color=if(row.state in listOf("Tentative","Invitation","Declined"))Clay else Muted,fontSize=13.sp)
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(row.title,color=Ink,fontFamily=Serif,fontSize=20.sp,lineHeight=25.sp,
                modifier=Modifier.weight(1f),maxLines=if(whole || expanded)20 else 2,overflow=TextOverflow.Ellipsis)
            if(choose!=null)Checkbox(selected,null,modifier=Modifier.padding(start=8.dp),
                colors=CheckboxDefaults.colors(checkedColor=Leaf,checkmarkColor=OnLeaf,uncheckedColor=Muted))
        }
        if(row.stamp().isNotEmpty())Minor(row.stamp(),Modifier.padding(top=4.dp))
        if(row.people.isNotEmpty())Minor(row.people,Modifier.padding(top=3.dp))
        if(row.detail.isNotBlank())Text(row.detail,Modifier.padding(top=7.dp),fontSize=14.sp,lineHeight=20.sp,color=Ink,
            maxLines=if(whole || expanded)40 else 2,overflow=TextOverflow.Ellipsis)
        if(!whole && (row.kind!=RecordSource.LOCAL || row.title.length>70)){
            Row(Modifier.horizontalScroll(rememberScrollState())){
                TextButton(onClick={expanded=!expanded}){Text(if(expanded)"Less" else "Details")}
                if(expanded && row.link.isNotEmpty())TextButton(onClick={
                    runCatching{uri.openUri(row.link)}.onFailure{linkFailed=true}
                }){Text("Open original")}
                if(expanded && todo!=null && row.kind!=RecordSource.LOCAL)TextButton(onClick=todo){Text("Make to-do")}
            }
            if(linkFailed)Minor("Couldn’t open that link.",color=Clay)
        }
    }
}

@Composable fun RecordsDialog(vm:HomeModel,window:RecordWindow,close:()->Unit){
    val app=vm.app
    val scope=rememberCoroutineScope()
    val desk=remember{RecordDesk(app,window.book,scope)}
    val voice by app.voice.collectAsState()
    val receipt=window.refs.isNotBlank()
    var setup by remember{mutableStateOf(window.setup)}
    var review by remember{mutableStateOf(false)}
    var query by remember{mutableStateOf(if(vm.page==Page.CHAT)vm.draft else "")}
    var question by remember{mutableStateOf(vm.draft)}
    var suggested by remember{mutableStateOf("")}
    var chosen by remember{mutableStateOf(emptyList<RecordItem>())}
    var filter by remember{mutableStateOf<RecordSource?>(null)}
    var proposal by remember{mutableStateOf<String?>(null)}
    val route=vm.latest?.routes?.active
    val view=desk.shelf
    val busy=desk.busy.isNotEmpty()
    val canAsk=route!=null && voice.mode.isEmpty() && vm.playing==null && !app.meeting.value.active &&
        vm.book?.pending==null && vm.book?.queued?.isEmpty()==true && vm.photo==null && !vm.busy && !vm.sending &&
        app.delayedTurn.value==null && (vm.page!=Page.SETTINGS || (vm.key.isBlank() && vm.route==route &&
        vm.prompt==vm.book?.prompt && vm.profileName==vm.book?.name))
    fun back(){
        when{
            busy->desk.cancel()
            review->review=false
            setup && !window.setup->{setup=false;desk.status=""}
            !setup && window.setup->{setup=true;desk.status=""}
            else->close()
        }
    }
    LaunchedEffect(Unit){desk.reload()}
    DisposableEffect(Unit){onDispose{desk.cancel()}}
    LaunchedEffect(view){if(view!=null)chosen=chosen.filter{it in view.rows}}
    Dialog(onDismissRequest={back()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        val keyboard=LocalSoftwareKeyboardController.current
        val focus=LocalFocusManager.current
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()){
            Header(when{receipt->"My sources";setup->"Connected records";review->"Review sources";else->"My records"},::back){
                if(!setup && !receipt && !review)Action(Icons.Outlined.Tune,"Manage connections",!busy){
                    keyboard?.hide();desk.status="";setup=true
                }
            }
            if(busy || desk.status.isNotEmpty()){
                Row(Modifier.fillMaxWidth().background(Tint).padding(horizontal=edge,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                    Minor(if(busy)desk.busy else desk.status,Modifier.weight(1f),if(desk.failed)Clay else Leaf)
                    TextButton(onClick={if(busy)desk.cancel() else desk.status=""}){Text(if(busy)"Stop" else "OK")}
                }
            }
            when{
                view==null->if(!busy)TextButton(onClick={desk.reload()}){Text("Try again")}
                receipt->{
                    // A mail that was only read since is still the record the reply used, as Check again treats it.
                    val used=remember(view,window.refs){window.refs.split('|').map{citedRecord(view.rows,it)}}
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(edge),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Minor("Records used for this reply. A changed or removed record stays out of this view.")
                        used.forEachIndexed{i,row->
                            if(row==null)Minor("["+(i+1)+"] Changed or no longer saved.",color=Clay)
                            else RecordCard(row,i+1)
                        }
                    }
                }
                setup->ConnectionPage(desk,view){desk.status="";setup=false}
                review->{
                    val typed=vm.latest?.typed==true && app.allows(Module.OUTPUT)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(edge),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Label("One reply · "+route?.host?.label.orEmpty())
                        Minor("Send the text below with your usual chat context to "+route?.host?.label.orEmpty()+
                            " ("+runCatching{route?.base()?.host}.getOrNull().orEmpty()+"). The answer stays in your letter history."+
                            if(typed)" Automatic playback also sends the reply to Deepgram." else "")
                        OutlinedTextField(question,{question=it.take(MAX_LETTER)},Modifier.fillMaxWidth().testTag("record-question"),
                            maxLines=6,shape=fieldShape,colors=lineColors(),label={Text("Your question")})
                        for((i,row) in chosen.withIndex())RecordCard(row,i+1,whole=true)
                        Minor("Only these excerpts are attached. No web search or account changes.")
                    }
                    Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
                        MainButton("Ask with "+chosen.size+if(chosen.size==1)" record" else " records",
                            !busy && canAsk && question.isNotBlank() && chosen.isNotEmpty(),false){
                            vm.askRecords(question.trim(),RecordSelection(window.book,requireNotNull(route),chosen))
                        }
                    }
                }
                else->{
                    val index=remember(view){RecordIndex(view.rows)}
                    val matches=remember(index,query,filter){index.find(query,filter)}
                    val list=rememberLazyListState()
                    val partial=view.streams.any{it.cursor!=null}
                    LaunchedEffect(query,filter){list.scrollToItem(0)}
                    Column(Modifier.padding(horizontal=edge)){
                        OutlinedTextField(query,{query=it.take(1000)},Modifier.fillMaxWidth().padding(top=12.dp).testTag("record-query"),
                            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                            keyboardActions=KeyboardActions(onSearch={focus.clearFocus();keyboard?.hide()}),
                            shape=fieldShape,colors=lineColors(),placeholder={Text("Subject, person or question")},
                            leadingIcon={Icon(Icons.Outlined.Search,null)},maxLines=3,
                            trailingIcon={if(query.isNotEmpty())Action(Icons.Outlined.Close,"Clear search"){query=""}})
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            for(k in listOf(null)+RecordSource.entries){
                                FilterChip(filter==k,{filter=k},label={Text(k?.title ?:"All")},
                                    colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
                            }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Minor(matches.size.toString()+" results · "+if(partial)"Partial copies" else "On this phone",Modifier.weight(1f))
                            if(view.streams.isNotEmpty() && app.allows(Module.CONNECTED)){
                                TextButton(enabled=!busy,onClick={keyboard?.hide();desk.refreshAll(requireNotNull(view.owner),view.streams)}){Text("Refresh")}
                            }else TextButton(onClick={keyboard?.hide();setup=true}){Text("Connections")}
                        }
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("record-results"),state=list,contentPadding=PaddingValues(start=edge,end=edge,bottom=14.dp),
                        verticalArrangement=Arrangement.spacedBy(10.dp)){
                        if(view.streams.isNotEmpty())item{
                            val date=view.streams.minOf{it.readAt}
                            Minor("Oldest refresh · "+whenText(date)+if(partial)"\nLoad more in Connections." else "")
                        }
                        if(matches.isEmpty())item{
                            Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(18.dp)){
                                Text(if(view.rows.isEmpty())"Your saved sources" else "No matches here",fontFamily=Serif,fontSize=22.sp,color=Ink)
                                Minor(if(view.rows.isEmpty())"Connect a Google source or add a to-do in Agenda. A refresh saves a copy for offline search."
                                    else "Try a name or a shorter subject. Search only covers the records saved here.",Modifier.padding(top=8.dp))
                                TextButton(onClick={keyboard?.hide();setup=true}){Text("Manage connections")}
                            }
                        }
                        items(matches,key={it.fingerprint}){row->
                            RecordCard(row,selected=row in chosen,choose={
                                focus.clearFocus();keyboard?.hide()
                                if(row in chosen)chosen=chosen-row
                                else if(chosen.size<5)chosen=chosen+row
                                else {desk.status="Choose up to five records.";desk.failed=true}
                            },todo=if(app.allows(Module.SCHEDULE)){{proposal=row.title}} else null)
                        }
                    }
                    HorizontalDivider(color=Rule)
                    Column(Modifier.padding(horizontal=edge,vertical=9.dp)){
                        if(chosen.isNotEmpty()){
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Minor(if(canAsk)"Selected · "+chosen.size+" of 5" else "Finish any open turn, settings or attachment first.",Modifier.weight(1f))
                                TextButton(onClick={chosen=emptyList()}){Text("Clear selection")}
                            }
                            MainButton("Review with Tally",!busy && canAsk){
                                // A question Tally suggested follows a new search. One you wrote stays.
                                if(question.isBlank() || question==suggested){
                                    question=if(query.isNotBlank() && (query.contains('?') || recordQuestion(query)))query
                                        else "What do these records tell us"+(if(query.isBlank())"" else " about "+query)+"?"
                                    suggested=question
                                }
                                review=true
                            }
                        }else{
                            Minor("Choose up to five records. Searching here stays on your phone.")
                            if(vm.page==Page.CHAT && recordQuestion(vm.draft) && canAsk)
                                TextButton(enabled=!busy,onClick={close();vm.send()}){Text("Send my question without records")}
                        }
                    }
                }
            }
        }
    }
    proposal?.let{title->
        AlertDialog(onDismissRequest={proposal=null},containerColor=Paper,title={Text("Add to Agenda?",fontFamily=Serif)},
            text={Column{
                Minor("Save this as a local to-do and a tape entry. Google stays unchanged.")
                OutlinedTextField(title,{proposal=it.take(240)},Modifier.fillMaxWidth().padding(top=10.dp).testTag("local-title"),
                    label={Text("To-do")},colors=lineColors(),shape=fieldShape)
            }},
            confirmButton={TextButton(enabled=title.isNotBlank() && !busy && !vm.busy,onClick={
                proposal=null
                desk.run("Adding…",{
                    val p=Plan.manual(window.book,title,null,"todo")
                    if(app.tape.agenda(window.book).none{it.mode=="todo" && it.state=="open" && it.topic.equals(p.topic,true)}){
                        if(!app.tape.add(p))throw RequestIssue("Couldn’t save that to-do.")
                        app.changed()
                        "Added to Agenda."
                    }else "This to-do is already open in Agenda."
                }){desk.status=it}
            }){Text("Add to Agenda")}},
            dismissButton={TextButton(onClick={proposal=null}){Text("Cancel")}})
    }
}
