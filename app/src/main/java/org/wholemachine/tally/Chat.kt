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

import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable fun Chat(vm:HomeModel) {
    val book=vm.book ?: return
    val latest=vm.latest ?: return
    // Saved, so a photo opened from a letter stays open when the phone is turned to look at it.
    var fullPhoto by androidx.compose.runtime.saveable.rememberSaveable {mutableStateOf<String?>(null)}
    var searchSheet by remember(book.id){mutableStateOf(false)}
    var sky by remember {mutableStateOf<Exchange?>(null)}
    val clear=fullPhoto==null && vm.recordsWindow==null && sky==null && !vm.photoMenu && vm.camera==null && vm.snapshot==null && !vm.roll && vm.problem==null && vm.archiveRefs==null && !searchSheet && !vm.webSettings && !vm.enclose.open
    // A profile of another time (Era.kt) has only its timeless features, no web lookup of this phone's and no meetings.
    val era=remember(book.id){vm.app.era(book.id)}
    val kept=remember(book.id){Features.inBook(vm.app,book.id)}
    val web=vm.app.webAccess(book.id)
    val webKey=era==null && latest.routes.saved.any{it.host==ModelHost.DEEPSEEK}
    LifecycleResumeEffect(book.id,clear) {
        vm.app.visibleChat=book.id.takeIf{clear}
        lookedAt(vm.app,book.id)
        clearPostmark(vm.app,book.id)
        onPauseOrDispose{vm.app.visibleChat=null;lookedAt(vm.app,book.id)}
    }
    var now by remember {mutableLongStateOf(System.currentTimeMillis())}
    val showLight=vm.app.allows(Module.SKY)
    val motion=vm.app.allows(Module.MOTION)
    LaunchedEffect(showLight) { while(showLight) {now=System.currentTimeMillis(); delay(60000L-now%60000L)} }
    val list=rememberLazyListState()
    val scope=rememberCoroutineScope()
    val older by remember { derivedStateOf { list.firstVisibleItemIndex>0 || list.firstVisibleItemScrollOffset>220 } }
    val voice by vm.app.voice.collectAsState()
    val meeting by vm.app.meeting.collectAsState()
    val delayed by vm.app.delayedTurn.collectAsState()
    // A reply being read aloud holds back the other controls, never the writer:
    // typing stays open, and sending stops the playback first.
    val writable=!vm.sending && !vm.busy && !voice.busy() && !meeting.active && delayed==null
    val free=writable && vm.playing==null
    if(era==null)PhotoListening(vm,book,clear && !meeting.active && !vm.busy && !vm.sending && vm.playing==null && delayed==null)
    val waiting=book.queued.isNotEmpty() && !vm.sending
    // An exchange has ended: what waited for a free chat is delivered now (an errand's letter).
    LaunchedEffect(book.id,free,book.letters.size){
        if(free)withContext(Dispatchers.IO){Features.on(vm.app,book.id).forEach{runCatching{it.chatFree(vm.app,book.id)}}}
    }
    // The cards after the last letter (letters set to post later), each one item of the thread.
    val cards=remember(book.id){ThreadCards()}
    CardHooks(vm,book,free,cards,kept)
    LaunchedEffect(fullPhoto,sky) {if(fullPhoto!=null || sky!=null)vm.pauseDispatch()}
    // Leaving Tally stops a reply that is being read aloud, and the screen's own timeout counts as leaving.
    // So the screen stays on while one is read, as it does for the workshop.
    val view=LocalView.current
    DisposableEffect(view,vm.playing!=null){
        val before=view.keepScreenOn
        if(vm.playing!=null)view.keepScreenOn=true
        onDispose{view.keepScreenOn=before}
    }
    val mic=rememberMicrophone(vm)
    val photoPicker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::photo) }
    LaunchedEffect(vm.jump,book.id) { if(book.letters.isNotEmpty() || waiting) list.scrollToItem(0) }
    // A keyed reverse list keeps its old anchor when a background letter arrives.
    // Capture the reading position before measurement shifts the old item to index 1.
    val newest=book.letters.lastOrNull()?.id
    val followNewest=remember(book.id,newest) { !list.isScrollInProgress && !list.canScrollBackward }
    LaunchedEffect(book.id,newest) {
        if(newest!=null && followNewest && !list.isScrollInProgress) list.scrollToItem(0)
    }
    // A card (a letter set to post later) comes after the last letter. The list follows it there when it appears,
    // as it follows a new letter, and the cards count among the items before the letters.
    val cardKeys=cards.keys
    val followCards=remember(book.id,cardKeys){!list.isScrollInProgress && !list.canScrollBackward}
    LaunchedEffect(book.id,cardKeys){if(cardKeys.isNotEmpty() && followCards && !list.isScrollInProgress)list.scrollToItem(0)}
    // What to draw above a letter (a chapter's title), by the letter's id.
    val dividers=steadyDividers(kept.fold(emptyMap<String,@Composable ()->Unit>()){m,f->
        m+key(f.id){f.dividers(vm,book,list,(if(waiting)1 else 0)+cardKeys.size)}})
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=10.dp).heightIn(min=62.dp),verticalAlignment=Alignment.CenterVertically) {
            Action(Icons.Outlined.AutoStories,"Library",free){vm.page=Page.LIBRARY}
            Spacer(Modifier.width(10.dp))
            Text(book.displayName,modifier=Modifier.widthIn(max=(LocalConfiguration.current.screenWidthDp-325).coerceIn(68,200).dp)
                .clickable(enabled=free && vm.app.allows(Module.MEMORY)){vm.openMemory()},
                maxLines=1,overflow=TextOverflow.Ellipsis,color=Ink,fontFamily=Serif,
                fontSize=if(book.displayName.length>5)20.sp else 28.sp,letterSpacing=(-.8).sp)
            if(era!=null)Text("Y2K",color=Clay,fontWeight=FontWeight.SemiBold,fontSize=14.sp,modifier=Modifier.padding(start=8.dp))
            if(era==null && showLight && LocalConfiguration.current.screenWidthDp>=374) {
                val sun=localDate(now).hour in 6..17
                IconButton(onClick={sky=Exchange("sky","")},modifier=Modifier.size(40.dp)) {
                    Icon(if(sun)Icons.Outlined.WbSunny else Icons.Outlined.DarkMode,"Lake now",tint=Clay,modifier=Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            if(vm.app.allows(Module.MEETING) && (era==null || meeting.active))Action(Icons.Outlined.Groups,"Meetings",free||meeting.active){vm.page=Page.MEET}
            Box {
                if(era==null && vm.app.allows(Module.SCHEDULE)) {
                    Action(Icons.Outlined.CalendarToday,"Agenda",free){vm.page=Page.AGENDA}
                    if(latest.plans.any{it.state=="open"})Box(Modifier.align(Alignment.TopEnd).padding(top=7.dp,end=6.dp).size(7.dp).background(Clay,CircleShape))
                }
            }
            if(era==null && vm.app.allows(Module.HOT))Action(Icons.Outlined.Hearing,"Hands-free",free && !waiting && vm.book?.pending==null){
                if(!latest.deepgram)vm.page=Page.VOICE else mic(VoiceService.HOT)
            }
            if(vm.app.switches.plain) TextButton(onClick={vm.page=Page.CONTROLS}){Text("Text only")}
            Action(Icons.Outlined.Tune,"Settings",!vm.busy,vm::toSettings)
        }
        HorizontalDivider(color=Rule)
        if(meeting.active) MeetingStrip(vm,meeting)
        ClockStrip(vm)
        kept.forEach{f->key(f.id){f.AboveLetters(vm,book,free)}}
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if(book.letters.isEmpty() && !waiting && cardKeys.isEmpty()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=edge),
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    Spacer(Modifier.height(12.dp))
                    if(showLight)Landscape(Modifier.widthIn(max=430.dp).fillMaxWidth().height(145.dp).clickable{sky=Exchange("sky","")},(era?.lived(localDate(now)) ?:localDate(now)).let{it.hour+it.minute/60f})
                    Spacer(Modifier.height(24.dp))
                    Text("The first letter",color=Ink,fontFamily=Serif,fontSize=27.sp,letterSpacing=(-.6).sp)
                    Spacer(Modifier.height(7.dp))
                    Text(if(era==null)"Start wherever you like." else era.shownDay(now)+"  ·  Write to Tally.",color=Muted,fontSize=15.sp)
                    Spacer(Modifier.height(46.dp))
                }
            } else {
                LazyColumn(Modifier.fillMaxSize().testTag("thread"),state=list,reverseLayout=true,
                    contentPadding=PaddingValues(horizontal=21.dp,vertical=18.dp),verticalArrangement=Arrangement.spacedBy(24.dp,Alignment.Bottom)) {
                    if(waiting)item(key="waiting"){PartBubbles(book.queued)}
                    for(k in cards.keys)item(key=k){cards.content[k]?.invoke()}
                    items(book.letters.asReversed(),key={it.id}) { e ->
                        SideEffect{LetterCompositions.count++}
                        val body=e.answer ?: when {
                            !e.canResume -> ""
                            vm.sending -> vm.reply
                            voice.mode.isNotEmpty() -> voice.answer
                            else -> ""
                        }
                        val read=e.modelResponded(body.isNotBlank())
                        Column(Modifier.fillMaxWidth()) {
                            dividers[e.id]?.invoke()
                            if(e.parts.isNotEmpty()){
                                PartBubbles(e.parts,read=read,abandoned=e.abandoned)
                                Spacer(Modifier.height(12.dp))
                            }else if (!e.outgoing) {
                                Box(Modifier.padding(start=30.dp).align(Alignment.End).clip(RoundedCornerShape(18.dp,18.dp,4.dp,18.dp))
                                    .background(if(e.abandoned)Sheet else Tint).padding(horizontal=15.dp,vertical=12.dp)) {
                                    Column {
                                        if(e.photo!=null && vm.app.allows(Module.PHOTO)) {
                                            Pic(vm,e.photo,Modifier.widthIn(max=230.dp).heightIn(max=210.dp)
                                                .clip(RoundedCornerShape(10.dp)).clickable{fullPhoto=e.photo})
                                            if(e.user.isNotBlank())Spacer(Modifier.height(9.dp))
                                        }
                                        if(e.photo!=null && !vm.app.allows(Module.PHOTO))Minor("Photo hidden")
                                        if(e.user.isNotBlank())SelectionContainer { Text(e.user,color=if(e.abandoned) Muted else Ink,fontSize=16.sp,lineHeight=24.sp) }
                                    }
                                }
                                EnclosureLine(vm,e,Modifier.align(Alignment.End))
                                MessageReceipt(read,Modifier.align(Alignment.End))
                                Spacer(Modifier.height(8.dp))
                            }
                            // Under the letter, on the writer's side (a picture of the board that went with it).
                            Column(Modifier.align(Alignment.End),horizontalAlignment=Alignment.End){
                                kept.forEach{f->key(f.id){f.UnderLetter(vm,book,e)}}
                            }
                            if(e.unanswered) {
                                if(era==null)PauseReceipt(vm,e,book.resting?.id==e.id,free,delayed==e.id)
                            } else if(e.abandoned) {
                                Minor("Set aside · excluded from context",Modifier.align(Alignment.End))
                            } else if (e.answer!=null || (e.canResume && (vm.sending || voice.mode.isNotEmpty() || delayed==e.id))) {
                                val formatted=remember(body,e.answer!=null,book.replies.removeEmDashes){
                                    book.replies.displayReply(body,e.answer==null)
                                }
                                val full=formatted.text
                                val words=progressiveText(e.id,full,e.answer!=null,motion)
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    val gesture=when {
                                        !motion -> Motion.STILL
                                        e.answer==null || vm.playing==e.id -> Motion.WRITING
                                        e.id==book.letters.lastOrNull()?.id -> Motion.REST
                                        else -> Motion.STILL
                                    }
                                    if(showLight && e.answer!=null) Box(Modifier.clickable{sky=e}.semantics{contentDescription="Letter postmark"}.padding(end=16.dp,top=7.dp,bottom=7.dp)){
                                        Mark(Modifier.size(21.dp),motion=gesture)
                                    } else Mark(Modifier.size(21.dp),motion=gesture)
                                    if(e.outgoing) Minor(Features.mark(e)?.label ?:"Revisited",Modifier.padding(start=9.dp),Clay)
                                    if(e.answer!=null && e.pause?.claimed==true)
                                        Minor(if(e.pause.state!=PauseState.AUTOMATIC)"On request" else if(e.pause.move==Move.LATER)"By post" else "Delayed reply",Modifier.padding(start=9.dp),Clay)
                                    val recalled=book.memory.receipts[e.id].orEmpty()
                                    if(recalled.isNotEmpty() && vm.app.allows(Module.MEMORY)){
                                        TextButton(enabled=free,onClick={vm.openMemory(e.id)}){
                                            Icon(Icons.Outlined.Bookmarks,null,Modifier.size(15.dp))
                                            Text("Recalled "+recalled.size,modifier=Modifier.padding(start=5.dp),fontSize=13.sp)
                                        }
                                    }
                                    if(era==null && vm.app.allows(Module.OUTPUT) && latest.deepgram && e.answer!=null) {
                                        Spacer(Modifier.weight(1f))
                                        val active=vm.playing==e.id
                                        Action(if(active)Icons.Outlined.StopCircle else Icons.Outlined.VolumeUp,
                                            if(active)"Stop audio" else "Read with Deepgram",free||active){
                                                vm.pauseDispatch();vm.read(e.id,if(e.webRefs.isEmpty() && e.recordRefs.isEmpty() && Features.mark(e)?.cited!=true)full else spokenWeb(full))
                                            }
                                    }
                                }
                                Spacer(Modifier.height(7.dp))
                                if(body.isEmpty()) {
                                    if(vm.sending)ReplyActivity(vm.reviewStage,e.id)
                                    else if(voice.mode.isNotEmpty())ReplyActivity(voice.status,e.id)

                                    if(vm.choosing)TextButton(onClick=vm::skipChoice){Text("Answer now")}
                                    if(delayed==e.id)Row(verticalAlignment=Alignment.CenterVertically){
                                        Minor("Writing a reply…")
                                        TextButton(onClick={Delayed.cancel(vm.app,e.id);Features.all.forEach{runCatching{it.stopping(vm.app,e.id)}}}){Text("Stop")}
                                    }
                                }
                                else SelectionContainer { Text(formatted.subSequence(0,words.length),color=Ink,fontFamily=Serif,fontSize=18.sp,lineHeight=28.sp) }
                                if(e.webRefs.isNotEmpty() && words==full)WebLinks(e.webRefs,e.browserTurn,era?.sources)
                                // What the features add under a reply (sources, Keep a bet). text: the reply once it is
                                // shown in full, empty while it is still appearing; each feature keeps its own guard.
                                val shown=if(words==full)full else ""
                                kept.forEach{f->key(f.id){f.UnderReply(vm,book,e,shown,free)}}
                            } else if(e.canResume) {
                                Minor(e.failure ?: "This exchange was interrupted. It won’t resend automatically.",color=Clay)
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    if(e.recordRefs.isBlank() && !e.browserTurn)TextButton(onClick={vm.send(true)},enabled=free) { Text("Retry") }
                                    TextButton(onClick=vm::editFailed,enabled=free) { Text("Edit message") }
                                }
                            }
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
                            Minor("Started "+era.shownDay(book.created))
                        }
                    }
                }
                if(older) FilledTonalIconButton(onClick={scope.launch {list.animateScrollToItem(0)}}, modifier=Modifier.align(Alignment.BottomCenter).padding(9.dp)) {
                    Icon(Icons.Outlined.ArrowDownward,"Latest")
                }
            }
        }
        if(vm.playing!=null) TextButton(onClick=vm::stopReading,modifier=Modifier.align(Alignment.CenterHorizontally)){
            Icon(Icons.Outlined.Stop,null);Text("Stop playback")
        }
        // Close-ups are offered over an empty message box while nothing else goes on (OfferCloseUps).
        val calm=clear && !waiting && !vm.sending && !meeting.active && vm.playing==null && voice.draft==null && !voice.capturing
        MessageBox(vm,book,latest,calm,waiting,writable,free,voice,delayed,web,webKey,mic,{fullPhoto=it},{searchSheet=true},kept,era)
    }
    fullPhoto?.let { ShowPhoto(vm,it){fullPhoto=null} }
    if(vm.webSettings)WebPanel(vm){vm.webSettings=false}
    if(searchSheet)WebComposer(vm,web){searchSheet=false}
    if(vm.app.allows(Module.PHOTO))PhotoTools(vm,book){
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    EncloseTools(vm,book)
    sky?.let { post ->
        val isNow=post.posted==0L
        val actual=if(isNow)localDate(now) else java.time.Instant.ofEpochMilli(post.posted)
            .atZone(post.offset?.let(java.time.ZoneOffset::of) ?: java.time.ZoneId.systemDefault())
        val local=era?.lived(actual) ?:actual
        Dialog(onDismissRequest={sky=null}) {
            Column(Modifier.clip(RoundedCornerShape(24.dp)).background(Paper).padding(17.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Label(if(isNow)"At the lake" else "Letter postmark")
                    Spacer(Modifier.weight(1f))
                    Action(Icons.Outlined.Close,"Close"){sky=null}
                }
                Landscape(Modifier.fillMaxWidth().aspectRatio(2.34f),local.hour+local.minute/60f)
                Spacer(Modifier.height(19.dp))
                Text(local.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a")),fontFamily=Serif,fontSize=30.sp,color=Ink)
                Minor(local.format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy")))
                Spacer(Modifier.height(12.dp))
                Minor(if(era!=null)"This letter follows Tally’s Y2K calendar." else if(isNow)"The lake follows your phone’s clock. Tap the mark above an old reply to see the light it was written in." else "The light at the moment this reply was saved, in the local time of that letter.")
                if(!isNow && !post.outgoing && vm.app.allows(Module.MEMORY)) {
                    TextButton(enabled=free,onClick={sky=null;vm.openMemory(post.id)}){Text("View in Memory")}
                }
                Spacer(Modifier.height(7.dp))
            }
        }
    }
}

// The message box and the lines above it, the only part of chat that reads the draft (design-015 D26). A keystroke
// recomposes this and the hooks above the box that read it, never the thread: no letter is composed again for it.
@Composable private fun ColumnScope.MessageBox(vm:HomeModel,book:LetterBook,latest:Snapshot,calm:Boolean,waiting:Boolean,writable:Boolean,
                                               free:Boolean,voice:VoiceState,delayed:String?,web:WebAccess,webKey:Boolean,
                                               mic:(String)->Unit,showPhoto:(String)->Unit,search:()->Unit,kept:List<Feature>,era:Era?){
    // A draft that Send opens something else for: the first feature that claims it (each checks queued parts itself).
    val claim=Features.claim(vm,book,vm.draft)
    val follow=era!=null && vm.sending && vm.mayAdd && book.pending!=null
    val grouping=era==null && claim==null && vm.timing!=MessageTiming.INSTANT && vm.photo==null && vm.enclosing==null && (waiting || vm.app.requestedWebIn(book.id,vm.draft)==null)
    if(!latest.keySet) {
        TextButton(onClick=vm::toSettings,modifier=Modifier.align(Alignment.CenterHorizontally)) { Text(era?.missing ?:"Enter a key to continue") }
    }
    val pending=book.pending!=null
    if(era!=null)vm.addedThought?.let{words->
        Minor("Sent with this letter",Modifier.padding(horizontal=edge,vertical=4.dp),Leaf)
        Text(words,Modifier.padding(horizontal=edge,vertical=4.dp),maxLines=3,overflow=TextOverflow.Ellipsis,color=Ink)
    }
    if(era!=null && vm.searchNext && !vm.sending && !pending){
        Row(Modifier.fillMaxWidth().padding(horizontal=edge,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("Web of 1999",fontWeight=FontWeight.SemiBold,fontSize=14.sp,color=Leaf)
            Minor("  ·  This letter only",Modifier.weight(1f))
            TextButton(onClick={vm.searchNext=false}){Text("Cancel",color=Clay)}
        }
    }
    val attached=vm.photo
    if(waiting)WaitingBar(vm,book,free)
    if(era==null && calm && !pending && vm.draft.isBlank() && attached==null)OfferCloseUps(vm,book.id,voice.mode)
    if(voice.mode.isNotEmpty() || voice.status.isNotBlank()) VoiceBanner(vm,voice)
    if(era==null && vm.drafting(book)){
        val intent=remember(vm.draft){vm.app.requestedWebIn(book.id,vm.draft)}
        if(claim!=null){
            claim.line(free)
        }else if(intent!=null){
            val reason=intent.blocked(web,webKey)
            val label=reason ?:("DeepSeek · "+intent.verb+" · "+intent.term)
            Text(label,Modifier.fillMaxWidth().clickable(enabled=free){
                if(reason==null)search() else vm.webSettings=true
            }.padding(horizontal=edge,vertical=7.dp),fontSize=13.sp,color=if(reason==null)Leaf else Clay,
                maxLines=2,overflow=TextOverflow.Ellipsis)
        }else if(webKey && canCheckSearch(vm.draft,web))
            Minor("Auto · May search the web on send",Modifier.padding(horizontal=edge,vertical=6.dp),Leaf)
    }
    // What else the draft can become, and what stands open (a game): each feature keeps its own guard.
    kept.forEach{f->key(f.id){f.AboveComposer(vm,book,free,claim)}}
    Column(Modifier.fillMaxWidth().padding(start=13.dp,end=13.dp,top=5.dp,bottom=12.dp)
        .clip(RoundedCornerShape(25.dp)).background(Sheet).border(1.dp,Rule,RoundedCornerShape(25.dp)).padding(5.dp)) {
        if(attached!=null) Row(Modifier.fillMaxWidth().padding(horizontal=9.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
            Pic(vm,attached,Modifier.size(60.dp).clip(RoundedCornerShape(9.dp)).clickable { showPhoto(attached) })
            Minor("Sent with this message only",Modifier.weight(1f).padding(horizontal=12.dp))
            Action(Icons.Outlined.Close,"Remove photo",free){vm.photo=null}
        }
        if(era==null)EncloseChip(vm,free)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            if(era!=null && !vm.sending && !pending){
                IconToggleButton(checked=vm.searchNext,onCheckedChange={vm.searchNext=it},enabled=free,
                    modifier=Modifier.testTag("archiveOnce")){
                    Icon(Icons.Outlined.Language,"Search the web of 1999",
                        modifier=Modifier.size(23.dp),tint=if(vm.searchNext)Clay else Leaf)
                }
            } else if(era==null && vm.app.allows(Module.PHOTO) && !waiting) Action(Icons.Outlined.Image,"Attach photo",free && !pending){
                vm.photoMenu=true
            } else if(era==null && vm.app.allows(Module.ENCLOSE) && !waiting) Action(Icons.Outlined.Description,"Enclose",free && !pending){vm.photoMenu=true}
            else Spacer(Modifier.width(12.dp))
            if((webKey || web.search || web.fetch) && !waiting && attached==null && vm.enclosing==null && !vm.sending &&
                (vm.app.allows(Module.SEARCH) || vm.app.allows(Module.FETCH)))
                Action(Icons.Outlined.Language,"Web lookup",free && !pending){
                    if(!webKey || (!web.search && !web.fetch))vm.webSettings=true else search()
                }
            BasicTextField(if(vm.addedThought!=null)"" else vm.draft,vm::changeDraft,Modifier.weight(1f).padding(horizontal=5.dp,vertical=11.dp)
                .testTag("letter").semantics{contentDescription="Message"},
                enabled=follow || ((writable || vm.filing!=null) && !pending),
                maxLines=6,cursorBrush=SolidColor(Leaf),
                keyboardOptions=KeyboardOptions(capitalization=KeyboardCapitalization.Sentences),
                textStyle=TextStyle(fontSize=17.sp,lineHeight=23.sp,color=Ink),
                decorationBox={ input ->
                    Box {
                        if(vm.draft.isEmpty() || vm.addedThought!=null)Text(when {
                            follow -> "Add a thought…"
                            vm.sending || delayed!=null -> "Receiving…"
                            pending -> "Retry or edit above"
                            attached!=null -> "Add a note…"
                            waiting || vm.filing!=null -> "Add another part…"
                            grouping && vm.timing==MessageTiming.MANUAL -> "Write a part…"
                            era!=null && vm.searchNext -> "Ask Tally to look it up…"
                            else -> "Write a message…"
                        },color=Muted,fontSize=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        input()
                    }
                })
            val ready=writable && !pending && (vm.draft.isNotBlank() || attached!=null)
            if(era==null && vm.app.allows(Module.INPUT) && !vm.sending && !waiting && attached==null)Action(Icons.Outlined.MicNone,"Dictate",free && !pending){
                if(!latest.deepgram) vm.page=Page.VOICE else mic(VoiceService.ONCE)
            }
            if(follow && vm.draft.isNotBlank()){
                Action(Icons.Outlined.ArrowUpward,"Add to this letter",true){vm.addThought()}
            }
            val canSubmit=ready && (!grouping || book.queued.size<MAX_PARTS)
            // Send's other gestures (touch and hold: Post it later).
            val press=kept.fold(Modifier as Modifier){m,f->m.then(key(f.id){f.sendPress(vm,book,ready)})}
            IconButton(onClick={if(vm.sending)vm.stop() else {if(vm.playing!=null)vm.stopReading();vm.submitText()}},modifier=press,enabled=canSubmit||vm.sending) {
                Box(Modifier.size(41.dp).background(if(canSubmit||vm.sending)Leaf else Tint,CircleShape),contentAlignment=Alignment.Center) {
                    Icon(when{vm.sending->Icons.Outlined.Stop; grouping->Icons.Outlined.Add;else->Icons.Outlined.ArrowUpward},
                        if(vm.sending)"Stop" else if(grouping)"Add part" else "Send",tint=if(canSubmit||vm.sending)OnLeaf else Muted)
                }
            }
        }
    }
}

// The cards after the last letter (letters set to post later). Their hooks are asked in a scope of their own, as Post it
// later's reads the draft: chat reads only their keys, and each card's item draws its hook's latest content. So neither a
// keystroke nor a card that changes composes a letter again.
private class ThreadCards{
    var keys by mutableStateOf(emptyList<String>())
    val content=mutableStateMapOf<String,@Composable ()->Unit>()
}
@Composable private fun CardHooks(vm:HomeModel,book:LetterBook,free:Boolean,cards:ThreadCards,kept:List<Feature>){
    val fresh=kept.flatMap{f->key(f.id){f.cards(vm,book,free)}}
    SideEffect{
        val keys=fresh.map{it.key}
        for(c in fresh)cards.content[c.key]=c.content
        for(k in cards.content.keys.toList())if(k !in keys)cards.content.remove(k)
        if(keys!=cards.keys)cards.keys=keys
    }
}
// What the features draw above letters (a chapter's title) as one map that stays the same while the letters it names do,
// each entry drawing its hook's latest: a recomposition of chat that changes no title composes no letter again.
@Composable private fun steadyDividers(fresh:Map<String,@Composable ()->Unit>):Map<String,@Composable ()->Unit>{
    val latest=rememberUpdatedState(fresh)
    return remember(fresh.keys){fresh.keys.associateWith{id->@Composable {latest.value[id]?.invoke()}}}
}
// How many times chat has composed a letter, counted on the main thread after each composition. ChatChecks types a line
// and finds it unchanged (design-015 D26).
internal object LetterCompositions{var count=0L}

// The message box holds a plain draft of one letter: nothing waits, failed, is attached or enclosed, and no reply is
// being written. Only then do the lines above it say what the draft can become (Send's claims, a search, a bet).
fun HomeModel.drafting(b:LetterBook)=b.pending==null && b.queued.isEmpty() && photo==null && enclosing==null && !sending && !app.switches.plain

@Composable private fun Pic(vm:HomeModel,id:String,modifier:Modifier,small:Boolean=true) {
    val img by produceState<ImageBitmap?>(null,id,small) {
        value=withContext(Dispatchers.IO){vm.pictures.display(id,small)?.asImageBitmap()}
    }
    img?.let{Image(it,"Photo",modifier,contentScale=ContentScale.Fit)}
}
