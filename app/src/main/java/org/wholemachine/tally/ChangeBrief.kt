package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.coroutines.*

@Composable fun ChangeBrief(vm:HomeModel,session:Session,live:Boolean,initial:String="",end:()->Unit,
                             apply:(Brief)->Unit){
    val app=vm.app
    val state by app.meeting.collectAsState()
    val original=session.brief
    val reader=remember{InvitationReader(app)}
    val scope=rememberCoroutineScope()
    val keyboard=LocalSoftwareKeyboardController.current
    var busy by remember{mutableStateOf(false)}
    var words by remember{mutableStateOf(initial)}
    var message by remember{mutableStateOf("")}
    var proposal by remember{mutableStateOf<Brief?>(null)}
    var hearing by remember{mutableStateOf(false)}
    DisposableEffect(Unit){onDispose{reader.stop()}}
    LaunchedEffect(state.direction){
        // The last sentence can arrive a moment after Finish listening.
        if(live && (hearing || (!busy && proposal==null)) && state.direction.isNotEmpty())words=state.direction
    }
    fun finish(){
        if(hearing)MeetingService.send(app,MeetingService.DONE)
        hearing=false
    }
    LaunchedEffect(hearing){
        if(hearing){delay(15000);finish()}
    }
    fun interpret(){
        keyboard?.hide()
        finish()
        if(busy || words.isBlank())return
        busy=true
        val input=words
        message=""
        scope.launch {
            try{
                val i=withContext(Dispatchers.IO){reader.parse(input,if(live)original.focus else null)}
                if(i==null){
                    message="I couldn’t identify a brief. Try describing what you want me to listen for."
                    return@launch
                }
                val preferences=app.meetingDefaults(session.book)
                val plan=if(live){
                    val old=original.plan
                    old.copy(role=if(i.role==Participation.LISTEN)Participation.LISTEN else Participation.WHISPER,
                        instruction=input,roomConsent=false,
                        scope=if(i.scope==FocusPolicy.AUTO)old.scope else i.scope,
                        initiative=if(i.initiative==Initiative.AUTO)old.initiative else i.initiative)
                }else preferences.resolve(i)
                val focus=i.focus.ifBlank{if(live)original.focus else ""}
                proposal=original.copy(focus=focus,plan=plan,judge=if(live)original.judge else vm.latest?.jev==true,
                    mode=if(plan.role==Participation.LISTEN && !live)MeetingMode.CAPTIONS else MeetingMode.CUES)
                if(i.local)message="Local interpretation. Check the focus before applying."
            }finally{busy=false}
        }
    }
    Dialog(onDismissRequest=end,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()){
            Header(if(live)"Change the brief" else "Invite Tally",end)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(edge)){
                Text(if(live)"What changed?" else "What’s coming up?",fontFamily=Serif,fontSize=25.sp,color=Ink)
                Spacer(Modifier.height(8.dp))
                Minor(if(live)"Spoken remarks are muted. The MP3 and captions continue. Review a change before it takes effect."
                    else "Write as you’d speak. I’ll prepare a plan for you to review.")
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(words,{if(it.length<=2500){words=it;proposal=null}},
                    placeholder={Text(if(live)"Actually, watch the deadline now. Keep this between us."
                        else "I’m heading into a meeting. Watch the order of operations and chime in when useful.")},
                    modifier=Modifier.fillMaxWidth().testTag("invitation"),minLines=3,maxLines=7,
                    colors=lineColors(),shape=fieldShape,enabled=!busy)
                if(live && !state.paused && app.inMeeting(Module.INPUT)){
                    TextButton(enabled=!busy,onClick={
                        if(hearing)finish() else{
                            words="";proposal=null;hearing=true
                            MeetingService.send(app,MeetingService.HEAR)
                        }
                    }){Text(if(hearing)"Finish listening" else "Dictate a change")}
                    if(hearing)Minor("Up to 15 seconds. Nearby voices may be included. This part is recorded but omitted from searchable captions.",color=Clay)
                }
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=12.dp))
                else TextButton(onClick=::interpret,enabled=words.isNotBlank()){Text("Interpret brief")}
                Minor("Uses one AI provider request for these words"+if(live)" and the current focus." else ".")
                if(message.isNotBlank())Minor(message,Modifier.padding(top=10.dp),Clay)
                proposal?.let{p->
                    Spacer(Modifier.height(18.dp))
                    Label("Check the plan")
                    Text(p.plan.role.title+" · "+p.plan.initiative.title+" · "+p.plan.scope.title,
                        color=Leaf,fontSize=16.sp,modifier=Modifier.padding(vertical=9.dp))
                    OutlinedTextField(p.focus,{if(it.length<=750 && it.lines().size<=3)proposal=p.copy(focus=it)},
                        modifier=Modifier.fillMaxWidth(),label={Text("Focus")},shape=fieldShape,colors=lineColors())
                    if(live)Minor("A change cannot turn on room speech. You can resume it separately if you approved Join at the start.",Modifier.padding(top=12.dp))
                }
            }
            val p=proposal
            Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
                MainButton(if(live)"Apply change" else "Use this brief",
                    p!=null && !busy && (p.plan.scope!=FocusPolicy.STRICT || p.focus.isNotBlank()),false){
                    if(p!=null)apply(p)
                }
            }
        }
    }
}
