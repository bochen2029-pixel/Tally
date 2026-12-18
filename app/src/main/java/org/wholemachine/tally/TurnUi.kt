package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay

@Composable fun TurnSettings(vm:HomeModel,opts:ReplySettings,update:(ReplySettings)->Unit){
    val name=vm.book?.displayName ?: "Tally"
    val enabled=vm.app.allows(Module.TURNS)
    Spacer(Modifier.height(22.dp))
    HorizontalDivider(color=Rule)
    Spacer(Modifier.height(18.dp))
    Label("After you send")
    Text("Room for quiet",Modifier.padding(top=6.dp),fontFamily=Serif,fontSize=25.sp,color=Ink)
    Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
        Text("Let "+name+" choose",Modifier.weight(1f).padding(end=6.dp),fontWeight=FontWeight.Medium,color=Ink,fontSize=16.sp)
        Switch(opts.chooseTurn,{update(opts.copy(chooseTurn=it,checkTurn=it && opts.checkTurn,later=it && opts.later))},enabled=enabled,
            modifier=Modifier.semantics{contentDescription="Let the profile choose"})
    }
    Minor(when {
        !enabled ->"Turn taking is off in Circuit breakers."
        !opts.chooseTurn ->"Expect a reply each time. Turn this on for pauses and quiet endings in text chat."
        else ->"A separate paid decision can choose to answer now, wait 15–60 seconds or leave a note unanswered. Direct questions normally go straight through."
    })
    LaterSetting(vm,opts,update)
    if(opts.chooseTurn && enabled){
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(15.dp)){
            Text("You can always ask",color=Leaf,fontFamily=Serif,fontSize=20.sp)
            Spacer(Modifier.height(6.dp))
            Minor("Tap Answer now on the latest quiet message. Typing stops a short wait; a letter by post still comes. Delayed answers arrive in writing, even if you leave the app.")
            Spacer(Modifier.height(9.dp))
            Minor("“No reply needed” on its own stays here until you ask for an answer.")
        }
        val canJudge=vm.latest?.jev==true && vm.app.allows(Module.TURN_CHECK)
        Row(Modifier.fillMaxWidth().padding(top=12.dp),verticalAlignment=Alignment.CenterVertically){
            Text("Ask JEV before a pause",fontWeight=FontWeight.Medium,fontSize=15.sp,color=Ink,modifier=Modifier.weight(1f))
            Switch(opts.checkTurn,{update(opts.copy(checkTurn=it))},enabled=canJudge || opts.checkTurn,
                modifier=Modifier.semantics{contentDescription="Ask JEV before a pause"})
        }
        Minor(if(canJudge)"Only a proposed pause sends the message and up to two earlier exchanges to TypeSafe. If the check fails, Tally replies normally."
            else "Optional. Add a TypeSafe key and allow JEV · turn taking in Circuit breakers.")
    }
}

@Composable fun PauseReceipt(vm:HomeModel,e:Exchange,latest:Boolean,free:Boolean,working:Boolean) {
    val note=e.pause ?:return
    if(note.move==Move.LATER){LaterReceipt(vm,e,note,latest,free,working);return}
    var details by remember{mutableStateOf(false)}
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(note.live,latest){
        while(note.live && latest && now<note.due+1000){delay(500);now=System.currentTimeMillis()}
    }
    val active=latest && note.live && vm.app.allows(Module.TURNS)
    val text=when {
        working ->"Writing a reply…"
        note.basis==Basis.REQUEST -> "No reply requested"
        (!latest || note.state==PauseState.CONTINUED) && note.move==Move.WAIT -> "Wait ended"
        !latest || note.state==PauseState.CONTINUED -> "Left unanswered"
        note.state==PauseState.HELD || (note.live && !active) ->"Return paused"
        !active -> "No reply planned"
        now>=note.due ->"Reply due"
        else -> "Waiting · "+((note.due-now+999)/1000)+" s"
    }
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End){
        Row(Modifier.clickable{details=true}.padding(vertical=5.dp,horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            Icon(if(active)Icons.Outlined.Schedule else Icons.Outlined.PauseCircle,null,Modifier.size(16.dp),tint=Clay)
            Text(text,Modifier.padding(horizontal=7.dp),color=Muted,fontSize=13.sp)
            Icon(Icons.Outlined.Info,null,Modifier.size(15.dp),tint=Muted)
        }
        if(latest && !working && vm.book?.queued.isNullOrEmpty()){
            Row(verticalAlignment=Alignment.CenterVertically){
                if(active)TextButton(enabled=free,onClick=vm::stopWaiting){Text("Cancel return")}
                FilledTonalButton(onClick={vm.answerNow(e.id)},enabled=free,
                    colors=ButtonDefaults.filledTonalButtonColors(containerColor=Tint,contentColor=Leaf)) {
                    Text("Answer now")
                }
            }
        }
    }
    if(details)AlertDialog(onDismissRequest={details=false},title={Text("About this pause",fontFamily=Serif)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Text(note.basis.label)
            Spacer(Modifier.height(13.dp))
            Minor(when {
                note.basis==Basis.REQUEST->"Matched on this phone. No timing request was made."
                note.checked->"A separate timing decision was confirmed by JEV."
                else->"A separate timing decision was made through your AI provider."
            })
            Minor(whenText(note.at),Modifier.padding(top=6.dp))
            Spacer(Modifier.height(12.dp))
            Minor(when{
                active ->"On Android 12 and later the return comes on time; battery saver can still delay it. If the conversation changes, the timer stops. A return over 15 minutes late is paused."
                !latest ->"The conversation moved on. No reply is queued for this message."
                else ->"No automatic reply is queued. You can keep writing."
            })
        }
    },confirmButton={TextButton(onClick={details=false}){Text("Close")}})
}
