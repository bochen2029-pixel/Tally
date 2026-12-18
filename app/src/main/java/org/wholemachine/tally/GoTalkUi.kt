@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package org.wholemachine.tally

import android.net.ConnectivityManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The letters under the board. open: the thread shares the page with the board. typing: the letter field has focus,
// so the game bar steps aside while the keyboard is up, which leaves room for a 19 × 19 board on a small phone.
class GoTalkState(open:Boolean){
    var open by mutableStateOf(open)
    var typing by mutableStateOf(false)
}
// Open at first only where the whole board still fits above the open letters. The two share the page's height evenly,
// and the board's half has to hold the players, the board and the row under it: about 2 × board + 440 dp in all with
// the header, the game bar and the system bars. On a 411 × 914 dp phone the open letters hid the board's last two rows
// behind the game bar. So on a phone the letters start folded (the last lines of her latest reply and the message box)
// with the whole board above them, and the arrow opens them.
@Composable fun rememberGoTalk():GoTalkState{
    val screen=LocalConfiguration.current
    val board=minOf(screen.screenWidthDp-24,560)
    val tall=screen.screenHeightDp>=2*board+440
    return rememberSaveable(saver=Saver<GoTalkState,Boolean>({it.open},{GoTalkState(it)})){GoTalkState(tall)}
}
@Composable fun Modifier.goBar(talk:GoTalkState):Modifier=
    if(talk.typing && WindowInsets.isImeVisible)height(0.dp).clipToBounds() else this

private fun offline(app:TallyApp)=runCatching{app.getSystemService(ConnectivityManager::class.java).activeNetwork==null}.getOrDefault(false)

// The one line that says where the game stands while it isn't your turn, in plain words. A chosen move is never
// revealed, only when it arrives. offline: the board found no connection to ask with (GoPage asks itself after 5 s).
@Composable fun goStateLine(app:TallyApp,g:GoGame,now:Long,revision:Long,offline:Boolean=false):String{
    val held=remember(g.id,g.rev,revision){runCatching{Unattended.held(app).firstOrNull{it.ref=="go/"+g.id+"/"+g.rev}}.getOrNull()}
    return when(g.phase){
        GoPhase.READY->when{
            held!=null && held.at>now->g.name+" chooses around "+aroundTime(held.at,now)
            offline->g.name+" hasn’t been asked yet · waiting for a connection"
            else->g.name+" is choosing her move"
        }
        GoPhase.ASKING->g.name+" is choosing her move"
        GoPhase.SEALED->g.name+" has chosen a move · it arrives around "+aroundTime(g.due,now)
        GoPhase.FAILED->g.name+"’s request failed"
        else->g.describe()
    }
}

@Composable fun GoTalkSwitches(vm:HomeModel,book:LetterBook){
    val app=vm.app
    val scope=rememberCoroutineScope()
    var follow by remember(book.id){mutableStateOf(app.goFollows(book.id))}
    var show by remember(book.id){mutableStateOf(app.goShows(book.id))}
    val name=book.displayName
    ChoiceRow(name+" follows the game in chat","While a game is open, each letter carries a short note: the board as text, the last moves and whose move it is. Her moves also see your last few letters.",follow){on->
        follow=on
        scope.launch(Dispatchers.IO){runCatching{app.followGo(book.id,on)}}
    }
    ChoiceRow("Show "+name+" the board","Adds a small picture of the board to a letter when the position has changed since she last saw it. A photo of yours goes first.",show && follow,follow){on->
        show=on
        scope.launch(Dispatchers.IO){runCatching{app.showGo(book.id,on)}}
    }
}

// In chat, while a game is open: one slim row above the message box that opens the board.
@Composable fun GoStrip(vm:HomeModel,book:LetterBook){
    val app=vm.app
    if(!app.allows(Module.GO))return
    val revision by app.go.revision.collectAsState()
    val game by produceState<GoGame?>(null,book.id,revision){
        value=withContext(Dispatchers.IO){runCatching{app.go.games(book.id).firstOrNull{it.active}}.getOrNull()}
    }
    val now=System.currentTimeMillis()
    val g=game?.let{runCatching{it.tick(now)}.getOrDefault(it)}?.takeIf{it.active} ?:return
    val line=when(g.phase){
        GoPhase.YOURS->"your move"
        GoPhase.SEALED->g.name+" plays around "+aroundTime(g.due,now)
        GoPhase.FAILED->g.name+"’s request failed · Retry on the board"
        GoPhase.COUNT->"count the board"
        GoPhase.READY->if(offline(app))"waiting for a connection" else g.name+" is choosing"
        else->g.name+" is choosing"
    }
    Row(Modifier.fillMaxWidth().clickable(enabled=!vm.busy){vm.openGo(book.id)}.padding(horizontal=edge,vertical=5.dp).testTag("go-strip"),
        verticalAlignment=Alignment.CenterVertically){
        Icon(Icons.Outlined.GridOn,null,Modifier.size(17.dp),tint=Leaf)
        Text("Go · "+line,Modifier.weight(1f).padding(start=8.dp),fontSize=13.sp,color=Leaf,maxLines=1,overflow=TextOverflow.Ellipsis)
        Icon(Icons.Outlined.ChevronRight,"Open the Go board",Modifier.size(18.dp),tint=Muted)
    }
}

// Under a letter that carried a picture of the board. Tapping it draws that position again from the game record.
@Composable fun BoardSeenLine(vm:HomeModel,e:Exchange,modifier:Modifier=Modifier){
    val app=vm.app
    // The receipt is kept as the reply arrives, a moment before it is saved: only an answered letter shows it.
    if(!app.allows(Module.GO) || e.answer==null)return
    val seen by produceState<BoardSeen?>(null,e.id){value=withContext(Dispatchers.IO){app.boardSeen(e.id)}}
    var open by remember(e.id){mutableStateOf(false)}
    val s=seen ?:return
    val name=vm.book?.displayName ?:"Tally"
    Row(modifier.clip(RoundedCornerShape(8.dp)).clickable{open=true}.padding(horizontal=4.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(Icons.Outlined.GridOn,null,Modifier.size(14.dp),tint=Muted)
        Text(name+" saw the board · "+(if(s.move==0)"before the first move" else "move "+s.move),Modifier.padding(start=6.dp),fontSize=12.sp,color=Muted)
    }
    if(open)SeenBoard(app,s,name){open=false}
}
private class BoardDrawn(val image:ImageBitmap?)
@Composable private fun SeenBoard(app:TallyApp,s:BoardSeen,name:String,close:()->Unit){
    val drawn by produceState<BoardDrawn?>(null,s){
        value=withContext(Dispatchers.IO){BoardDrawn(runCatching{
            val g=requireNotNull(app.go.get(s.game))
            val count=s.move.coerceIn(0,g.moves.size)
            boardPicture(GoGrid(g.n).replay(g.moves,count),g.moves.getOrNull(count-1)?.point ?:PASS).asImageBitmap()
        }.getOrNull())}
    }
    Dialog(onDismissRequest=close){
        Column(Modifier.clip(RoundedCornerShape(24.dp)).background(Paper).padding(17.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Label("What "+name+" saw")
                Spacer(Modifier.weight(1f))
                Action(Icons.Outlined.Close,"Close",action=close)
            }
            val image=drawn?.image
            if(image!=null)Image(image,"The board at move "+s.move,Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)))
            else if(drawn!=null)Minor("This game is no longer on this phone.")
            else Box(Modifier.fillMaxWidth().aspectRatio(1f))
            Minor((if(s.move==0)"Before the first move" else "Move "+s.move)+" · drawn again from the game record. The picture went with your letter once and is never sent again.",
                Modifier.padding(top=10.dp))
        }
    }
}

private sealed interface Said{val at:Long}
private class SaidLetter(val e:Exchange,override val at:Long):Said
private class SaidNote(val game:GoGame,val index:Int,override val at:Long):Said
// Letters and the notes left with stones, in the order they were written. Display only: notes never reach the tape.
private fun said(letters:List<Exchange>,times:Map<String,Long>,game:GoGame?):List<Said>{
    var t=0L
    val out=mutableListOf<Said>()
    for(e in letters){t=maxOf(t,times[e.id] ?:e.posted);out+=SaidLetter(e,t)}
    val from=out.firstOrNull()?.at ?:0L
    if(game!=null && game.phase!=GoPhase.REVIEW)game.moves.forEachIndexed{i,m->
        if(m.note.isNotBlank() && m.at>0L && m.at>=from)out+=SaidNote(game,i,m.at)
    }
    return out.sortedBy{it.at}
}
private fun tail(s:String):String{
    val t=s.trim()
    if(t.length<=170)return t
    val cut=t.takeLast(170)
    return "…"+cut.substring(cut.indexOf(' ').coerceAtLeast(0)).trimStart()
}

// The conversation on the Go page: this profile's latest letters from the same tape, replies streaming as in chat, and a
// message box. A letter sent here is sent exactly as one from chat. Playing a stone and sending never wait for each other.
@Composable fun ColumnScope.GoTalk(vm:HomeModel,book:LetterBook,game:GoGame?,talk:GoTalkState){
    val app=vm.app
    // Leaving Tally stops a reply that is being read aloud, and the screen's own timeout counts as leaving.
    // So the screen stays on while one is read here, as it does in chat (Chat.kt).
    val view=LocalView.current
    DisposableEffect(view,vm.playing!=null){
        val before=view.keepScreenOn
        if(vm.playing!=null)view.keepScreenOn=true
        onDispose{view.keepScreenOn=before}
    }
    val snapshot=vm.latest ?:return
    val voice by app.voice.collectAsState()
    val meeting by app.meeting.collectAsState()
    val delayed by app.delayedTurn.collectAsState()
    val listening=voice.busy()
    val writable=!vm.sending && !vm.busy && !listening && !meeting.active && delayed==null
    val free=writable && vm.playing==null
    val pending=book.pending
    val name=book.displayName
    var settings by remember{mutableStateOf(false)}
    val letters=remember(book.letters){book.letters.filter{!it.abandoned}.takeLast(30)}
    val times by produceState(emptyMap<String,Long>(),book.id,book.letters.size){value=withContext(Dispatchers.IO){app.letterTimes(book.id)}}
    val thread=remember(letters,times,game?.id,game?.rev){said(letters,times,game)}
    val list=rememberLazyListState()
    LaunchedEffect(talk.open,thread.size,vm.reply.isEmpty()){if(talk.open)list.scrollToItem(0)}
    LifecycleResumeEffect(book.id,letters.lastOrNull()?.answer){
        lookedAt(app,book.id)
        onPauseOrDispose{lookedAt(app,book.id)}
    }
    HorizontalDivider(color=Rule)
    Column(Modifier.fillMaxWidth().then(if(talk.open)Modifier.weight(1f) else Modifier).background(Sheet)){
        Row(Modifier.fillMaxWidth().padding(start=16.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
            Text("Letters with "+name,Modifier.weight(1f),fontSize=14.sp,color=Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
            Action(Icons.Outlined.Tune,"Letters and the board"){settings=true}
            Action(if(talk.open)Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,if(talk.open)"Hide letters" else "Show letters"){talk.open=!talk.open}
        }
        if(talk.open){
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("go-thread"),state=list,reverseLayout=true,
                contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(14.dp,Alignment.Bottom)){
                if(book.queued.isNotEmpty() && !vm.sending)item(key="waiting"){PartBubbles(book.queued)}
                items(thread.asReversed(),key={when(it){is SaidLetter->"l"+it.e.id;is SaidNote->"n"+it.game.id+it.index}}){item->
                    when(item){
                        is SaidLetter->TalkLetter(vm,book,item.e,voice,free,delayed)
                        is SaidNote->TalkNote(book,item)
                    }
                }
                if(thread.isEmpty() && book.queued.isEmpty())item(key="empty"){
                    Minor("No letters yet. What you write here joins your conversation.",Modifier.fillMaxWidth().padding(6.dp))
                }
            }
        }else Latest(vm,book,letters,voice)
        if(voice.mode.isNotEmpty() || voice.status.isNotBlank())VoiceBanner(vm,voice)
        val heard=voice.draft
        if(heard!=null && voice.book==book.id && voice.mode.isEmpty())
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                Text(heard,Modifier.weight(1f),color=Ink,fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                TextButton(onClick={
                    vm.changeDraft(listOf(vm.draft,heard).filter{it.isNotBlank()}.joinToString(" "))
                    app.voice.value=VoiceState()
                },enabled=writable){Text("Use transcript")}
            }
        if(vm.photo!=null)Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
            Icon(Icons.Outlined.Image,null,Modifier.size(17.dp),tint=Leaf)
            Minor("Your photo goes with this letter",Modifier.weight(1f).padding(start=8.dp))
            Action(Icons.Outlined.Close,"Remove photo",free){vm.photo=null}
        }
        // An enclosure waiting in chat's message box goes with the next letter, written here or there (Enclosures.kt).
        vm.enclosing?.let{e->Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
            Icon(Icons.Outlined.Description,null,Modifier.size(17.dp),tint=Leaf)
            Minor("Enclosure · "+e.name+" goes with this letter",Modifier.weight(1f).padding(start=8.dp))
            Action(Icons.Outlined.Close,"Remove enclosure",free){vm.enclose.staged=null}
        }}
        if(book.queued.isNotEmpty() && !vm.sending)Minor((if(book.queued.size==1)"1 waiting part goes" else book.queued.size.toString()+" waiting parts go")+" with this letter.",
            Modifier.padding(horizontal=16.dp))
        val ready=writable && pending==null && snapshot.keySet && (vm.draft.isNotBlank() || vm.photo!=null || book.queued.isNotEmpty())
        val hint=when{
            !snapshot.keySet->"Add a chat key in Settings to write"
            pending!=null->"Retry or edit the letter above"
            vm.sending || delayed!=null->"Receiving…"
            listening->"Hands-free is listening"
            else->"Write to "+name+"…"
        }
        Row(Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,top=4.dp,bottom=10.dp).clip(RoundedCornerShape(24.dp)).background(Paper)
            .border(1.dp,Rule,RoundedCornerShape(24.dp)).padding(start=14.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
            BasicTextField(vm.draft,vm::changeDraft,Modifier.weight(1f).padding(vertical=11.dp).testTag("go-letter")
                .semantics{contentDescription="Letter to "+name}.onFocusChanged{talk.typing=it.isFocused},
                enabled=writable && pending==null && snapshot.keySet,maxLines=4,cursorBrush=SolidColor(Leaf),
                keyboardOptions=KeyboardOptions(capitalization=KeyboardCapitalization.Sentences),
                textStyle=TextStyle(fontSize=16.sp,lineHeight=22.sp,color=Ink),
                decorationBox={field->
                    Box{
                        if(vm.draft.isEmpty())Text(hint,color=Muted,fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        field()
                    }
                })
            IconButton(onClick={if(vm.sending)vm.stop() else{if(vm.playing!=null)vm.stopReading();vm.send()}},enabled=ready || vm.sending){
                Box(Modifier.size(38.dp).background(if(ready || vm.sending)Leaf else Tint,CircleShape),contentAlignment=Alignment.Center){
                    Icon(if(vm.sending)Icons.Outlined.Stop else Icons.Outlined.ArrowUpward,if(vm.sending)"Stop reply" else "Send letter",
                        tint=if(ready || vm.sending)OnLeaf else Muted)
                }
            }
        }
    }
    if(settings)AlertDialog(onDismissRequest={settings=false},title={Text("Letters and the board",fontFamily=Serif)},
        text={Column(Modifier.verticalScroll(rememberScrollState())){GoTalkSwitches(vm,book)}},
        confirmButton={TextButton(onClick={settings=false}){Text("Done")}})
}

// Collapsed: the last lines of the latest reply, or of the one being written now.
@Composable private fun Latest(vm:HomeModel,book:LetterBook,letters:List<Exchange>,voice:VoiceState){
    val newest=letters.lastOrNull()
    val live=if(newest?.canResume==true)(if(vm.sending)vm.reply else if(voice.mode.isNotEmpty())voice.answer else "") else ""
    val words=live.ifBlank{letters.lastOrNull{it.answer!=null}?.answer.orEmpty()}
    Column(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,bottom=4.dp)){
        if(newest?.canResume==true && live.isBlank()){
            if(vm.sending)ReplyActivity(vm.reviewStage,newest.id)
            else if(voice.mode.isNotEmpty())ReplyActivity(voice.status,newest.id)
            else Minor(newest.failure ?:"Your last letter wasn’t answered. Show the letters to retry or edit it.",color=Clay)
        }
        if(words.isNotBlank())Text(tail(book.replies.forReader(words)),color=Ink,fontFamily=Serif,fontSize=15.sp,lineHeight=21.sp,
            maxLines=3,overflow=TextOverflow.Ellipsis)
        else if(newest==null)Minor("Write to "+book.displayName+" here. Letters sent from the board join your conversation.")
    }
}

@Composable private fun TalkLetter(vm:HomeModel,book:LetterBook,e:Exchange,voice:VoiceState,free:Boolean,delayed:String?){
    Column(Modifier.fillMaxWidth()){
        if(!e.outgoing){
            Box(Modifier.padding(start=40.dp).align(Alignment.End).clip(RoundedCornerShape(16.dp,16.dp,4.dp,16.dp)).background(Tint)
                .padding(horizontal=13.dp,vertical=9.dp)){
                Column{
                    if(e.photo!=null)Minor("With a photo")
                    if(e.user.isNotBlank())SelectionContainer{Text(e.user,color=Ink,fontSize=15.sp,lineHeight=21.sp)}
                }
            }
            BoardSeenLine(vm,e,Modifier.align(Alignment.End))
        }
        val body=e.answer ?:when{
            !e.canResume->""
            vm.sending->vm.reply
            voice.mode.isNotEmpty()->voice.answer
            else->""
        }
        when{
            e.unanswered->PauseReceipt(vm,e,book.resting?.id==e.id,free,delayed==e.id)
            e.answer!=null || (e.canResume && (vm.sending || voice.mode.isNotEmpty() || delayed==e.id))->{
                if(e.outgoing)Minor(if(isErrand(e.id))"Errand" else "Revisited",color=Clay)
                if(body.isEmpty()){
                    if(vm.sending)ReplyActivity(vm.reviewStage,e.id)
                    else if(voice.mode.isNotEmpty())ReplyActivity(voice.status,e.id)
                    else Minor("Writing a reply…")
                    if(vm.choosing)TextButton(onClick=vm::skipChoice){Text("Answer now")}
                }else SelectionContainer{
                    Text(book.replies.displayReply(body,e.answer==null),Modifier.padding(top=4.dp),color=Ink,fontFamily=Serif,fontSize=17.sp,lineHeight=25.sp)
                }
            }
            e.canResume->{
                Minor(e.failure ?:"This exchange was interrupted. It won’t resend automatically.",color=Clay)
                Row(verticalAlignment=Alignment.CenterVertically){
                    if(e.recordRefs.isBlank() && !e.browserTurn)TextButton(onClick={vm.send(true)},enabled=free){Text("Retry")}
                    TextButton(onClick=vm::editFailed,enabled=free){Text("Edit message")}
                }
            }
        }
    }
}

@Composable private fun TalkNote(book:LetterBook,n:SaidNote){
    val g=n.game
    val side=sideOf(n.index)
    val m=g.moves[n.index]
    Column(Modifier.fillMaxWidth().padding(horizontal=26.dp),horizontalAlignment=Alignment.CenterHorizontally){
        Row(verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.size(10.dp).clip(CircleShape).background(if(side=='B')Color(0xFF191D1B) else Color(0xFFFFFCF5)).border(1.dp,Muted,CircleShape))
            Text((if(side==g.human)"You" else g.name)+" · move "+(n.index+1)+" · "+(if(m.point==PASS)"a pass" else vertex(m.point,g.n)),
                Modifier.padding(start=6.dp),fontSize=12.sp,color=Clay)
        }
        Text(book.replies.forReader(m.note),Modifier.padding(top=3.dp),textAlign=TextAlign.Center,fontFamily=Serif,fontStyle=FontStyle.Italic,
            fontSize=15.sp,lineHeight=21.sp,color=Ink)
    }
}
