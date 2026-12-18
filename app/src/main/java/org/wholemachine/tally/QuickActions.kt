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

import android.os.SystemClock
import android.content.Intent
import android.provider.AlarmClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle

data class Shortcut(val seconds:Int=0,val meetingFocus:String?=null,val elapsed:Long=SystemClock.elapsedRealtime(),
                    val photo:PhotoOrder?=null,val profile:String?=null,val invite:Invitation?=null,val go:Boolean=false,val browser:String?=null)

// Only complete, unambiguous imperative phrases may start a clock. Discussing
// a timer, quoting a command, and revising a phrase must not start two alarms.
fun secondsFor(text:String):Int? {
    val s=text.lowercase().trim().trimEnd('.','!','?').replace('-',' ').replace(Regex("\\s+")," ")
    if(Regex("""\b(not|don't|never|if|actually|cancel|or|except)\b""").containsMatchIn(s))return null
    // "Can you please set…" is said as often as "Please can you set…".
    val command=s.removePrefix("please ").removePrefix("can you ").removePrefix("could you ").removePrefix("please ")
        .removeSuffix(" please").trimEnd(',')
    val time=Regex("""^(?:set|start)(?: me)? (?:a )?timer (?:for )?([a-z0-9 ]+) (seconds?|minutes?|hours?)$""").matchEntire(command)
        ?: Regex("""^(?:set|start)(?: me)? (?:an? )?([a-z0-9 ]+) (seconds?|minutes?|hours?) timer$""").matchEntire(command)
        ?: return null
    val digits=listOf("zero","one","two","three","four","five","six","seven","eight","nine","ten","eleven","twelve","thirteen","fourteen","fifteen","sixteen","seventeen","eighteen","nineteen")
    val tens=mapOf("twenty" to 20,"thirty" to 30,"forty" to 40,"fifty" to 50,"sixty" to 60,"seventy" to 70,"eighty" to 80,"ninety" to 90)
    val num=time.groupValues[1]
    val units=time.groupValues[2].first()
    val unit=when(units){'h'->3600L;'m'->60L;else->1L}
    if(num=="half" || num=="half a" || num=="half an")return (unit/2).takeIf{it in 1..86399}?.toInt()
    val words=num.split(" ")
    val count=when {
        num.toIntOrNull()!=null ->num.toInt()
        num=="a" || num=="an" ->1
        num in digits ->digits.indexOf(num)
        num in tens ->tens.getValue(num)
        words.size==2 && words[0] in tens && digits.indexOf(words[1]) in 1..9 ->
            tens.getValue(words[0])+digits.indexOf(words[1])
        else->return null
    }
    val delta=count.toLong()*unit
    return delta.takeIf{it in 1..86399}?.toInt()
}

fun briefFor(s:String):String? {
    val r=Regex("""(?is)^(?:please )?(?:start (?:a )?(?:new )?meeting|start recording|open meeting mode|start meeting mode)(?:[.,!:\s]+(.*))?$""")
        .matchEntire(s.trim()) ?:return null
    return r.groupValues[1].trim().take(750)
}
fun timerIntent(seconds:Int):Intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
    require(seconds in 1..86399)
    putExtra(AlarmClock.EXTRA_LENGTH,seconds)
    putExtra(AlarmClock.EXTRA_MESSAGE,"Tally")
    putExtra(AlarmClock.EXTRA_SKIP_UI,true)
}

@Composable fun Shortcuts(vm:HomeModel) {
    val context=LocalContext.current
    val request by vm.app.command.collectAsStateWithLifecycle(minActiveState=Lifecycle.State.RESUMED)
    val voice by vm.app.voice.collectAsState()
    LaunchedEffect(request,voice.mode,vm.page) {
        val cmd=request?:return@LaunchedEffect
        // Hands-free keeps listening while a Go phrase opens the board: its words go on to Tally as a letter (GoTalk.kt).
        if(vm.page!=Page.CHAT || (voice.mode.isNotBlank() && !cmd.go))return@LaunchedEffect
        if(!vm.app.command.compareAndSet(cmd,null))return@LaunchedEffect
        if(SystemClock.elapsedRealtime()-cmd.elapsed>12000){
            vm.info="Voice request expired. Please repeat it with Tally open."
        } else if(cmd.browser!=null){
            if(cmd.profile==vm.app.visibleChat && cmd.profile==vm.book?.id)vm.openBrowser(cmd.browser)
        } else if(cmd.go){
            if(cmd.profile==vm.app.visibleChat)vm.openGo(cmd.profile)
        } else if(cmd.photo!=null){
            if(cmd.profile==vm.book?.id && cmd.profile==vm.app.visibleChat &&
                vm.app.allows(Module.CAMERA) && !vm.app.meeting.value.active && !vm.busy && !vm.sending) {
                vm.openCamera(cmd.photo)
            } else vm.info="Camera paused. Try again from the open conversation."
        } else if((cmd.meetingFocus!=null || cmd.invite!=null) && vm.app.allows(Module.MEETING)){
            if(cmd.profile!=null && (cmd.profile!=vm.book?.id || cmd.profile!=vm.app.visibleChat))return@LaunchedEffect
            vm.meetingSeed=cmd.meetingFocus.orEmpty()
            vm.meetingInvite=cmd.invite
            vm.page=Page.MEET
        } else if(cmd.seconds>0 && vm.app.allows(Module.CLOCK)) {
            try{
                context.startActivity(timerIntent(cmd.seconds))
                vm.clockEnd=SystemClock.elapsedRealtime()+cmd.seconds*1000L
                vm.info="Timer request sent. Check Clock to confirm."
            }catch (_:Exception) {vm.problem="No compatible Clock app accepted this request. No timer confirmed."}
        }
    }
}

@Composable fun ClockStrip(vm:HomeModel){
    if(!vm.app.allows(Module.CLOCK)||vm.clockEnd<=0L)return
    val ctx=LocalContext.current
    var left by remember(vm.clockEnd){mutableLongStateOf(vm.clockEnd-SystemClock.elapsedRealtime())}
    LaunchedEffect(vm.clockEnd){while(left>0){delay(500);left=vm.clockEnd-SystemClock.elapsedRealtime()}}
    Row(Modifier.fillMaxWidth().background(Tint).padding(start=18.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(Icons.Outlined.Timer,null,Modifier.size(19.dp),tint=Leaf)
        Minor(if(left>0)"Clock request · ~"+clockMark(left+999) else "Check your timer in Clock",Modifier.weight(1f).padding(start=9.dp))
        TextButton(onClick={runCatching{ctx.startActivity(Intent(AlarmClock.ACTION_SHOW_TIMERS))}.onFailure{vm.info="Open the Clock app to check your timer."}}){Text("Clock")}
        Action(Icons.Outlined.Close,"Hide estimate"){vm.clockEnd=0}
    }
}
