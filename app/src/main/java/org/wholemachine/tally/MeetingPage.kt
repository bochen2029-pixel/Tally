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

import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect

private val spruce=Color(0xff143e35)
private val milk=Color(0xfffaf8f2)
private val copper=Color(0xffffb492)
fun momentLabel(kind:String)=when(kind){
    "say" ->"Suggested answer"
    "ask" ->"Ask next"
    "note" ->"Worth noting"
    "speak" ->"To the room"
    "mark" ->"Bookmark"
    "line" ->"Transcript"
    "supported" ->"Supported"
    "partial" ->"Partial"
    "open" ->"Still open"
    else ->kind.replaceFirstChar{it.titlecase()}
}

@Composable fun LiveMeeting(vm:HomeModel,s:MeetingState) {
    val app=vm.app
    val view=LocalView.current
    DisposableEffect(view) {
        val before=view.keepScreenOn
        view.keepScreenOn=true
        onDispose {view.keepScreenOn=before}
    }
    fun act(tag:String)=MeetingService.send(app,tag)
    val session=s.session
    LifecycleResumeEffect(session?.id){
        app.visibleMeeting=session?.id
        onPauseOrDispose{
            app.visibleMeeting=null
            if(session?.brief?.plan?.maySpeak==true)act(MeetingService.MUTE)
        }
    }
    val b=s.session?.brief?.let {
        when {
            Module.INPUT in s.disabled -> it.copy(mode=MeetingMode.AUDIO)
            Module.PROMPTER in s.disabled && it.mode==MeetingMode.CUES -> it.copy(mode=MeetingMode.CAPTIONS)
            else -> it
        }
    }
    var selected by remember { mutableStateOf<Moment?>(null) }
    var focus by remember{mutableStateOf(false)}
    if(s.changing && session!=null)ChangeBrief(vm,session,true,end={act(MeetingService.KEEP)}){
        MeetingService.applyDirection(app,session.id,it)
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min=60.dp).padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
            Action(Icons.AutoMirrored.Outlined.ArrowBack,"Back to chat"){vm.page=Page.CHAT}
            Box(Modifier.size(11.dp).background(if(s.paused || s.closing)Muted else Color(0xffc44529),CircleShape))
            Text(when {s.closing ->"Saving";s.paused->"Paused";s.session==null->"Starting";else->"REC"}+"  "+clockMark(s.ms),
                modifier=Modifier.padding(start=9.dp).weight(1f),fontFamily=FontFamily.Monospace,fontWeight=FontWeight.Bold,color=Ink,fontSize=16.sp)
            if(b?.mode==MeetingMode.CUES)Action(Icons.Outlined.Visibility,"Review priorities"){focus=true}
            Action(Icons.Outlined.Tune,"Circuit breakers"){vm.page=Page.CONTROLS}
        }
        HorizontalDivider(color=Rule)
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal=18.dp)) {
            Spacer(Modifier.height(12.dp))
            Text(b?.title ?: "Opening microphone…",fontFamily=Serif,color=Ink,fontSize=21.sp,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            if(b?.mode==MeetingMode.CUES) {
                val c=s.cue
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Minor(when{
                        b.plan.role==Participation.LISTEN->"Listen · captions only"
                        b.plan.maySpeak && !s.muted && !s.paused->if(s.speaking)"Speaking to room" else "Join · room audio on"
                        else->"Whisper · screen only"
                    },Modifier.weight(1f),if(b.plan.maySpeak && !s.muted)Clay else Leaf)
                    if(b.plan.maySpeak && app.inMeeting(Module.ROOM) && app.inMeeting(Module.WATCH)){
                        TextButton(enabled=!s.closing && !s.paused,onClick={act(if(s.muted)MeetingService.ALLOW else MeetingService.MUTE)}){
                            Text(if(s.muted)"Resume Join" else "Mute")
                        }
                    }
                    if(app.inMeeting(Module.INVITES))TextButton(enabled=!s.closing,onClick={act(MeetingService.GUIDE)}){Text("Change brief")}
                }
                if(b.plan.role!=Participation.LISTEN){
                Column(Modifier.fillMaxWidth().heightIn(max=255.dp).clip(fieldShape)
                    .background(if(c!=null)spruce else Tint).animateContentSize()
                    .verticalScroll(rememberScrollState()).padding(start=17.dp,end=12.dp,bottom=15.dp,top=10.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Mark(Modifier.size(22.dp),if(c!=null)milk else Ink,if(c!=null)spruce else Tint,
                            if(s.evaluating && app.allows(Module.MOTION))Motion.WRITING else Motion.STILL)
                        Spacer(Modifier.width(10.dp))
                        Text((if(c!=null)momentLabel(c.kind) else if(b.plan.maySpeak && !s.muted)"Meeting participant" else "Silent prompter").uppercase(),
                            fontSize=11.sp,letterSpacing=1.3.sp,fontWeight=FontWeight.Bold,color=if(c!=null)copper else Clay,modifier=Modifier.weight(1f))
                        if(c!=null)IconButton(onClick={act(MeetingService.DISMISS)}){
                            Icon(Icons.Outlined.Close,"Dismiss cue",tint=milk,modifier=Modifier.size(19.dp))
                        } else Spacer(Modifier.height(32.dp))
                    }
                    if(c!=null) {
                        AnimatedContent(targetState=c.text,label="New cue"){ cueText ->
                            Text(cueText,color=milk,fontSize=if(cueText.length>130)18.sp else 22.sp,
                                lineHeight=if(cueText.length>130)23.sp else 27.sp,fontFamily=Serif)
                        }
                        val source=s.lines.firstOrNull{it.seq==c.source}
                        if(source!=null)Text("View words at "+clockMark(source.ms)+"   ›",color=copper,
                            modifier=Modifier.clickable{selected=source}.padding(top=12.dp),fontWeight=FontWeight.SemiBold,fontSize=13.sp)
                    }else {
                        Text(when {
                            s.closing->"Saving your recording…"
                            s.paused->"Microphone off"
                            s.question->"Checking the question…"
                            s.evaluating->"Checking the last few lines…"
                            else->"Listening for a reason to speak up."
                        },color=Ink,fontFamily=Serif,fontSize=17.sp,lineHeight=23.sp)
                    }
                }
                }
            }
            s.issue?.let { Text(it,color=Clay,fontSize=12.sp,lineHeight=16.sp,modifier=Modifier.padding(top=7.dp)) }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Label(if(b?.mode==MeetingMode.AUDIO)"Local MP3" else "Live transcript")
                Spacer(Modifier.weight(1f))
                Minor(if(b?.mode==MeetingMode.CUES) "AI "+s.calls+"   ·   JEV "+s.votes else if(s.paused)"Paused" else (b?.kbps ?: 48).toString()+" kbps")
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color=Rule)
            val rows=s.lines.filter{it.kind !in cueKinds}.asReversed()
            LazyColumn(Modifier.weight(1f).fillMaxWidth(),reverseLayout=true,contentPadding=PaddingValues(vertical=10.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp,Alignment.Bottom)) {
                if(s.interim.isNotBlank())item { Text(s.interim,color=Muted,fontSize=17.sp,lineHeight=23.sp,fontStyle=FontStyle.Italic) }
                items(rows,key={it.seq}) {entry->
                    Row(Modifier.fillMaxWidth()) {
                        Text(clockMark(entry.ms),fontSize=11.sp,fontFamily=FontFamily.Monospace,color=Muted,modifier=Modifier.padding(top=3.dp,end=10.dp))
                        Text(entry.text,modifier=Modifier.weight(1f),fontSize=16.sp,lineHeight=22.sp,color=if(entry.kind=="line")Ink else Clay)
                    }
                }
                if(rows.isEmpty()&&s.interim.isBlank())item {
                    Minor(if(b?.mode==MeetingMode.AUDIO)"Audio is saved on this phone. Mark a moment to find it easily later." else "Words appear as the room speaks.")
                }
            }
        }
        HorizontalDivider(color=Rule)
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
            val ready=s.session!=null && !s.closing
            TextButton(onClick={act(MeetingService.MARK)},enabled=ready && !s.paused) {
                Icon(Icons.Outlined.BookmarkBorder,null,Modifier.size(18.dp));Spacer(Modifier.width(4.dp));Text("Mark"+if(s.marked>0)" ("+s.marked+")" else "")
            }
            Spacer(Modifier.weight(1f))
            if(b?.mode==MeetingMode.CUES && b.plan.role!=Participation.LISTEN)TextButton(onClick={act(MeetingService.PROMPT)},enabled=ready && !s.paused && !s.evaluating && !s.speaking && s.lines.any{it.kind=="line"}){
                Text("Suggest now")
            }
        }
        Row(Modifier.fillMaxWidth().padding(start=18.dp,end=18.dp,bottom=13.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick={act(MeetingService.PAUSE)},enabled=s.session!=null && !s.closing,
                modifier=Modifier.weight(1f).heightIn(min=53.dp),shape=fieldShape) {
                Icon(if(s.paused)Icons.Outlined.PlayArrow else Icons.Outlined.Pause,null)
                Text(if(s.paused)"Resume" else "Pause")
            }
            Button(onClick={act(MeetingService.END)},enabled=!s.closing,colors=ButtonDefaults.buttonColors(containerColor=Color(0xffa63e27),contentColor=Color.White),
                modifier=Modifier.weight(1f).heightIn(min=53.dp),shape=fieldShape){
                Icon(Icons.Outlined.Stop,null);Text(if(s.closing)"Saving" else "Stop")
            }
        }
    }
    if(focus && b!=null)AlertDialog(onDismissRequest={focus=false},title={Text("Your brief",fontFamily=Serif)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Text(b.focus.ifBlank{"Questions and important decisions"})
            if(b.notes.isNotBlank())Text(b.notes,Modifier.padding(top=16.dp))
            Minor("Tally hears one room microphone. A cue is a suggestion. Check the source before relying on it.",Modifier.padding(top=14.dp))
        }
    },confirmButton={TextButton(onClick={focus=false}){Text("Close")}})
    selected?.let {item ->AlertDialog(onDismissRequest={selected=null},title={Text("Heard at "+clockMark(item.ms),fontFamily=Serif)},
        text={SelectionContainer{Text(item.text,Modifier.verticalScroll(rememberScrollState()))}},
        confirmButton={TextButton(onClick={selected=null}){Text("Close")}})}
}

@Composable fun ReviewMeeting(vm:HomeModel,s:Session,back:()->Unit) {
    val scope=rememberCoroutineScope()
    val vault=vm.app.meetings
    val ctx=LocalContext.current
    val file=remember(s.id){vault.file(s.id)}
    var transcript by remember(s.id){mutableStateOf<List<Moment>>(emptyList())}
    var filter by remember{mutableIntStateOf(0)}
    var showDelete by remember{mutableStateOf(false)}
    var player by remember{mutableStateOf<MediaPlayer?>(null)}
    var ready by remember{mutableStateOf(false)}
    var running by remember{mutableStateOf(false)}
    var length by remember{mutableLongStateOf(s.duration)}
    var cursor by remember{mutableLongStateOf(0L)}
    var exported by remember{mutableStateOf(false)}
    var failed by remember{mutableStateOf(false)}
    var detail by remember{mutableStateOf(false)}
    var askReview by remember{mutableStateOf(false)}
    var reviewing by remember{mutableStateOf(false)}
    val reviewer=remember(s.id){Transport(vm.app.client)}
    DisposableEffect(s.id){onDispose {reviewer.stop()}}
    val canReview=s.brief.mode==MeetingMode.CUES && s.brief.focus.isNotBlank() &&
        transcript.any{it.kind=="line"} && vm.app.allows(Module.PROMPTER)
    val reviewed=transcript.any{it.kind in outcomes}
    LaunchedEffect(s.id) {
        transcript=withContext(Dispatchers.IO){vault.journal(s.id)}
    }
    DisposableEffect(s.id) {
        val mp=MediaPlayer()
        player=mp
        mp.setOnPreparedListener { length=it.duration.toLong().coerceAtLeast(1);ready=true }
        mp.setOnCompletionListener {running=false;cursor=0;it.seekTo(0)}
        mp.setOnErrorListener {_,_,_->failed=true;running=false;ready=false;true}
        runCatching {mp.setDataSource(file.absolutePath);mp.prepareAsync()}.onFailure{failed=true}
        onDispose { mp.release();player=null }
    }
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer=androidx.lifecycle.LifecycleEventObserver { _,e ->
            if (e==androidx.lifecycle.Lifecycle.Event.ON_PAUSE && running){runCatching{player?.pause()};running=false}
        }
        lifecycle.addObserver(observer)
        onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(running){while(running){cursor=player?.currentPosition?.toLong()?:0;delay(220)}}
    fun seek(ms:Long){
        if(!ready)return
        cursor=ms.coerceIn(0L,length)
        player?.seekTo(cursor,MediaPlayer.SEEK_CLOSEST)
    }
    fun write(uri:Uri?,audio:Boolean){
        if(uri==null)return
        exported=true
        scope.launch {
            val ok=runCatching{withContext(Dispatchers.IO){
                checkNotNull(ctx.contentResolver.openOutputStream(uri)).use {stream->
                    if(audio)file.inputStream().use{it.copyTo(stream)}
                    else stream.write(meetingText(s,transcript).toByteArray())
                }
            }}.isSuccess
            exported=false
            vm.info=if(ok)"Copy saved." else "Couldn’t write the file."
        }
    }
    val audio=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/mpeg")){write(it,true)}
    val notes=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){write(it,false)}
    val events=transcript.associateBy{it.seq}
    Column(Modifier.fillMaxSize()){
        Header("Recording",back) {
            Action(Icons.Outlined.DeleteOutline,"Delete meeting",!exported && !reviewing){showDelete=true}
        }
        Column(Modifier.fillMaxWidth().padding(horizontal=edge,vertical=12.dp)) {
            Text(s.brief.title,color=Ink,fontFamily=Serif,fontSize=22.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            Minor(whenText(s.started)+"  ·  MP3 "+s.brief.kbps+" kbps")
            if(s.status=="interrupted")Minor("Recording interrupted. The last segment may be missing.",color=Clay)
            if(failed)Minor("Audio unavailable. Saved text is still here.",color=Clay)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                FilledIconButton(enabled=ready,onClick={
                    if(running)player?.pause() else player?.start()
                    running=!running
                }){
                    Icon(if(running)Icons.Outlined.Pause else Icons.Outlined.PlayArrow,if(running)"Pause audio" else "Play recording")
                }
                Slider(value=(cursor.toFloat()/length.coerceAtLeast(1)).coerceIn(0f,1f),onValueChange={seek((it*length).toLong())},enabled=ready,
                    modifier=Modifier.weight(1f).padding(horizontal=7.dp))
                Minor(clockMark(if(running||cursor>0)cursor else length))
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                TextButton(onClick={audio.launch("Tally-"+s.started+".mp3")},enabled=file.isFile && !exported){Text("Save MP3")}
                TextButton(onClick={notes.launch("Tally-"+s.started+".txt")},enabled=!exported){Text("Save notes")}
                if(s.brief.focus.isNotBlank()||s.brief.notes.isNotBlank())TextButton(onClick={detail=true}){Text("Brief")}
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                (if(canReview || reviewed)listOf("All","Cues","Marks","Review") else listOf("All","Cues","Marks")).forEachIndexed {i,v->
                    FilterChip(selected=i==filter,onClick={filter=i},label={Text(v,fontSize=12.sp)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Tint,selectedLabelColor=Leaf))
                }
            }
        }
        HorizontalDivider(color=Rule)
        val filtered=transcript.filter{filter==0||filter==1&&it.kind in cueKinds||filter==2&&it.kind=="mark"||filter==3&&it.kind in outcomes}
        LazyColumn(Modifier.weight(1f).padding(horizontal=edge),contentPadding=PaddingValues(vertical=14.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
            if(filter==3 && !reviewed && canReview)item {
                Text("What did we settle?",color=Ink,fontSize=23.sp,fontFamily=Serif)
                Spacer(Modifier.height(8.dp))
                Minor("Ask Tally to compare your priorities with the transcript and flag open questions.")
                Spacer(Modifier.height(17.dp))
                MainButton(if(reviewing)"Reviewing…" else "Check my brief",!reviewing,false){askReview=true}
            }else if(filtered.isEmpty())item{Minor(if(filter==0)"No captions or bookmarks were saved." else "Nothing in this section.")}
            if(filter==3 && reviewed)item{
                Minor("Based on the selected transcript only. Check the original audio, especially where there were gaps.")
            }
            items(filtered,key={it.seq}){m->
                val excerpt=events[m.source]
                val cue=m.kind in cueKinds || m.kind in outcomes
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).then(if(cue)Modifier.background(Tint).padding(13.dp) else Modifier)){
                    val at=excerpt?.ms ?:m.ms
                    if(m.kind in outcomes)Text(watchList(s.brief).getOrNull(m.topic-1).orEmpty(),color=Ink,fontWeight=FontWeight.SemiBold)
                    val known=m.kind!="open" || m.source!=0L
                    Text((if(known)clockMark(at)+"   ·   " else "")+momentLabel(m.kind),fontWeight=FontWeight.SemiBold,color=if(cue || m.kind=="mark")Clay else Leaf,
                        fontSize=13.sp,modifier=Modifier.clickable(enabled=ready && known){seek(at)}.padding(vertical=5.dp))
                    SelectionContainer {Text(m.text,color=Ink,fontSize=16.sp,lineHeight=23.sp,fontFamily=if(cue)Serif else FontFamily.SansSerif)}
                    excerpt?.let {Minor("Heard: “"+it.text+"”",Modifier.padding(top=6.dp))}
                    if (cue && vm.book?.pending==null) TextButton(onClick={
                        val quote=excerpt?.let{"\nTranscript: “"+it.text+"”"}.orEmpty()
                        val draft=listOf(vm.draft,"From my meeting, "+momentLabel(m.kind).lowercase()+": "+m.text+quote)
                            .filter{it.isNotBlank()}.joinToString("\n\n")
                        if(draft.length<=MAX_LETTER) {
                            vm.changeDraft(draft)
                            vm.page=Page.CHAT
                            vm.info="Added to your draft. Review before sending."
                        }else vm.info="The current draft is too long."
                    }){Text("Use in letter",fontSize=13.sp)}
                }
            }
        }
    }
    if(askReview){
        val rows=reviewLines(transcript)
        AlertDialog(onDismissRequest={askReview=false},title={Text("Review your brief?",fontFamily=Serif)},
            text={Text("One paid Refuseless call will send your priorities and the last "+rows.size+" of "+
                transcript.count{it.kind=="line"}+" saved speech segments. Gaps may change the answer. The review stays with this meeting.")},
            confirmButton={TextButton(onClick={
                askReview=false;reviewing=true
                scope.launch {
                    try {
                        transcript=withContext(Dispatchers.IO){
                            val key=vm.app.tape.secret() ?:throw RequestIssue("Add a Refuseless key to review.")
                            val result=reviewer.receive(auditFrame(s.brief,rows),key){}
                            val notes=auditResults(result,s.brief,rows)
                            vault.saveReview(s.id,notes)
                            vault.journal(s.id)
                        }
                    }catch(e:Exception){if(e !is CancellationException)vm.info=if(e is RequestIssue)e.human else "The review was incomplete. Your recording is safe."}
                    finally{reviewing=false}
                }
            }){Text("Review now")}},dismissButton={TextButton(onClick={askReview=false}){Text("Cancel")}})
    }
    if(detail) AlertDialog(onDismissRequest={detail=false},title={Text("Brief",fontFamily=Serif)},
        text={Text(listOf(s.brief.name,s.brief.focus,s.brief.notes).filter{it.isNotBlank()}.joinToString("\n\n"),Modifier.verticalScroll(rememberScrollState()))},
        confirmButton={TextButton(onClick={detail=false}){Text("Close")}})
    if(showDelete) AlertDialog(onDismissRequest={showDelete=false},title={Text("Delete meeting?",fontFamily=Serif)},
        text={Text("Remove this MP3, transcript, suggestions and brief from this phone? Exported copies will remain.")},
        confirmButton={TextButton(onClick={
            showDelete=false
            scope.launch {
                val ok=runCatching{withContext(Dispatchers.IO){vault.remove(s.id)}}.isSuccess
                if(ok){back();vm.app.meetingChanged()}else vm.info="Couldn’t remove this recording."
            }
        }){Text("Delete",color=Clay)}},dismissButton={TextButton(onClick={showDelete=false}){Text("Cancel")}})
}
