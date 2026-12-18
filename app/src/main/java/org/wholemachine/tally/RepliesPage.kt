package org.wholemachine.tally

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

private val samples=listOf(
    "Just sit with that a second. I don’t need advice.",
    "Help me weigh the trade-offs of staying open all night.",
    "Really?",
    "Describe the station in exactly two lines.",
    "What would the night shift call the cat?"
)

@Composable private fun ModeChip(label:String,selected:Boolean,enabled:Boolean=true,onClick:()->Unit){
    FilterChip(selected,onClick,label={Text(label,fontSize=13.sp)},enabled=enabled,
        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))
}

@Composable private fun Permission(label:String,description:String,enabled:Boolean,on:Boolean,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end=12.dp)){
            Text(label,fontSize=16.sp,fontWeight=FontWeight.Medium,color=Ink)
            Minor(description,Modifier.padding(top=4.dp))
        }
        Switch(on,change,enabled=enabled,modifier=Modifier.semantics{contentDescription=label})
    }
}
@Composable fun RepliesPage(vm:HomeModel) {
    val book=vm.book ?:return
    val snap=vm.latest ?:return
    val app=vm.app
    var packed by rememberSaveable(book.id){mutableStateOf(book.replies.packed)}
    val opts=remember(packed){ReplySettings.read(packed)}
    fun update(value:ReplySettings){packed=value.packed}
    val styleOn=app.allows(Module.STYLE)
    val reviewOn=app.allows(Module.REVIEW)
    val canReview=reviewOn && snap.jev
    val memory=book.memory.enabled && app.allows(Module.MEMORY)
    var sample by rememberSaveable{mutableIntStateOf(0)}
    var confirm by remember{mutableStateOf(false)}
    var confirmTurns by remember{mutableStateOf(false)}
    val decision=remember(opts.length,sample,book.id,styleOn){
        chooseStyle(book,Frame(book.prompt,emptyList(),samples[sample],0),
            if(styleOn)opts.length else LengthMode.ORIGINAL)
    }
    val initial=book.replies
    val more=opts.review!=ReviewMode.OFF && (initial.review!=opts.review || (!initial.speech && opts.speech) ||
        (!initial.weak && opts.weak) || opts.threshold<initial.threshold)
    val chosen=if(canReview)opts else opts.copy(review=if(opts.review==ReviewMode.OFF)ReviewMode.OFF else initial.review)
    fun save(){
        if(chosen.chooseTurn && (!initial.chooseTurn || (chosen.checkTurn && !initial.checkTurn) || (chosen.later && !initial.later)))confirmTurns=true
        else vm.saveReplySettings(chosen)
    }
    Column(Modifier.fillMaxSize()){
        Header("Reply style",vm::closePage)
        Column(Modifier.verticalScroll(rememberScrollState()).weight(1f).padding(horizontal=edge,vertical=18.dp)){
            Label("Length · "+book.displayName)
            Spacer(Modifier.height(7.dp))
            Text("How much to say",fontFamily=Serif,color=Ink,fontSize=26.sp)
            FlowRow(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                LengthMode.entries.forEach { m ->
                    ModeChip(m.title,opts.length==m,styleOn){update(opts.copy(length=m))}
                }
            }
            Minor(if(!styleOn)"Reply length is off in Circuit breakers." else when(opts.length){
                LengthMode.AUTO -> "A quick answer, a little company or room to explore. Your message gets the last word."
                LengthMode.BRIEF -> "Prefer short replies. You can still ask for more detail."
                LengthMode.DETAILED -> "Give an idea room to develop. You can still ask for one line."
                LengthMode.ORIGINAL -> "Let your saved prompt and the conversation set the length. No style cue is added."
            })
            Spacer(Modifier.height(17.dp))
            Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(16.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Mark(Modifier.size(21.dp),gap=Tint)
                    Spacer(Modifier.width(9.dp))
                    Text("Try the setting",color=Leaf,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
                }
                Spacer(Modifier.height(12.dp))
                Text("“"+samples[sample]+"”",fontFamily=Serif,fontSize=18.sp,lineHeight=24.sp,color=Ink)
                Spacer(Modifier.height(14.dp))
                Text(decision.pace.title,fontWeight=FontWeight.SemiBold,color=Leaf,fontSize=15.sp)
                Minor(decision.pace.cue.ifEmpty {decision.reason},Modifier.padding(top=3.dp))
                TextButton(onClick={sample=(sample+1)%samples.size},contentPadding=PaddingValues(horizontal=0.dp)){
                    Text("Next example");Icon(Icons.Outlined.Refresh,null,Modifier.padding(start=6.dp).size(17.dp))
                }
            }
            Spacer(Modifier.height(11.dp))
            Minor("Examples run on this phone. When needed, a short cue goes before your message for one request. The saved letter and the system prompt stay unchanged.")
            Spacer(Modifier.height(12.dp))
            Permission("Remove em dashes","Use commas or spaces in replies and speech. Applies to earlier chat too. The original stays on the tape.",
                true,opts.removeEmDashes){update(opts.copy(removeEmDashes=it))}
            Permission("Date letters after a pause",if(!app.allows(Module.DATELINE))"Dates on letters is off in Circuit breakers."
                else "After two hours or a new day, your next letter carries the date and how long ago the last reply was, so "+
                    book.displayName+" knows time has passed. Your saved words stay unchanged. View context shows it.",
                app.allows(Module.DATELINE) || opts.dateline,opts.dateline){update(opts.copy(dateline=it))}
            Spacer(Modifier.height(21.dp))
            HorizontalDivider(color=Rule)
            Spacer(Modifier.height(22.dp))
            Label("Optional · TypeSafe JEV")
            Spacer(Modifier.height(7.dp))
            Text("A second look",fontFamily=Serif,color=Ink,fontSize=26.sp)
            Spacer(Modifier.height(7.dp))
            Minor("Let a separate service check for a missed correction, unwanted advice or an unsupported memory.")
            FlowRow(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                ReviewMode.entries.forEach { m->
                    ModeChip(m.title,opts.review==m,canReview || m==ReviewMode.OFF){update(opts.copy(review=m))}
                }
            }
            if(!canReview)Minor(if(!reviewOn)"JEV · replies is off in Circuit breakers." else
                "Add a TypeSafe JEV key in Voice & JEV to try this. Ordinary replies still work.",color=Clay)
            if(opts.review!=ReviewMode.OFF) {
                Minor(if(opts.review==ReviewMode.OBSERVE)
                    "Replies stream normally. JEV checks the delivered answer in the background. Its recommendation appears here."
                    else "Wait for the complete draft and a verdict before showing or speaking it. One extra paid generation is possible.",color=Leaf)
                if(opts.review==ReviewMode.FIRST){
                    Spacer(Modifier.height(17.dp))
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("Retry threshold",color=Ink,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f))
                        Text(opts.threshold.toString()+"%",fontSize=18.sp,color=Leaf,fontWeight=FontWeight.Bold)
                    }
                    Slider(opts.threshold.toFloat(),{update(opts.copy(threshold=it.roundToInt()))},valueRange=80f..99f,steps=18,
                        enabled=canReview,modifier=Modifier.testTag("threshold"))
                    Minor("Minimum probability of a specific repair. Lower settings may mean more charges.")
                }
                Spacer(Modifier.height(17.dp))
                Text("Time for JEV",color=Ink,fontWeight=FontWeight.Medium)
                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    for(t in listOf(250,750,1500))ModeChip(t.toString()+" ms",opts.deadline==t,canReview){update(opts.copy(deadline=t))}
                }
                Minor("Late or unavailable review leaves the first answer intact. This limit covers the check only.")
                Spacer(Modifier.height(8.dp))
                Permission("Review hands-free turns","Include transcribed chat and replies. Deepgram audio stays separate.",
                    canReview,opts.speech){update(opts.copy(speech=it))}
                Permission("Check one older letter",if(memory)"Include one possible connection missed by ordinary recall." else
                    "Requires long memory for this profile.",canReview && memory,opts.weak){update(opts.copy(weak=it))}
                Minor("JEV receives the current message, draft and selected dialogue as text. No photos, recordings or system prompt. Usage charges may apply.",color=Clay)
            }
            Spacer(Modifier.height(22.dp))
            HorizontalDivider(color=Rule)
            Spacer(Modifier.height(18.dp))
            Label("Text messages")
            Spacer(Modifier.height(6.dp))
            Text("Give me a moment",fontFamily=Serif,fontSize=25.sp,color=Ink)
            FlowRow(Modifier.fillMaxWidth().padding(vertical=5.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                MessageTiming.entries.forEach { m->
                    ModeChip(m.title,opts.timing==m,app.allows(Module.TIMING)){update(opts.copy(timing=m))}
                }
            }
            Minor(if(!app.allows(Module.TIMING))"Message timing is off in Circuit breakers."
                else when(opts.timing) {
                    MessageTiming.INSTANT -> "The arrow sends each message straight away. Photos and hands-free turns always use this timing."
                    MessageTiming.PAUSE -> "Tap + to add each part. After 4 seconds Tally gets them together. An unfinished thought gets 8 seconds. Typing again or leaving chat pauses the countdown."
                    MessageTiming.MANUAL -> "Tap + to add each part. Tap Send now when you’re ready. Nothing goes to the model while the parts are waiting."
                })
            if(app.allows(Module.TIMING)) {
                Spacer(Modifier.height(13.dp))
                Column(Modifier.fillMaxWidth().clip(fieldShape).background(Tint).padding(15.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Icon(Icons.Outlined.Done,null,Modifier.size(17.dp),tint=Leaf)
                        Minor("Saved on this phone",Modifier.padding(start=9.dp),Leaf)
                    }
                    Spacer(Modifier.height(7.dp))
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Icon(Icons.Outlined.DoneAll,null,Modifier.size(17.dp),tint=Leaf)
                        Minor("Read",Modifier.padding(start=9.dp),Leaf)
                    }
                    Spacer(Modifier.height(8.dp))
                    Minor("Two green checks mean a reply started or the model chose to wait or stay quiet. A local request for silence keeps one check.")
                }
            }
            TurnSettings(vm,opts,::update)
            book.lastNote?.let { note ->
                Spacer(Modifier.height(22.dp));HorizontalDivider(color=Rule);Spacer(Modifier.height(18.dp))
                Label("Last reply")
                Text(note.pace.title,Modifier.padding(top=8.dp),color=Ink,fontFamily=Serif,fontSize=21.sp)
                Minor(note.outcome.title,Modifier.padding(top=4.dp))
                note.pick?.let{v->
                    Minor(v.repair.title+" · "+(v.probability*100).roundToInt()+"% option probability",Modifier.padding(top=5.dp),Leaf)
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        HorizontalDivider(color=Rule)
        Box(Modifier.padding(horizontal=edge,vertical=12.dp)) {
            MainButton("Save reply style",!vm.busy && !vm.sending,false) {
                if(more && canReview)confirm=true else save()
            }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},
        title={Text(if(opts.review==ReviewMode.FIRST)"Review before delivery?" else "Observe replies?",fontFamily=Serif)},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Text("TypeSafe JEV can receive your message, the draft and selected earlier text in this profile. Checks use your JEV account.")
            if(opts.weak)Text("An older exchange may also be sent to check a possible memory.",Modifier.padding(top=10.dp))
            if(opts.speech)Text("This includes hands-free transcripts.",Modifier.padding(top=10.dp))
            Text(if(opts.review==ReviewMode.FIRST)"Text and speech wait for review. You allow up to one extra paid model generation per eligible reply."
                else "Observe never rewrites a reply or orders another generation.",Modifier.padding(top=10.dp),fontWeight=FontWeight.SemiBold)
        }},
        confirmButton={TextButton(onClick={confirm=false;save()}){Text(if(opts.review==ReviewMode.FIRST)"Allow one retry" else "Enable observation")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Cancel")}})
    if(confirmTurns)AlertDialog(onDismissRequest={confirmTurns=false},
        title={Text("Allow quiet turns?",fontFamily=Serif)},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Text("For eligible texts, your AI provider can receive a separate paid timing request with your message, part of the saved prompt and up to two earlier exchanges.")
            if(chosen.checkTurn)Text("TypeSafe may also receive the message and those earlier exchanges to check a proposed pause.",Modifier.padding(top=10.dp))
            Text("A delayed reply can use another paid request while the app is closed. On Android 12 and later it comes on time; battery saver or a restart can still delay it. Answer now skips the timing decision.",Modifier.padding(top=12.dp))
            if(chosen.later)Text("Writing back later means that request can come hours after your letter.",Modifier.padding(top=10.dp))
            Text("You can always send a new message. Turn taking can be disabled at any time.",Modifier.padding(top=10.dp),fontWeight=FontWeight.Medium)
        }},
        confirmButton={TextButton(onClick={confirmTurns=false;vm.saveReplySettings(chosen)}){Text("Allow quiet turns")}},
        dismissButton={TextButton(onClick={confirmTurns=false}){Text("Cancel")}})
}
