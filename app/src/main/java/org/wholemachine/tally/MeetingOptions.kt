package org.wholemachine.tally

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*

@Composable fun <T> OptionLine(items:List<T>,choice:T,title:(T)->String,onChoose:(T)->Unit) {
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        items.forEach{v->
            FilterChip(v==choice,{onChoose(v)},label={Text(title(v),fontSize=13.sp)},
                colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
        }
    }
}

@Composable private fun RateAndFocus(rate:Initiative,scope:FocusPolicy,change:(Initiative,FocusPolicy)->Unit){
    Spacer(Modifier.height(14.dp))
    Label("Initiative")
    OptionLine(Initiative.entries,rate,{it.title}){change(it,scope)}
    Minor(when(rate){
        Initiative.AUTO->"Follow the invitation and the pace of the conversation."
        Initiative.RESERVED->"Wait for a direct question or an important turning point."
        Initiative.BALANCED->"Offer a thought when it changes the discussion."
        Initiative.OUTSPOKEN->"Look for more openings. Yield when somebody speaks."
    })
    Spacer(Modifier.height(16.dp))
    Label("Topic focus")
    OptionLine(FocusPolicy.entries,scope,{it.title}){change(rate,it)}
    Minor(when(scope){
        FocusPolicy.AUTO->"Treat “focus on” as a preference and “only interrupt about” as a limit."
        FocusPolicy.PREFER->"Give the topic extra weight. Allow an important detour."
        FocusPolicy.STRICT->"Only contribute about an item on the watch list."
    })
}
@Composable fun MeetingOptions(vm:HomeModel){
    val app=vm.app
    val b=vm.book?:return
    var saved by rememberSaveable(b.id){mutableStateOf(app.meetingDefaults(b.id).packed)}
    val opts=MeetingDefaults.read(saved)
    val required=buildList{
        add(Manifest.permission.RECORD_AUDIO)
        if(Build.VERSION.SDK_INT>=33)add(Manifest.permission.POST_NOTIFICATIONS)
    }
    fun missing()=required.filter{app.checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}
    var ask by remember{mutableStateOf(missing())}
    val grant=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){ask=missing()}
    LifecycleResumeEffect(b.id){ask=missing();onPauseOrDispose{}}
    Column(Modifier.fillMaxSize()){
        Header("Meeting preferences",vm::closePage)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=14.dp)){
            Label("For "+b.displayName)
            Spacer(Modifier.height(7.dp))
            Text("A seat at the table",fontFamily=Serif,fontSize=26.sp,color=Ink)
            Spacer(Modifier.height(5.dp))
            Minor("Invite Tally in your own words. You’ll see the plan before you start.")
            ChoiceRow("Hear invitations in chat","With chat open, listen locally for Hey Tally. After a match Deepgram gets your words and a short lead-in. Your AI provider may interpret any wake request for a fee. Nearby voices can trigger it.",
                opts.listen,app.allows(Module.INVITES) || opts.listen){saved=opts.copy(listen=it).packed}
            if(!app.allows(Module.HOT) || !app.allows(Module.INVITES))Minor("Check Wake words and Meeting invitations in Circuit breakers.",color=Clay)
            if(vm.latest?.deepgram!=true)Minor("Add a Deepgram key in Voice & JEV for hands-free use.",color=Clay)
            if(ask.isNotEmpty()){
                TextButton(onClick={grant.launch(ask.toTypedArray())}){Text("Check mic and notification access")}
            }
            HorizontalDivider(Modifier.padding(vertical=14.dp),color=Rule)
            Label("Participation")
            OptionLine(Participation.entries,opts.role,{it.title}){saved=opts.copy(role=it).packed}
            Minor(when(opts.role){
                Participation.AUTO->"Follow your words. “Chime in when you want” leaves the audience open."
                Participation.LISTEN->"Keep captions without automatic suggestions."
                Participation.WHISPER->"Show suggestions privately on the screen."
                Participation.JOIN->"Propose speaking to the group. Each meeting needs separate approval."
            })
            if(opts.role==Participation.AUTO){
                Spacer(Modifier.height(12.dp))
                Text("If the audience is unclear",fontSize=15.sp,fontWeight=FontWeight.Medium,color=Ink)
                OptionLine(listOf(Participation.WHISPER,Participation.JOIN),opts.fallback,{it.title}){saved=opts.copy(fallback=it).packed}
            }
            RateAndFocus(opts.initiative,opts.scope){i,f->saved=opts.copy(initiative=i,scope=f).packed}
            Spacer(Modifier.height(17.dp))
            Minor("Join uses Deepgram speech and a JEV check before speaking. If that service fails, subsequent suggestions stay on screen. Private requests take precedence.")
            Spacer(Modifier.height(12.dp))
        }
        Box(Modifier.padding(horizontal=edge,vertical=12.dp)){
            MainButton("Save meeting preferences",true,false){
                app.meetingPrefs().edit().putString(b.id,opts.packed).apply()
                vm.quietCamera=false
                vm.page=Page.CHAT
                vm.info="Meeting preferences saved."
            }
        }
    }
}

@Composable fun PlanCard(b:Brief,roomReady:Boolean,change:(Brief)->Unit){
    val p=b.plan
    var more by remember{mutableStateOf(false)}
    val actual=if(b.mode==MeetingMode.CAPTIONS)Participation.LISTEN else p.role
    Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(15.dp)){
        Text("For this meeting",fontFamily=Serif,color=Leaf,fontSize=20.sp)
        OptionLine(listOf(Participation.LISTEN,Participation.WHISPER,Participation.JOIN),actual,{it.title}){
            change(b.copy(mode=if(it==Participation.LISTEN)MeetingMode.CAPTIONS else MeetingMode.CUES,
                plan=p.copy(role=it,roomConsent=false)))
        }
        Minor(when{
            actual==Participation.LISTEN->"Captions only. No AI suggestions."
            actual==Participation.WHISPER->"Private suggestions on your screen."
            !roomReady->"Screen only for now. Join needs JEV, Deepgram, Use JEV to spot clues and the Room speech switch."
            else->"Tally can speak after you authorize this meeting."
        },color=Leaf)
        if(b.focus.isNotBlank())Text(b.focus,Modifier.padding(top=9.dp),fontFamily=Serif,fontSize=17.sp,color=Ink)
        TextButton(onClick={more=!more},contentPadding=PaddingValues(horizontal=0.dp)){
            Text(if(more)"Hide details" else p.initiative.title+" initiative · "+p.scope.title+" focus",fontSize=13.sp)
        }
        if(more){
            if(p.instruction.isNotBlank())Minor("“"+p.instruction+"”")
            RateAndFocus(p.initiative,p.scope){i,f->change(b.copy(plan=p.copy(initiative=i,scope=f)))}
        }
    }
}
