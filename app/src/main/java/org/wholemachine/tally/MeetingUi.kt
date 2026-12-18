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

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver

private val recordingRed=Color(0xffc44529)
// The brief being prepared outlives rotation and process death. Room consent is asked again at each start.
internal val briefSaver=listSaver<Brief,Any>({b->listOf(b.title,b.name,b.focus,b.notes,b.mode.name,b.judge,b.kbps,
    b.plan.role.name,b.plan.initiative.name,b.plan.scope.name,b.plan.instruction)},{v->
    Brief(v[0] as String,v[1] as String,v[2] as String,v[3] as String,MeetingMode.valueOf(v[4] as String),v[5] as Boolean,v[6] as Int,
        MeetingPlan(Participation.valueOf(v[7] as String),Initiative.valueOf(v[8] as String),FocusPolicy.valueOf(v[9] as String),v[10] as String))})
@Composable fun MeetingStrip(vm:HomeModel,s:MeetingState) {
    Row(Modifier.fillMaxWidth().background(Tint).clickable {vm.page=Page.MEET}
        .padding(horizontal=18.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically) {
        Dot(s)
        Text(if(s.paused)"Meeting paused" else "Recording · "+clockMark(s.ms),
            Modifier.weight(1f).padding(horizontal=10.dp),color=Ink,fontWeight=FontWeight.SemiBold)
        Text("Open ›",color=Leaf)
    }
}
@Composable private fun Dot(s:MeetingState) {
    Box(Modifier.size(12.dp).background(if(s.paused || s.closing)Muted else recordingRed,CircleShape))
}
@Composable fun MeetingPage(vm:HomeModel) {
    val state by vm.app.meeting.collectAsState()
    val tick by vm.app.meetingChange.collectAsState()
    val book=vm.book!!.id
    var rows by remember{mutableStateOf(emptyList<Session>())}
    var showing by rememberSaveable{mutableStateOf("")}
    var past by rememberSaveable{mutableStateOf(false)}
    var last by rememberSaveable{mutableStateOf("")}
    var config by rememberSaveable(book,stateSaver=briefSaver){mutableStateOf(invitationBrief(vm.app,book,vm.meetingSeed,vm.meetingInvite,vm.latest?.jev==true))}
    var error by remember{mutableStateOf<String?>(null)}
    DisposableEffect(book){
        onDispose {
            if(vm.app.voice.value.mode==VoiceService.ONCE)
                vm.app.stopService(android.content.Intent(vm.app,VoiceService::class.java))
        }
    }
    LaunchedEffect(tick,book,state.active) {
        if(!state.active){
            runCatching { withContext(Dispatchers.IO){vm.app.meetings.inventory(book)} }
                .onSuccess {rows=it}
                .onFailure{ error="Couldn’t load meeting history. Your chat is still available." }
            val saved=state.stoppedId
            if(saved!=null && last!=saved && rows.any{it.id==saved}) {
                last=saved
                vm.app.meeting.value=MeetingState()
                // An invitation that arrived after that recording stopped keeps its plan in front.
                // The recording waits in History.
                if(vm.meetingInvite==null && vm.meetingSeed.isEmpty()){
                    config=invitationBrief(vm.app,book,"",null,vm.latest?.jev==true)
                    showing=saved
                }
            }
            state.problem?.let{ vm.info=it }
        }
        // The plan is in the recording now, so the invitation it came from is spent.
        else {vm.meetingInvite=null;vm.meetingSeed=""}
    }
    fun back(){
        if(showing.isNotEmpty()) {showing="";past=true}
        else if(past)past=false
        else {vm.meetingSeed="";vm.meetingInvite=null;vm.closePage()}
    }
    BackHandler { if(state.active)vm.page=Page.CHAT else back() }
    val chosen=rows.firstOrNull{it.id==showing}
    when {
        state.active -> LiveMeeting(vm,state)
        chosen!=null -> ReviewMeeting(vm,chosen,::back)
        past -> Column(Modifier.fillMaxSize()) {
            Header("Past meetings",::back)
            Box(Modifier.padding(horizontal=edge)){
                Options("Search recordings","Search captions or turn on recall in chat",Icons.Outlined.Search){vm.archiveRefs=""}
            }
            LazyColumn(Modifier.padding(horizontal=edge),contentPadding=PaddingValues(vertical=18.dp)) {
                if(rows.isEmpty())item{Minor("Finished recordings will appear here.")}
                items(rows,key={it.id}){s->
                    Options(s.brief.title,whenText(s.started)+"  ·  "+clockMark(s.duration)+if(s.status=="interrupted")"  ·  Interrupted" else "",Icons.Outlined.GraphicEq){showing=s.id}
                    HorizontalDivider(color=Rule)
                }
            }
        }
        else -> MeetingSetup(vm,config,{config=it},::back,{past=true},error)
    }
}

@Composable private fun MeetingSetup(vm:HomeModel,b:Brief,update:(Brief)->Unit,back:()->Unit,history:()->Unit,error:String?) {
    val app=vm.app
    val snap=vm.latest!!
    val voice by app.voice.collectAsState()
    val dictation=rememberMicrophone(vm)
    var confirm by remember{mutableStateOf(false)}
    var confirmed by remember{mutableStateOf(false)}
    var roomConsent by remember{mutableStateOf(false)}
    var writingBrief by remember{mutableStateOf(false)}
    if(writingBrief)ChangeBrief(vm,Session("",vm.book!!.id,0,b,0,"setup"),false,b.plan.instruction,
        end={writingBrief=false}){proposal->update(proposal);writingBrief=false}
    val captions=snap.deepgram && app.allows(Module.INPUT)
    val coach=captions && snap.keySet && app.allows(Module.PROMPTER)
    val judge=coach && snap.jev && app.allows(Module.WATCH)
    val wantsRoom=b.mode==MeetingMode.CUES && b.plan.role==Participation.JOIN
    val roomReady=judge && b.judge && app.allows(Module.ROOM) && captions
    val proposeRoom=wantsRoom && roomReady
    val missingFocus=b.mode==MeetingMode.CUES && b.plan.scope==FocusPolicy.STRICT && b.focus.isBlank()
    val canStart=!missingFocus && when(b.mode){MeetingMode.AUDIO->true;MeetingMode.CAPTIONS->captions;MeetingMode.CUES->coach}
    fun start(){
        if(app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            vm.problem="Microphone access is off. Allow it before starting a meeting.";return
        }
        if(!app.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()){
            vm.problem="Allow notifications to keep the recording indicator and Stop control available.";return
        }
        val title=b.title.trim().ifBlank{"Meeting · "+whenText(System.currentTimeMillis())}
        val plan=if(proposeRoom && roomConsent)b.plan.copy(roomConsent=true) else
            b.plan.copy(role=if(b.mode==MeetingMode.CUES)Participation.WHISPER else Participation.LISTEN,roomConsent=false)
        runCatching { MeetingService.launch(app,b.copy(title=title,judge=b.mode==MeetingMode.CUES && judge && b.judge,plan=plan)) }
            .onFailure{vm.problem="Couldn’t start recording. Check the microphone and try again."}
    }
    val permissions=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){start()}
    fun check(){
        val names=mutableListOf(Manifest.permission.RECORD_AUDIO)
        if(Build.VERSION.SDK_INT>=33)names+=Manifest.permission.POST_NOTIFICATIONS
        if(names.all{app.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})start() else permissions.launch(names.toTypedArray())
    }
    LaunchedEffect(voice) {
        if(voice.draft!=null && voice.book==vm.book?.id && voice.status=="Transcribed"){
            update(b.copy(focus=listOfNotNull(b.focus,voice.draft).filter{it.isNotBlank()}.joinToString("\n").take(750)))
            app.voice.value=VoiceState()
        }
    }
    Column(Modifier.fillMaxSize()) {
        Header("Meetings",back) {
            TextButton(onClick=history,enabled=voice.mode.isEmpty()){Icon(Icons.Outlined.History,null,Modifier.size(19.dp));Text("  History")}
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)) {
            error?.let{Minor(it,color=Clay)}
            Text(if(b.plan.instruction.isBlank())"A seat at the table" else "What I heard",fontFamily=Serif,color=Ink,fontSize=25.sp,lineHeight=30.sp)
            Spacer(Modifier.height(6.dp))
            if(b.plan.instruction.isBlank())Minor("Record the room or give Tally a role in the conversation.")
            else Minor(if(vm.meetingInvite?.local==true)"Local interpretation. Check the focus before starting." else "Review the focus and who should hear Tally.")
            if(b.mode!=MeetingMode.AUDIO)PlanCard(b,roomReady,update)
            if(app.allows(Module.INVITES))TextButton(onClick={writingBrief=true},contentPadding=PaddingValues(horizontal=0.dp)){
                Icon(Icons.Outlined.EditNote,null)
                Text(if(b.plan.instruction.isBlank())" Write an invitation" else " Revise invitation")
            }
            Spacer(Modifier.height(17.dp))
            OutlinedTextField(b.title,{if(it.length<=95)update(b.copy(title=it))},shape=fieldShape,colors=lineColors(),
                modifier=Modifier.fillMaxWidth(),label={Text("Meeting name · optional")},singleLine=true)
            Spacer(Modifier.height(15.dp))
            Label("What to keep")
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                listOf("MP3","Captions","Prompter").forEachIndexed{ i,word->
                    val item=MeetingMode.entries[i]
                    FilterChip(selected=b.mode==item,onClick={update(b.copy(mode=item,judge=judge,
                        plan=b.plan.copy(role=when(item){
                            MeetingMode.CAPTIONS->Participation.LISTEN
                            MeetingMode.CUES->if(b.plan.role==Participation.LISTEN)Participation.WHISPER else b.plan.role
                            else->b.plan.role
                        },roomConsent=false)))},
                        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Tint,selectedLabelColor=Leaf),
                        label={Text(word)},modifier=Modifier.heightIn(min=47.dp))
                }
            }
            Minor(when(b.mode) {
                MeetingMode.AUDIO -> "Local MP3 only. No cloud calls from this meeting."
                MeetingMode.CAPTIONS -> "Local MP3 plus a live transcript from Deepgram."
                MeetingMode.CUES -> if(proposeRoom)"Captions with optional spoken contributions." else "Recording, captions and private screen cues."
            })
            if(missingFocus)Minor("Add a topic below for strict focus.",color=Clay)
            else if(!canStart) {
                Spacer(Modifier.height(10.dp))
                Minor(if(!app.allows(Module.INPUT)|| (b.mode==MeetingMode.CUES && !app.allows(Module.PROMPTER)))"Check Circuit breakers for disabled features."
                    else "Add a Deepgram key in Voice & JEV. Prompter also needs your AI key.",color=Clay)
                TextButton(onClick=vm::toSettings){Text("Open settings")}
            }
            if(b.mode==MeetingMode.CUES) {
                Spacer(Modifier.height(17.dp))
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("What should I listen for?",color=Ink,fontFamily=Serif,fontSize=20.sp,modifier=Modifier.weight(1f))
                    if(captions && voice.mode.isEmpty())Action(Icons.Outlined.MicNone,"Dictate focus"){dictation(VoiceService.ONCE)}
                }
                if(voice.mode.isNotEmpty() || voice.status.isNotBlank())VoiceBanner(vm,voice)
                Minor("Up to three priorities, one per line. Leave blank to listen for questions and decisions.")
                Spacer(Modifier.height(7.dp))
                OutlinedTextField(b.focus,{if(it.length<=750 && it.lines().size<=3)update(b.copy(focus=it))},shape=fieldShape,
                    modifier=Modifier.fillMaxWidth().testTag("focus"),colors=lineColors(),minLines=3,maxLines=6,
                    placeholder={Text("What is the offer?\nWhen do they need an answer?\nWho makes the decision?",fontSize=14.sp,lineHeight=21.sp,color=Muted)})
                Spacer(Modifier.height(9.dp))
                OutlinedTextField(b.name,{if(it.length<=60)update(b.copy(name=it))},shape=fieldShape,colors=lineColors(),
                    modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text("Your name in the room · optional")})
                Spacer(Modifier.height(9.dp))
                OutlinedTextField(b.notes,{if(it.length<=1600)update(b.copy(notes=it))},shape=fieldShape,colors=lineColors(),
                    modifier=Modifier.fillMaxWidth(),minLines=2,maxLines=5,label={Text("Facts Tally may use · optional")})
                if(judge)Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Use JEV to spot clues",color=Ink,modifier=Modifier.weight(1f))
                    Switch(checked=b.judge,onCheckedChange={update(b.copy(judge=it))})
                }
                Spacer(Modifier.height(7.dp))
                Minor("One microphone. A name helps with direct questions. Speaker identity is uncertain. Up to 96 live AI checks and 360 JEV checks per session.")
            }
            Spacer(Modifier.height(20.dp))
            Label("Recording quality")
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp)){
                listOf(32,48,64).forEach { k-> FilterChip(selected=b.kbps==k,onClick={update(b.copy(kbps=k))},
                    colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Tint,selectedLabelColor=Leaf),
                    label={Text("$k kbps")}) }
            }
            Minor("About "+(b.kbps*45/100.0)+" MB per hour · 4 hours maximum")
            Spacer(Modifier.height(6.dp))
        }
        Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
            MainButton("Review and start",canStart && voice.mode.isEmpty() && error==null,false){confirmed=false;roomConsent=false;confirm=true}
        }
    }
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("Before recording",fontFamily=Serif)},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            if(b.mode!=MeetingMode.AUDIO){
                Text(if(proposeRoom)"Join · room audio requested" else if(b.mode==MeetingMode.CUES)"Whisper · screen only" else "Listen · captions only",fontWeight=FontWeight.SemiBold,color=Leaf)
                if(b.focus.isNotBlank()) Text(b.focus,Modifier.padding(top=5.dp),fontFamily=Serif)
                Spacer(Modifier.height(12.dp))
            }
            Text("Tally records the room microphone to a local MP3 until stopped, even if you leave this screen.")
            Spacer(Modifier.height(12.dp))
            Text(when(b.mode) {
                MeetingMode.AUDIO->"No audio or transcript will be sent to a provider."
                MeetingMode.CAPTIONS->"Deepgram receives the audio for live transcription."
                MeetingMode.CUES->"Deepgram receives audio. Your AI provider receives the brief and selected transcript passages."+
                    (if(b.judge && judge)" TypeSafe JEV receives the focus, name and recent transcript." else "")+
                    " Usage costs apply. Suggestions can be wrong."
            })
            if(proposeRoom){
                Minor("Room remarks use current meeting speech and focus only. Deepgram receives the words to speak. JEV checks timing. Audio may be picked up by the mic. Leave unchecked for screen only.",Modifier.padding(top=10.dp))
                Row(Modifier.clickable{roomConsent=!roomConsent},verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked=roomConsent,onCheckedChange={roomConsent=it},modifier=Modifier.testTag("room-consent"))
                    Text("Allow Tally to speak to everyone this meeting",fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                }
            }
            Row(Modifier.padding(top=13.dp).clickable{confirmed=!confirmed},verticalAlignment=Alignment.CenterVertically) {
                Checkbox(checked=confirmed,onCheckedChange={confirmed=it},modifier=Modifier.testTag("consent"))
                Text("Everyone agrees to this recording and the services selected.",fontWeight=FontWeight.SemiBold,fontSize=14.sp)
            }
        }},
        confirmButton={Button(onClick={confirm=false;check()},enabled=confirmed){Text("Start recording")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Cancel")}})
}
