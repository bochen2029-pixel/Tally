package org.wholemachine.tally

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ScheduleSend
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

// Lane postbox: Post it later, as the owner sees it. A long press on Send, or the line above the message box,
// keeps a finished text letter and posts it at a chosen time. Until then it shows after the last letter as a
// quiet card with Post now, Edit and Cancel, and in Library under Waiting to be posted.
// The store, the claim and the worker are in Postbox.kt.

// Chat opens the dialog through this holder, so the conversation model needs no new field.
object PostSeed{
    // The profile whose draft is being given a time.
    var asking by mutableStateOf<String?>(null)
    var working by mutableStateOf(false)
}

// The first time chat shows in a process, a claim a crash left behind is settled and waiting letters get their
// work again if it is missing (after a restore from a copy, for instance). Work already queued stays.
@Volatile private var recovered=false
// The chat state a held letter was last tried in, so one change means one more try.
private val nudged=ConcurrentHashMap<String,String>()

// The open profile's waiting letters in the order they post, or null until they are read. A letter that is
// already on the tape isn't listed, so its card and its exchange never show together.
@Composable fun rememberOutbox(vm:HomeModel,book:LetterBook):List<Waiting>?{
    val app=vm.app
    val revision by app.revision.collectAsState()
    val delayed by app.delayedTurn.collectAsState()
    val meeting by app.meeting.collectAsState()
    val on=app.allows(Module.POSTBOX)
    val hasKey=vm.latest?.keySet==true
    val last=book.letters.lastOrNull()
    val open=book.pending!=null || book.resting?.pause?.live==true || book.queued.isNotEmpty() || vm.sending ||
        delayed!=null || meeting.active
    val writing=vm.page==Page.CHAT && vm.draft.isNotBlank()
    val state=listOf(book.letters.size,last?.id,last?.answer!=null,last?.failure!=null,last?.pause?.state,open,hasKey,on,writing).joinToString("|")
    val list by key(book.id){
        produceState<List<Waiting>?>(null,revision,state){
            value=withContext(Dispatchers.IO){
                runCatching{
                    val store=PostStore(app)
                    if(!recovered){recovered=true;store.recover()}
                    val all=store.list(book.id).inPostOrder()
                    // A letter held past its time is tried again as soon as what held it has changed: a reply
                    // arrived, a key was saved, the breaker is back on. Otherwise it waits for its next try. One
                    // its owner tapped Post now for doesn't wait while they write.
                    val now=System.currentTimeMillis()
                    val first=nextToPost(all,now)
                    if(first!=null && first.claimed==0L && first.why.isNotEmpty() && on && hasKey && !open && (!writing || first.asked) &&
                        nudged.put(first.id,state)!=state)store.arm(book.id,first,now)
                    all
                }.getOrNull()
            } ?:value
        }
    }
    val recent=book.letters.takeLast(4)
    return list?.filter{w->recent.none{it.id==w.id}}
}

// An enclosure waiting in the composer keeps a letter from waiting, as a photo does (HomeModel.enclosing, Enclosures.kt).
private fun HomeModel.enclosureWaiting():Boolean=enclosing!=null

// From Send (touch and hold) and from the line above the message box.
fun HomeModel.askPostLater(b:LetterBook){
    if(!app.allows(Module.POSTBOX) || book?.id!=b.id || sending || busy || b.pending!=null)return
    postLaterBlock(draft,photo!=null,b.queued.isNotEmpty(),enclosureWaiting(),Features.claim(this,b,draft)?.what)?.let{info=it;return}
    if(latest?.keySet!=true){toSettings();problem="Enter a key to send a letter.";return}
    pauseDispatch()
    PostSeed.asking=b.id
}

// The letter leaves the composer and waits. choice is one of postTimes, or POST_PICKED with the picked time.
fun HomeModel.keepForLater(b:LetterBook,choice:String,picked:Long,done:(Boolean)->Unit){
    if(PostSeed.working || sending || busy || book?.id!=b.id){done(false);return}
    val t=System.currentTimeMillis()
    val due=if(choice==POST_PICKED)picked else postTimes(t).firstOrNull{it.first==choice}?.second
    if(due==null || due<=t){problem="That time has passed. Choose another.";done(false);return}
    val text=draft
    postLaterBlock(text,photo!=null,b.queued.isNotEmpty(),enclosureWaiting(),Features.claim(this,b,text)?.what)?.let{info=it;done(false);return}
    PostSeed.working=true
    viewModelScope.launch{
        try{
            val kept=withContext(Dispatchers.IO){runCatching{PostStore(app).add(b.id,text,due)}}
            val w=kept.getOrNull()
            if(w==null){
                problem=if(kept.isSuccess)"$POST_WAITING letters are already waiting in this profile. Post or cancel one first."
                    else "Couldn’t keep this letter for later. It is still in the message box."
                done(false)
                return@launch
            }
            // The saved draft emptied in the transaction that kept the letter. The composer follows.
            if(book?.id==b.id && draft==text){draft="";app.writingIn=null;changeDraft("")}
            jump++
            info="Waiting to be posted · "+postWhen(w.due,System.currentTimeMillis())
            done(true)
        }finally{PostSeed.working=false}
    }
}

fun HomeModel.postWaitingNow(b:LetterBook,w:Waiting){
    if(PostSeed.working || !app.allows(Module.POSTBOX))return
    if(latest?.keySet!=true){toSettings();problem="Enter a key to send a letter.";return}
    PostSeed.working=true
    viewModelScope.launch{
        try{
            if(!withContext(Dispatchers.IO){runCatching{PostStore(app).postNow(b.id,w.id)}.getOrDefault(false)})
                info="This letter has already been posted or changed."
        }finally{PostSeed.working=false}
    }
}

fun HomeModel.cancelWaiting(b:LetterBook,w:Waiting){
    if(PostSeed.working)return
    PostSeed.working=true
    viewModelScope.launch{
        try{
            if(!withContext(Dispatchers.IO){runCatching{PostStore(app).cancel(b.id,w.id)}.getOrDefault(false)})
                info="This letter is being posted, so it can’t be cancelled now."
        }finally{PostSeed.working=false}
    }
}

// Edit: back into the composer, and the card goes away. The message box has to be empty, so nothing is merged.
fun HomeModel.editWaiting(b:LetterBook,w:Waiting){
    if(PostSeed.working || sending || busy || book?.id!=b.id)return
    if(draft.isNotBlank() || photo!=null || enclosureWaiting() || b.queued.isNotEmpty()){
        info="Send or clear what is in the message box first. Then Edit brings this letter back."
        return
    }
    PostSeed.working=true
    viewModelScope.launch{
        try{
            val text=withContext(Dispatchers.IO){runCatching{PostStore(app).takeBack(b.id,w.id)}.getOrNull()}
            if(text==null){info="This letter is being posted, so it can’t be edited now.";return@launch}
            // It is the saved draft already. Words typed in that moment follow it.
            if(book?.id==b.id){
                val whole=if(draft.isBlank())text else text+"\n\n"+draft
                draft=whole
                app.writingIn=b.id
                changeDraft(whole)
            }
            page=Page.CHAT
        }finally{PostSeed.working=false}
    }
}

// Touch and hold Send: Post it later. A tap is still Send. The press is watched on its way down to the button,
// and the release after a long press is taken, so the button never sends that letter.
@Composable fun postLaterPress(vm:HomeModel,book:LetterBook,ready:Boolean):Modifier{
    if(!vm.app.allows(Module.POSTBOX))return Modifier
    val haptics=LocalHapticFeedback.current
    val armed by rememberUpdatedState(ready)
    val open by rememberUpdatedState({vm.askPostLater(book)})
    return Modifier.pointerInput(Unit){
        awaitEachGesture{
            awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
            val released=withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis){
                while(true){
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    if(event.changes.none{it.pressed} || event.changes.any{it.isOutOfBounds(size,extendedTouchPadding)})break
                }
                true
            }
            if(released==null && armed){
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                open()
                while(true){
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach{it.consume()}
                    if(event.changes.none{it.pressed})break
                }
            }
        }
    }.semantics{if(ready)onLongClick("Post it later"){vm.askPostLater(book);true}}
}

// Above the composer, with the other things a draft can become. A draft that can't wait (a photo, an enclosure,
// a draft Send would treat as something else) shows nothing here: its own line above the message box already
// says what Send does, and touch and hold Send still says why it can't wait.
@Composable fun PostLaterHint(vm:HomeModel,book:LetterBook,free:Boolean){
    // Asked for here, where it stays registered after the dialog closes, so the answer still arrives.
    val ask=rememberAskNotifications(vm)
    if(PostSeed.asking==book.id)PostLaterDialog(vm,book,ask){PostSeed.asking=null}
    if(vm.sending || book.pending!=null || book.queued.isNotEmpty() || vm.draft.isBlank())return
    val attached=vm.photo!=null
    val enclosed=vm.enclosureWaiting()
    val block=remember(vm.draft,attached,enclosed){postLaterBlock(vm.draft,attached,false,enclosed,Features.claim(vm,book,vm.draft)?.what)}
    if(block!=null)return
    Row(Modifier.fillMaxWidth().clickable(enabled=free){vm.askPostLater(book)}.padding(horizontal=edge,vertical=8.dp),
        verticalAlignment=Alignment.CenterVertically){
        Icon(Icons.AutoMirrored.Outlined.ScheduleSend,null,Modifier.size(17.dp),tint=Leaf)
        Text("Post it later",Modifier.padding(start=7.dp),fontSize=13.sp,color=Leaf)
    }
}

@Composable private fun PostChip(label:String,selected:Boolean,onClick:()->Unit)=
    FilterChip(selected,onClick,label={Text(label,fontSize=13.sp)},
        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Leaf,selectedLabelColor=OnLeaf))

private fun pickPostTime(context:Context,start:Long,chosen:(Long?)->Unit){
    val t=localDate(start)
    DatePickerDialog(context,{_,y,m,d->
        TimePickerDialog(context,{_,h,min->chosen(pickedTime(LocalDate.of(y,m+1,d),h,min,System.currentTimeMillis()))},
            t.hour,t.minute,android.text.format.DateFormat.is24HourFormat(context)).show()
    },t.year,t.monthValue-1,t.dayOfMonth).apply{datePicker.minDate=System.currentTimeMillis()-1000}.show()
}

@Composable private fun PostLaterDialog(vm:HomeModel,book:LetterBook,ask:()->Unit,close:()->Unit){
    val context=LocalContext.current
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(Unit){while(true){delay(15_000);now=System.currentTimeMillis()}}
    var choice by rememberSaveable{mutableStateOf("")}
    var picked by rememberSaveable{mutableLongStateOf(0L)}
    val gone=vm.draft.isBlank() || vm.book?.id!=book.id
    LaunchedEffect(gone){if(gone)close()}
    val times=postTimes(now)
    val due=(if(choice==POST_PICKED)picked else times.firstOrNull{it.first==choice}?.second)?.takeIf{it>now}
    val provider=vm.latest?.routes?.active?.host?.label ?:"your AI provider"
    val searches=vm.latest?.routes?.saved?.any{it.host==ModelHost.DEEPSEEK}==true && canCheckSearch(vm.draft,vm.app.webAccess(book.id))
    AlertDialog(onDismissRequest={if(!PostSeed.working)close()},title={Text("Post it later",fontFamily=Serif)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Minor("This letter leaves the message box and waits on this phone. At the time you choose, it is posted to this conversation and the reply comes as usual.")
            FlowRow(Modifier.fillMaxWidth().padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                for((label,_) in times)PostChip(label,choice==label){choice=label}
                PostChip(if(choice==POST_PICKED)postWhen(picked,now).replaceFirstChar{it.uppercase()} else "Pick a date and time",choice==POST_PICKED){
                    pickPostTime(context,if(picked>now)picked else now+3_600_000L){t->
                        if(t==null)vm.info="Choose a time from now on." else{picked=t;choice=POST_PICKED}
                    }
                }
            }
            if(due!=null)Minor("Posts "+postWhen(due,now)+".",Modifier.padding(bottom=6.dp),Leaf)
            Minor("Then your letter goes to $provider with the usual chat context, as when you tap Send. That is a paid request, made even if Tally is closed. It needs a connection. On Android 12 and later it goes on time; battery saver or a restart can still delay it.")
            Minor("Quiet hours and the background budget don’t hold it, because you chose the time. Until then its card in chat has Post now, Edit and Cancel.",
                Modifier.padding(top=6.dp))
            if(searches)Minor("It goes as written, without a web search.",Modifier.padding(top=6.dp))
        }
    },confirmButton={TextButton(enabled=due!=null && !PostSeed.working,onClick={
        vm.keepForLater(book,choice,picked){kept->if(kept){ask();close()}}
    }){Text("Post it then")}},dismissButton={TextButton(enabled=!PostSeed.working,onClick=close){Text("Cancel")}})
}

private fun online(app:TallyApp)=runCatching{app.getSystemService(ConnectivityManager::class.java).activeNetwork!=null}.getOrDefault(true)

// One waiting letter: its words, when it posts, why it is still waiting if its time has come, and what can be
// done with it. A letter that is being posted has no actions.
@Composable fun PostCard(vm:HomeModel,book:LetterBook,w:Waiting,free:Boolean,now:Long,lines:Int){
    val app=vm.app
    var removing by remember(w.id){mutableStateOf(false)}
    val on=app.allows(Module.POSTBOX)
    val hasKey=vm.latest?.keySet==true
    val connected=remember(now,w.due<=now){w.due>now || online(app)}
    val note=when{
        w.claimed>0L -> null
        !on -> POST_OFF
        !hasKey -> POST_NO_KEY
        w.due>now -> null
        w.why.isNotEmpty() && w.why!=POST_OFF && w.why!=POST_NO_KEY ->
            w.why+(if(w.next>now)" Next try "+postWhen(w.next,now)+"." else "")
        !connected -> "No connection. It is posted when this phone is back online."
        else -> null
    }
    val shape=RoundedCornerShape(18.dp,18.dp,4.dp,18.dp)
    Column(Modifier.fillMaxWidth().testTag("waiting-letter"),horizontalAlignment=Alignment.End){
        Box(Modifier.padding(start=30.dp).clip(shape).background(Sheet).border(1.dp,Rule,shape).padding(horizontal=15.dp,vertical=12.dp)){
            Text(w.text.trim(),color=Ink,fontSize=16.sp,lineHeight=24.sp,maxLines=lines,overflow=TextOverflow.Ellipsis)
        }
        Row(Modifier.padding(top=6.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
            Icon(Icons.Outlined.Schedule,null,Modifier.size(16.dp),tint=Clay)
            Text(postStatus(w,now),Modifier.padding(start=7.dp),color=Muted,fontSize=13.sp)
        }
        if(note!=null)Minor(note,Modifier.padding(start=30.dp,top=3.dp,end=4.dp),Clay)
        if(w.claimed==0L)Row(verticalAlignment=Alignment.CenterVertically){
            TextButton(enabled=free && !PostSeed.working,onClick={removing=true}){Text("Cancel")}
            TextButton(enabled=free && !PostSeed.working,onClick={vm.editWaiting(book,w)}){Text("Edit")}
            // A letter from a notification's reply box goes now already.
            if(!w.box)FilledTonalButton(onClick={vm.postWaitingNow(book,w)},enabled=free && on && hasKey && !PostSeed.working,
                colors=ButtonDefaults.filledTonalButtonColors(containerColor=Tint,contentColor=Leaf)){Text("Post now")}
        }
    }
    if(removing)AlertDialog(onDismissRequest={removing=false},title={Text("Cancel this letter?",fontFamily=Serif)},
        text={Text("It won’t be posted, and its words are removed from this phone. To change it, tap Edit instead.")},
        confirmButton={TextButton(onClick={removing=false;vm.cancelWaiting(book,w)}){Text("Remove letter")}},
        dismissButton={TextButton(onClick={removing=false}){Text("Keep waiting")}})
}

// In chat, after the last letter.
@Composable fun PostCards(vm:HomeModel,book:LetterBook,waiting:List<Waiting>,free:Boolean){
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(waiting){
        while(true){
            now=System.currentTimeMillis()
            // To the next letter's time, or half a minute.
            delay((waiting.map{it.due-now}.filter{it>0}.minOrNull() ?:30_000L).coerceIn(500L,30_000L))
        }
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(18.dp)){
        for(w in waiting)key(w.id){PostCard(vm,book,w,free,now,4)}
    }
}

// The Library row, only while something waits. It stays with the breaker off, so a waiting letter can be found.
@Composable fun OutboxRow(vm:HomeModel){
    val book=vm.book ?:return
    val waiting=rememberOutbox(vm,book).orEmpty()
    val first=waiting.firstOrNull() ?:return
    val now=System.currentTimeMillis()
    Options("Waiting to be posted",(if(waiting.size==1)"1 letter · " else waiting.size.toString()+" letters · next ")+
        (if(first.due<=now)"due now" else postWhen(first.due,now)),Icons.AutoMirrored.Outlined.ScheduleSend){vm.page=Page.OUTBOX}
}

@Composable fun OutboxPage(vm:HomeModel){
    val book=vm.book ?:return
    val app=vm.app
    val waiting=rememberOutbox(vm,book)
    val voice by app.voice.collectAsState()
    val meeting by app.meeting.collectAsState()
    val delayed by app.delayedTurn.collectAsState()
    val free=!vm.sending && !vm.busy && !voice.busy() && !meeting.active && delayed==null
    val on=app.allows(Module.POSTBOX)
    val provider=vm.latest?.routes?.active?.host?.label ?:"your AI provider"
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(Unit){while(true){delay(30_000L-System.currentTimeMillis()%30_000L);now=System.currentTimeMillis()}}
    Column(Modifier.fillMaxSize()){
        Header("Waiting to be posted",vm::closePage)
        if(waiting==null)LinearProgressIndicator(Modifier.fillMaxWidth())
        else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=17.dp)){
            Minor("Letters to "+book.displayName+" that you finished and set to post later. They wait on this phone and are posted in the order of their times. Nothing is on the tape until a letter is posted.")
            if(!on){
                Minor("Post it later is off in Circuit breakers. Nothing is posted until it is back on. You can still edit or cancel a letter.",
                    Modifier.padding(top=8.dp),Clay)
                TextButton(onClick={vm.page=Page.CONTROLS}){Text("Circuit breakers")}
            }
            Spacer(Modifier.height(18.dp))
            if(waiting.isEmpty()){
                Text("Nothing is waiting",color=Ink,fontFamily=Serif,fontSize=22.sp,modifier=Modifier.padding(bottom=6.dp))
                Minor("In chat, write a letter, then touch and hold Send and choose a time. Post it later, above the message box, does the same. "+
                    "It is for text letters: not with a photo, and not for a draft that Send would open something else for, such as Go or a web search.")
            }
            for(w in waiting)key(w.id){
                PostCard(vm,book,w,free,now,12)
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color=Rule)
                Spacer(Modifier.height(16.dp))
            }
            Spacer(Modifier.height(10.dp))
            Minor("Posting a letter sends it to $provider with the usual chat context, as Send does: a paid request, made even if Tally is closed. It needs a connection. On Android 12 and later it goes on time; battery saver or a restart can still delay it. "+
                "A letter waits while another exchange in this profile is still open, and is tried again a few minutes later. "+
                "Quiet hours and the background budget don’t hold these letters, because you chose their times.")
        }
    }
}
