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
import androidx.compose.runtime.saveable.rememberSaveable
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

@Composable fun rememberMicrophone(vm:HomeModel):(String)->Unit {
    val ctx=LocalContext.current
    // Kept across rotation: Android's permission prompt can outlast the activity, and its answer starts this mode.
    // Lost, the answer started a dictation of no mode that no Stop button showed for.
    var request by rememberSaveable { mutableStateOf("") }
    var consent by rememberSaveable { mutableStateOf(false) }
    fun launch(mode:String) {
        try { VoiceService.start(ctx,mode) }
        catch (_:Exception){vm.problem="Start the microphone again while Tally is open."}
    }
    val grants=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)launch(request)
        else vm.problem="Microphone access is off. You can still type your letters."
    }
    fun permissions() {
        val toAsk=mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT>=33)toAsk.add(Manifest.permission.POST_NOTIFICATIONS)
        if (toAsk.all{ctx.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED}) launch(request)
        else grants.launch(toAsk.toTypedArray())
    }
    if(consent)AlertDialog(onDismissRequest={consent=false},
        title={Text("Listen for “Hey Tally”?",fontFamily=Serif)},
        text={Text("Wake detection runs on this phone for up to 8 hours, even with the screen off. After a match, the last 0.6 seconds and your next utterance go to Deepgram. False triggers are possible. "+
            (if(vm.latest?.jev==true && vm.app.allows(Module.SPOKEN_CHECK))"JEV checks chat transcripts. " else "")+
            (if(vm.app.allows(Module.CLOCK))"Clear timer commands can start Android Clock with Tally open. " else "")+
            (if(vm.app.allows(Module.CAMERA))"A photo request can open the back camera and take one shot in chat. " else "")+
            (if(vm.app.allows(Module.INVITES))"A possible invitation may use a paid AI call to prepare a meeting. Recording requires confirmation. " else "")+
            (if(vm.latest?.interrupt==true && vm.app.allows(Module.OVERLAP))"Conversation mode streams mic audio to Deepgram during each voice reply and briefly afterwards. Anyone nearby can interrupt. " else "")+
            "Accepted text is sent to your AI provider automatically. Stop in Tally or in the microphone notification.")},
        confirmButton={TextButton(onClick={consent=false;permissions()}){Text("Start listening")}},
        dismissButton={TextButton(onClick={consent=false}){Text("Cancel")}})
    return { mode ->
        vm.stopPhotoListening()
        if (vm.app.voice.value.draft!=null) vm.info="Review the held transcript first."
        else if(mode==VoiceService.HOT && (vm.draft.isNotBlank() || vm.photo!=null || vm.enclosing!=null))vm.info="Finish your draft before starting hands-free."
        else { request=mode; if(mode==VoiceService.HOT)consent=true else permissions() }
    }
}

@Composable fun VoiceBanner(vm:HomeModel,s:VoiceState) {
    val ctx=LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=8.dp).clip(fieldShape).background(Tint).padding(horizontal=13.dp,vertical=5.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Icon(Icons.Outlined.GraphicEq,null,tint=Leaf,modifier=Modifier.size(20.dp))
            Minor(s.status,Modifier.weight(1f).padding(horizontal=8.dp),Ink)
            if(s.capturing)TextButton(onClick={VoiceService.start(ctx,VoiceService.FINISH)}){Text("Finish")}
            // Only the ear's session has a second audio path to cut in on. The open-chat listener answers a recording question without one.
            if(s.mode==VoiceService.HOT && vm.latest?.interrupt==true && vm.app.allows(Module.OVERLAP) && (s.status.startsWith("Reading") || s.status.startsWith("Replying")))
                TextButton(onClick={VoiceService.start(ctx,VoiceService.QUIET)}){Text("Cut in")}
            if(s.mode.isNotEmpty())TextButton(onClick={if(s.mode==VoiceService.PHOTOS)vm.quietCamera=true;VoiceService.start(ctx,VoiceService.STOP)}){Text("Stop")}
            else Action(Icons.Outlined.Close,"Dismiss"){vm.app.voice.value=VoiceState()}
        }
        if(s.hearing.isNotBlank()) {
            Text(s.hearing.takeLast(360),Modifier.padding(bottom=10.dp),color=Ink,fontSize=16.sp,lineHeight=22.sp,
                maxLines=6,overflow=TextOverflow.Ellipsis)
        }
        if(s.draft!=null && vm.page==Page.CHAT) {
            Text(s.draft,color=Ink,maxLines=3,overflow=TextOverflow.Ellipsis)
            if(s.book==vm.book?.id)TextButton(onClick={
                vm.changeDraft(listOf(vm.draft,s.draft).filter{it.isNotBlank()}.joinToString(" "))
                vm.app.voice.value=VoiceState()
            }){Text("Use transcript")}
        }
    }
    LaunchedEffect(s) {
        if(vm.page==Page.CHAT && s.status in setOf("Transcribed","Review records") && s.draft!=null && s.book==vm.book?.id && !vm.sending) {
            vm.changeDraft(listOf(vm.draft,s.draft).filter{it.isNotBlank()}.joinToString(" "))
            vm.app.voice.value=VoiceState()
            if(s.status=="Review records")vm.openRecords()
        }
    }
}
@Composable private fun ServiceKey(name:String,has:Boolean,key:String,update:(String)->Unit,remove:Boolean,toggle:()->Unit) {
    Row(Modifier.heightIn(min=45.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(name,Modifier.weight(1f),fontSize=15.sp,color=Ink,fontWeight=FontWeight.SemiBold)
        if (has)TextButton(onClick=toggle){Text(if(remove)"Undo removal" else "Remove")}
    }
    if (remove) Minor("The saved key will be removed.",color=Clay)
    else OutlinedTextField(key,onValueChange=update,singleLine=true,modifier=Modifier.fillMaxWidth().testTag(name),
        colors=lineColors(),shape=fieldShape,placeholder={Text(if(has)"Saved · paste to replace" else "Optional key",color=Muted)},
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false),visualTransformation=PasswordVisualTransformation())
}
@Composable fun VoiceSettings(vm:HomeModel) {
    val snap=vm.latest!!
    var dg by remember{mutableStateOf("")}
    var j by remember{mutableStateOf("")}
    var spoken by remember{mutableStateOf(snap.speak)}
    var pause by remember{mutableStateOf(snap.pause)}
    var typed by remember{mutableStateOf(snap.typed)}
    var interrupt by remember{mutableStateOf(snap.interrupt)}
    var removeD by remember{mutableStateOf(false)}
    var removeJ by remember{mutableStateOf(false)}
    Column(Modifier.fillMaxSize()) {
        Header("Voice & JEV",vm::closePage)
        Column(Modifier.verticalScroll(rememberScrollState()).weight(1f,false).padding(horizontal=edge)) {
            Spacer(Modifier.height(19.dp))
            Label("Optional services")
            Spacer(Modifier.height(10.dp))
            Text("These services use their own keys and may charge for each request. Text chat works without them.",color=Ink,fontSize=15.sp,lineHeight=21.sp)
            Spacer(Modifier.height(13.dp))
            ServiceKey("Deepgram API key",snap.deepgram,dg,{dg=it},removeD){removeD=!removeD}
            Spacer(Modifier.height(8.dp))
            Minor("The mic streams audio to Nova-3 as you dictate. Tap Finish to keep the draft. Speaker buttons send the selected reply to Aura-2 Thalia. Both use the same Deepgram key.")
            Row(Modifier.fillMaxWidth().padding(top=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Speak replies to typed messages",fontSize=16.sp,color=Ink,modifier=Modifier.weight(1f))
                Switch(checked=typed,onCheckedChange={typed=it},enabled=!removeD && (dg.isNotBlank()||snap.deepgram))
            }
            Minor("Stream replies to typed messages through Aura-2 while the words arrive. This sends reply text to Deepgram and uses speech credits.")
            Spacer(Modifier.height(12.dp))
            ServiceKey("TypeSafe JEV key",snap.jev,j,{j=it},removeJ){removeJ=!removeJ}
            Spacer(Modifier.height(8.dp))
            Minor("JEV checks uncertain interruptions, spoken turns and letters Tally might send first. You can ask it to find an object in a photo or spot clues in a meeting transcript.")
            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color=Rule)
            Spacer(Modifier.height(20.dp))
            Label("Hands-free")
            Spacer(Modifier.height(9.dp))
            Minor("Tap the ear in your conversation. Say “Hey Tally” or “Hi Tally”, then speak. A pause sends the turn. Listening resumes after the reply. The microphone notification has a Stop button.")
            Spacer(Modifier.height(14.dp))
            Text("Pause before sending",color=Ink,fontSize=15.sp)
            Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                listOf("0.9","1.5","2.5").forEach{p->
                    FilterChip(selected=pause==p,onClick={pause=p},label={Text(p+" s")})
                }
            }
            Row(Modifier.fillMaxWidth().padding(top=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Read replies aloud",Modifier.weight(1f),fontSize=16.sp,color=Ink)
                Switch(checked=spoken,onCheckedChange={spoken=it})
            }
            Minor("Use Deepgram Aura-2 Thalia for hands-free replies. Deepgram receives the text and charges for speech. If Thalia is unavailable, the reply stays in writing.")
            if(spoken) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("Conversation mode",Modifier.weight(1f),fontSize=16.sp,color=Ink)
                    Switch(checked=interrupt,onCheckedChange={interrupt=it})
                }
                Minor("Experimental. Interrupt with “wait” or speak again without the wake phrase. Deepgram receives mic audio during hands-free replies and for about 6 seconds afterwards. Nearby voices and speaker echo can trigger a turn. Headphones help.")
            }
            Spacer(Modifier.height(18.dp))
        }
        Box(Modifier.padding(horizontal=edge,vertical=14.dp)) {
            MainButton("Save voice settings",!vm.busy,false) {vm.saveVoice(dg,j,spoken,removeD,removeJ,pause,typed,interrupt)}
        }
    }
}
