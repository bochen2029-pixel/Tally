package org.wholemachine.tally

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.*

// Lane chapters: named parts for a long correspondence. This file keeps them (ChapterStore), runs the
// page (ChaptersModel, ChaptersPage) and draws them where they show: the quiet line in chat above a
// chapter's first letter, and the bound volume's Chapters option. What a chapter is, the pauses, the
// paid request and its answer are plain text work in ChapterText.kt.
//
// Splitting by pauses, renaming, merging and removing stay on the phone. "Let Tally name them" is the
// one paid request: made on an explicit tap, after a dialog that says what goes to which provider. Its
// answer changes nothing until the owner keeps it.

class ChapterStore(private val tape:Tape){
    fun list(book:String)=decodeChapters(tape.setting("chapters/"+book))
    fun save(book:String,chapters:List<Chapter>){tape.configure("chapters/"+book,encodeChapters(chapters))}
    // An answer that was paid for waits here until it is kept or discarded, also if Tally closes meanwhile.
    fun waiting(book:String)=decodeOffers(tape.setting("chapters-waiting/"+book))
    fun wait(book:String,offers:List<ChapterOffer>){tape.configure("chapters-waiting/"+book,if(offers.isEmpty())"" else encodeOffers(offers))}
}

// The Chapters page asks chat to show a letter through this holder, so the conversation model needs no new field.
// target: the profile and the letter.
object ChapterJump{ var target by mutableStateOf<Pair<String,String>?>(null) }

// For chat: the title to draw above each chapter's first letter, nothing while the breaker is off.
// A letter the Chapters page asked for is brought into view here as well.
@Composable fun rememberChapterMarks(vm:HomeModel,book:LetterBook,list:LazyListState,lead:Int):Map<String,String>{
    val jump=ChapterJump.target
    // The items before the letters (waiting parts, letters set to post later) as the list holds them when it scrolls.
    val before by rememberUpdatedState(lead)
    LaunchedEffect(jump,book.id){
        if(jump==null)return@LaunchedEffect
        try{
            val at=if(jump.first==book.id)book.letters.asReversed().indexOfFirst{it.id==jump.second} else -1
            if(at>=0){
                // The thread first settles on its newest letter, as it does whenever it appears.
                withFrameNanos{}
                list.scrollToItem(at+before)
                withFrameNanos{}
                // The thread runs upward from the newest letter, so an exchange lands with its end in view.
                // A long one moves down until its first lines, and the chapter line above them, show.
                val info=list.layoutInfo
                val item=info.visibleItemsInfo.firstOrNull{it.key==jump.second}
                val room=info.viewportSize.height-info.beforeContentPadding-info.afterContentPadding
                if(item!=null && room>0 && item.size>room)list.scrollToItem(at+before,item.size-room)
            }
        }finally{ChapterJump.target=null}
    }
    if(!vm.app.allows(Module.CHAPTERS))return emptyMap()
    val marks by produceState(emptyMap<String,String>(),book){
        value=withContext(Dispatchers.IO){runCatching{book.chapterMarks(ChapterStore(vm.app.tape).list(book.id))}.getOrDefault(emptyMap())}
    }
    return marks
}

@Composable fun ChapterDivider(title:String){
    Row(Modifier.fillMaxWidth().padding(bottom=18.dp).testTag("chapter-line"),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.Center){
        HorizontalDivider(Modifier.width(26.dp),color=Rule)
        Text(title,Modifier.weight(1f,fill=false).padding(horizontal=12.dp),color=Muted,fontFamily=Serif,fontStyle=FontStyle.Italic,
            fontSize=14.sp,lineHeight=19.sp,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
        HorizontalDivider(Modifier.width(26.dp),color=Rule)
    }
}

// For the bound volume: the chapters as they are named now. None while the breaker is off or nothing is kept.
@Composable fun rememberBookChapters(vm:HomeModel,book:LetterBook):List<Chapter>{
    if(!vm.app.allows(Module.CHAPTERS))return emptyList()
    val kept by produceState(emptyList<Chapter>(),book){
        value=withContext(Dispatchers.IO){runCatching{book.namedChapters(ChapterStore(vm.app.tape).list(book.id))}.getOrDefault(emptyList())}
    }
    return kept
}
@Composable fun BookChapters(book:LetterBook,kept:List<Chapter>,chosen:List<Exchange>,on:Boolean,change:(Boolean)->Unit){
    if(kept.isEmpty())return
    val n=remember(book,kept,chosen){chapterSpans(book.letters,kept,chosen).size}
    ChoiceRow("Chapters",when(n){
        0 -> "No chapter has a letter in this range."
        1 -> "1 chapter. A contents page follows the title page, and the chapter opens on a new page under its title."
        else -> "$n chapters. A contents page follows the title page, and each chapter opens on a new page under its title."
    },on && n>0,n>0,change)
}

// What the owner read in the dialog and what then goes: the request, the provider and the chapters it was built from.
class ChapterPending(val book:String,val ask:ChapterAsk,val route:ModelRoute,val spans:List<ChapterSpan>)
// Nothing was sent, and sending the same request again can't help: the owner starts again from the page.
private class ChapterStale(val human:String):Exception(human)

// Lives with the activity, so a request and the answer under review survive turning the phone.
class ChaptersModel(application:Application):AndroidViewModel(application){
    private val app=application as TallyApp
    private val io=Dispatchers.IO.limitedParallelism(1)
    var book by mutableStateOf("")
        private set
    var kept by mutableStateOf<List<Chapter>?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    // The proposal under review, by pauses or from an answer, and the lines still ticked.
    var offers by mutableStateOf<List<ChapterOffer>?>(null)
        private set
    var byPauses by mutableStateOf(false)
        private set
    var ticked by mutableStateOf(emptySet<String>())
        private set
    var working by mutableStateOf(false)
        private set
    var running by mutableStateOf(false)
        private set
    // The profile a running request belongs to. One runs at a time, also when the page is opened from another profile.
    var runningFor by mutableStateOf("")
        private set
    var asking by mutableStateOf<ChapterPending?>(null)
    var failure by mutableStateOf("")
        private set
    var note by mutableStateOf("")
        private set
    var retryable by mutableStateOf(false)
        private set
    var unsaved by mutableStateOf(false)
        private set
    private var transport:Transport?=null
    private var last:ChapterPending?=null
    val busy get()=working || running

    fun enter(id:String){
        if(book!=id){
            book=id;kept=null;failed=false;offers=null;ticked=emptySet();asking=null;failure="";note="";last=null;retryable=false;unsaved=false
        }
        viewModelScope.launch{
            val got=withContext(io){runCatching{ChapterStore(app.tape).let{it.list(id) to it.waiting(id)}}.getOrNull()}
            if(book!=id)return@launch
            failed=got==null
            if(got==null)return@launch
            kept=got.first
            if(offers==null && !running && got.second.isNotEmpty())review(got.second,false)
        }
    }
    private fun review(found:List<ChapterOffer>,pauses:Boolean){
        byPauses=pauses;offers=found;ticked=found.mapTo(hashSetOf()){it.start}
    }
    // One change to what is kept: read, change, tidy and write on one thread, then show it.
    private fun change(b:LetterBook,settled:Boolean=false,edit:(List<Chapter>)->List<Chapter>){
        if(working || b.id!=book)return
        working=true
        viewModelScope.launch{
            val next=withContext(io){runCatching{
                val store=ChapterStore(app.tape)
                b.tidyChapters(edit(store.list(b.id))).also{
                    store.save(b.id,it)
                    if(settled)store.wait(b.id,emptyList())
                }
            }.getOrNull()}
            working=false
            if(book!=b.id)return@launch
            unsaved=next==null
            if(next==null)return@launch
            kept=next
            if(settled){offers=null;ticked=emptySet()}
        }
    }
    // An emptied title goes back to following the chapter's dates. One that still reads as its dates never stopped.
    fun rename(b:LetterBook,span:ChapterSpan,title:String,words:String){
        val t=title.plain(CHAPTER_TITLE)
        val dated=t.isEmpty() || (span.chapter.dated && t==span.title)
        change(b){list->list.map{
            if(it.start==span.chapter.start)it.copy(title=if(dated)it.title else t,note=words.plain(CHAPTER_NOTE),dated=dated) else it
        }}
    }
    fun merge(b:LetterBook,start:String)=change(b){b.mergeChapter(it,start)}
    fun startAt(b:LetterBook,letter:String,title:String,words:String){
        val t=title.plain(CHAPTER_TITLE)
        change(b){list->list.filter{it.start!=letter}+Chapter(letter,t,words.plain(CHAPTER_NOTE),t.isEmpty())}
    }
    fun clear(b:LetterBook)=change(b){emptyList()}

    // Split by pauses: found on this phone, shown for review, kept only on a tap.
    fun split(b:LetterBook){
        val stored=kept ?:return
        if(busy || b.id!=book)return
        val view=b.chapterLetters()
        val found=pauseOffers(pauseBreaks(view,chapterSpans(b.letters,stored,view).mapTo(hashSetOf()){it.first.id}))
        failure="";retryable=false
        if(found.isEmpty())note="No new break: no pause of "+CHAPTER_PAUSE_DAYS+" days or more leaves at least "+CHAPTER_LEAST+" exchanges on each side."
        else{note="";review(found,true)}
    }
    fun tick(start:String,on:Boolean){ticked=if(on)ticked+start else ticked-start}
    fun keep(b:LetterBook){
        val chosen=offers?.filter{it.start in ticked} ?:return
        change(b,settled=true){applyOffers(it,chosen)}
    }
    fun discard(){
        val id=book
        val paid=!byPauses
        offers=null;ticked=emptySet()
        if(paid)viewModelScope.launch{withContext(io){runCatching{ChapterStore(app.tape).wait(id,emptyList())}}}
    }

    // Let Tally name them. The request is built first, so the dialog can say exactly what would go.
    fun prepare(b:LetterBook,route:ModelRoute){
        val stored=kept ?:return
        if(busy || b.id!=book || !app.allows(Module.CHAPTERS))return
        viewModelScope.launch{
            val p=withContext(Dispatchers.Default){runCatching{
                chapterAsk(b,stored)?.let{ChapterPending(b.id,it,route,chapterSpans(b.letters,stored,b.chapterLetters()))}
            }.getOrNull()}
            if(book==b.id && !busy)asking=p
        }
    }
    fun send(){
        val p=asking ?:return
        asking=null
        start(p)
    }
    // The same request goes again only while nothing it was built from has changed (chapterAskSame): otherwise, or with
    // another provider, the dialog shows the request as it stands now.
    fun retry(b:LetterBook,route:ModelRoute){
        val p=last ?:return
        val stored=kept ?:return
        if(busy || b.id!=book || b.id!=p.book)return
        viewModelScope.launch{
            val now=withContext(Dispatchers.Default){runCatching{
                chapterAsk(b,stored)?.let{ChapterPending(b.id,it,route,chapterSpans(b.letters,stored,b.chapterLetters()))}
            }.getOrNull()}
            if(book!=b.id || busy || last!==p)return@launch
            when{
                now==null -> {last=null;retryable=false}
                route==p.route && chapterAskSame(p.ask,now.ask) -> start(now)
                else -> asking=now
            }
        }
    }
    fun stop(){transport?.stop()}
    private fun start(p:ChapterPending){
        if(busy || !app.allows(Module.CHAPTERS))return
        val t=Transport(app.client)
        transport=t;running=true;runningFor=p.book;failure="";note="";last=p;retryable=false
        viewModelScope.launch{
            try{
                val found=withContext(Dispatchers.IO){
                    val account=app.tape.account() ?:throw ChapterStale("No AI provider key is saved, so nothing was sent. Add one in Settings first.")
                    if(account.route!=p.route)throw ChapterStale("Your AI provider changed after you read what would be sent, so nothing was sent. Start again.")
                    nameOffers(p.spans,parseChapterNames(t.receive(p.ask.frame,account){},p.ask.ids))
                }
                last=null
                // Paid for, so it waits for review even when the breaker (or Text only) went off meanwhile.
                withContext(io){runCatching{ChapterStore(app.tape).wait(p.book,found)}}
                if(book!=p.book || !app.allows(Module.CHAPTERS))return@launch
                if(found.isEmpty())note="The answer keeps every title as it is and suggests no new chapter." else review(found,false)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(e is ChapterStale)last=null
                if(book==p.book){
                    failure=when{
                        e is ChapterStale -> e.human
                        t.stopped -> "Stopped. A request that was already sent may still be billed."
                        e is RequestIssue -> e.human.removeSuffix(" Your message is saved.").removeSuffix(" Your message is still here.")
                        e is java.net.SocketTimeoutException -> "The connection timed out."
                        e is java.io.IOException -> "Couldn’t reach your AI provider."
                        else -> "The request didn’t finish."
                    }
                    retryable=e !is ChapterStale
                }
            }finally{
                if(transport===t){transport=null;running=false}
            }
        }
    }
    override fun onCleared(){
        transport?.stop()
        super.onCleared()
    }
}

private const val CHAPTERS_UNSAVED="Couldn’t save the chapters on this phone. Nothing was changed. Check free storage and try again."
private fun chaptersLabel(n:Int)=if(n==1)"1 chapter" else "$n chapters"
private fun chapterDay(e:Exchange)=e.volumeTime()?.toLocalDate()?.let{chapterDates(it,it,true)}.orEmpty()
private fun chapterFacts(s:ChapterSpan)=listOf(s.dates,volumeLettersLabel(s.count)).filter{it.isNotEmpty()}.joinToString(" · ")

@Composable fun ChaptersPage(vm:HomeModel){
    val book=vm.book ?:return
    val app=vm.app
    val name=book.displayName
    val desk=viewModel<ChaptersModel>()
    LaunchedEffect(book.id){desk.enter(book.id)}
    if(!app.allows(Module.CHAPTERS)){
        Column(Modifier.fillMaxSize()){
            Header("Chapters",vm::closePage)
            Column(Modifier.padding(edge)){
                Minor("Chapters are off in Circuit breakers. The chapters you kept stay on this phone.")
                TextButton(onClick={vm.page=Page.CONTROLS}){Text("Circuit breakers")}
            }
        }
        return
    }
    val stored=desk.kept
    if(desk.book!=book.id || stored==null){
        Column(Modifier.fillMaxSize()){
            Header("Chapters",vm::closePage)
            if(desk.failed)Minor("Couldn’t read the chapters on this phone. Reopen the page to try again.",Modifier.padding(edge),Clay)
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        return
    }
    val view=remember(book){book.chapterLetters()}
    val spans=remember(book,stored){chapterSpans(book.letters,stored,view)}
    val offers=desk.offers
    if(offers!=null){
        ChapterReview(vm,desk,book,stored,view,offers)
        return
    }
    var picking by rememberSaveable(book.id){mutableStateOf(false)}
    var editing by rememberSaveable(book.id){mutableStateOf<String?>(null)}
    var starting by rememberSaveable(book.id){mutableStateOf<String?>(null)}
    var merging by rememberSaveable(book.id){mutableStateOf<String?>(null)}
    var clearing by rememberSaveable(book.id){mutableStateOf(false)}
    BackHandler(picking){picking=false}
    if(picking)ChapterLetters(book,view,spans,{picking=false},{starting=it.id},{editing=it.chapter.start})
    else{
        val head=remember(view,spans){if(spans.isEmpty())0 else volumeCount(view.takeWhile{it.id!=spans.first().first.id})}
        val route=vm.latest?.routes?.active
        Column(Modifier.fillMaxSize()){
            Header("Chapters",vm::closePage)
            LazyColumn(Modifier.weight(1f).testTag("chapters"),contentPadding=PaddingValues(horizontal=edge,vertical=17.dp)){
                item(key="top"){
                    Label("Chapters · "+name)
                    Spacer(Modifier.height(7.dp))
                    Text(if(spans.isEmpty())"No chapters yet" else chaptersLabel(spans.size),fontFamily=Serif,fontSize=26.sp,color=Ink)
                    Minor("A long correspondence in named parts, the way a book of letters has them. A chapter shows as a quiet line above its first letter in chat and, if you choose, in the bound volume. Tap a chapter to open its first letter.",
                        Modifier.padding(top=6.dp,bottom=12.dp))
                    HorizontalDivider(color=Rule)
                }
                if(head>0)item(key="head"){
                    Minor("Before the first chapter · "+volumeLettersLabel(head),Modifier.padding(vertical=11.dp))
                    HorizontalDivider(color=Rule)
                }
                items(spans,key={it.chapter.start}){s->
                    Row(Modifier.fillMaxWidth().clickable(enabled=!desk.busy){ChapterJump.target=book.id to s.first.id;vm.closePage()}.padding(vertical=12.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text(s.title,color=Ink,fontFamily=Serif,fontSize=19.sp,lineHeight=25.sp)
                            Minor(chapterFacts(s))
                            if(s.chapter.note.isNotEmpty())Minor(s.chapter.note,color=Leaf)
                        }
                        Action(Icons.Outlined.Edit,"Edit "+s.title,!desk.busy){editing=s.chapter.start}
                    }
                    HorizontalDivider(color=Rule)
                }
                item(key="make"){
                    Spacer(Modifier.height(20.dp))
                    Label(if(spans.isEmpty())"Make chapters" else "More chapters")
                    if(view.isEmpty())Minor("Chapters are made of answered letters. Come back after the first reply.",Modifier.padding(vertical=10.dp))
                    else{
                        Options("Split by pauses","A break wherever the letters went quiet for "+CHAPTER_PAUSE_DAYS+" days or more, named by its dates. Found on this phone, at no cost.",
                            Icons.Outlined.HourglassEmpty){if(!desk.busy)desk.split(book)}
                        Options("Let $name name them",if(route==null)"Needs an AI provider key. Add one in Settings."
                            else "One paid request to "+route.host.label+". You read what would be sent first.",Icons.Outlined.AutoAwesome){
                            if(!desk.busy){if(route==null)vm.info="Add an AI provider key in Settings first." else desk.prepare(book,route)}
                        }
                        Options("Start a chapter at a letter","Pick the letter a new chapter begins with.",Icons.Outlined.Add){if(!desk.busy)picking=true}
                    }
                    if(desk.note.isNotEmpty())Minor(desk.note,Modifier.padding(top=8.dp),Leaf)
                    if(desk.unsaved)Minor(CHAPTERS_UNSAVED,Modifier.padding(top=8.dp),Clay)
                    if(desk.running)Column(Modifier.fillMaxWidth().padding(top=10.dp).clip(fieldShape).background(Tint).padding(horizontal=15.dp,vertical=9.dp)){
                        // A request made in another profile is that profile's, and says so.
                        val other=vm.latest?.editions?.firstOrNull{it.id==desk.runningFor}?.name.orEmpty().ifBlank{"Tally"}
                        ReplyActivity(if(desk.runningFor==book.id)"$name is reading the first lines" else "$other is reading the first lines of another correspondence",desk.runningFor)
                        TextButton(onClick={desk.stop()},contentPadding=PaddingValues(0.dp)){Text("Stop")}
                    }
                    if(desk.failure.isNotEmpty()){
                        Minor(if(desk.retryable)desk.failure+" Nothing was changed." else desk.failure,Modifier.padding(top=10.dp),Clay)
                        if(desk.retryable){
                            TextButton(onClick={if(route==null)vm.info="Add an AI provider key in Settings first." else desk.retry(book,route)},
                                enabled=!desk.busy,contentPadding=PaddingValues(0.dp)){Text("Retry")}
                            Minor("Retry sends the same request again, as one more paid request. If your letters, chapters or provider changed since, you read the new request first.")
                        }
                    }
                    if(stored.isNotEmpty()){
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick={clearing=true},enabled=!desk.busy,contentPadding=PaddingValues(0.dp)){Text("Remove all chapters",color=Clay)}
                    }
                    if(stored.size>spans.size)Minor((if(stored.size-spans.size==1)"1 chapter has" else (stored.size-spans.size).toString()+" chapters have")+
                        " no letter to show, because the letters are excluded in Memory. Restoring them brings the chapter back.")
                    Spacer(Modifier.height(18.dp))
                    Minor("Chapters are kept on this phone and travel in Keep a copy. Splitting by pauses, renaming, merging and removing never leave it. "+
                        "Only “Let $name name them” makes a request, after you confirm it, and its answer changes nothing until you keep it.")
                }
            }
        }
    }
    val edited=editing?.let{id->spans.indexOfFirst{it.chapter.start==id}}?.takeIf{it>=0}
    if(edited!=null){
        val s=spans[edited]
        ChapterEdit(s,edited==0,!desk.busy,{title,words->editing=null;desk.rename(book,s,title,words)},{editing=null;merging=s.chapter.start}){editing=null}
    }
    val begun=starting?.let{id->view.firstOrNull{it.id==id}}
    if(begun!=null)ChapterStart(book,begun,!desk.busy,{title,words->starting=null;picking=false;desk.startAt(book,begun.id,title,words)}){starting=null}
    val merged=merging?.let{id->spans.indexOfFirst{it.chapter.start==id}}?.takeIf{it>=0}
    if(merged!=null){
        val s=spans[merged]
        val before=spans.getOrNull(merged-1)
        AlertDialog(onDismissRequest={merging=null},containerColor=Paper,
            title={Text(if(before==null)"Remove this chapter?" else "Merge into the previous chapter?",fontFamily=Serif)},
            text={Text(if(before==null)"“"+s.title+"” is removed with its note. Its letters stay where they are, before the first chapter."
                else "The letters of “"+s.title+"” join “"+before.title+"”. This chapter’s title and note are removed. The letters don’t change.")},
            confirmButton={TextButton(onClick={merging=null;desk.merge(book,s.chapter.start)}){Text(if(before==null)"Remove" else "Merge")}},
            dismissButton={TextButton(onClick={merging=null}){Text("Cancel")}})
    }
    if(clearing)AlertDialog(onDismissRequest={clearing=false},containerColor=Paper,title={Text("Remove all chapters?",fontFamily=Serif)},
        text={Text("Every chapter of this correspondence is removed from this phone, with its title and note. The letters stay exactly as they are.")},
        confirmButton={TextButton(onClick={clearing=false;desk.clear(book)}){Text("Remove")}},
        dismissButton={TextButton(onClick={clearing=false}){Text("Cancel")}})
    desk.asking?.takeIf{it.book==book.id}?.let{p->
        AlertDialog(onDismissRequest={desk.asking=null},containerColor=Paper,title={Text("Let $name name them?",fontFamily=Serif)},
            text={Text(chapterReview(p.route,p.ask),Modifier.verticalScroll(rememberScrollState()))},
            confirmButton={TextButton(onClick={desk.send()}){Text("Send")}},
            dismissButton={TextButton(onClick={desk.asking=null}){Text("Cancel")}})
    }
}

// The proposal, before anything is kept: breaks found by pauses, or the titles and breaks of an answer.
@Composable private fun ChapterReview(vm:HomeModel,desk:ChaptersModel,book:LetterBook,stored:List<Chapter>,view:List<Exchange>,offers:List<ChapterOffer>){
    val name=book.displayName
    val pauses=desk.byPauses
    val chosen=remember(offers,desk.ticked){offers.filter{it.start in desk.ticked}}
    // The chapters as they would stand with the ticked lines kept, for each line's title, dates and size.
    val after=remember(book,stored,chosen){chapterSpans(book.letters,applyOffers(stored,chosen),view).associateBy{it.first.id}}
    val letters=remember(view){view.associateBy{it.id}}
    Column(Modifier.fillMaxSize()){
        Header("Review chapters",vm::closePage)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
            Label(if(pauses)"By pauses" else "From $name")
            Spacer(Modifier.height(7.dp))
            Text(if(pauses)"Where the letters went quiet" else "Titles to look over",fontFamily=Serif,fontSize=26.sp,color=Ink)
            Minor((if(pauses)"Each break follows "+CHAPTER_PAUSE_DAYS+" days or more without a letter, and every chapter keeps at least "+CHAPTER_LEAST+" exchanges. "
                else "$name read the dates and first lines you sent. ")+"Untick anything you’d rather not keep. "+
                (if(stored.isEmpty())"" else "Your other chapters stay as they are. ")+"Nothing changes until you keep these.",Modifier.padding(vertical=9.dp))
            for(o in offers){
                val on=o.start in desk.ticked
                val span=if(on)after[o.start] else null
                val day=letters[o.start]?.let(::chapterDay).orEmpty()
                // A title that only gave the dates isn't repeated after "Replaces".
                val facts=span?.let{if(o.target!=null && it.dates==o.old)volumeLettersLabel(it.count) else chapterFacts(it)}.orEmpty()
                fun told(s:String)=if(facts.isEmpty())s else "$s · $facts"
                ChapterOfferRow(o.title.ifEmpty{span?.title ?:day.ifEmpty{"A chapter"}},when{
                    !on && o.target!=null -> "Stays “"+o.old.orEmpty()+"”"
                    !on -> "Left out"
                    o.target!=null -> told("Replaces “"+o.old.orEmpty()+"”")
                    o.days>0 -> "After "+o.days+" quiet days · "+volumeLettersLabel(span?.count ?:0)
                    o.days==0 -> "From the first letter · "+volumeLettersLabel(span?.count ?:0)
                    else -> told("A new chapter")
                },on,!desk.working,"chapter-offer-"+o.start){desk.tick(o.start,it)}
                HorizontalDivider(color=Rule)
            }
        }
        HorizontalDivider(color=Rule)
        Column(Modifier.padding(horizontal=edge,vertical=10.dp)){
            if(desk.unsaved)Minor(CHAPTERS_UNSAVED,Modifier.padding(bottom=8.dp),Clay)
            MainButton(if(pauses)"Keep these chapters" else "Keep these titles",chosen.isNotEmpty() && !desk.working,false){desk.keep(book)}
            TextButton(onClick={desk.discard()},enabled=!desk.working){Text("Discard")}
        }
    }
}

@Composable private fun ChapterOfferRow(title:String,detail:String,checked:Boolean,enabled:Boolean,tag:String,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().testTag(tag).toggleable(checked,enabled=enabled,role=Role.Checkbox,onValueChange=change).padding(vertical=9.dp),
        verticalAlignment=Alignment.CenterVertically){
        Checkbox(checked,null,enabled=enabled)
        Column(Modifier.weight(1f).padding(start=8.dp)){
            Text(title,color=if(checked)Ink else Muted,fontFamily=Serif,fontSize=18.sp,lineHeight=24.sp)
            Minor(detail)
        }
    }
}

// The letters in order, oldest first as in chat, with each chapter's title above its first letter.
@Composable private fun ChapterLetters(book:LetterBook,view:List<Exchange>,spans:List<ChapterSpan>,close:()->Unit,
                                       pick:(Exchange)->Unit,edit:(ChapterSpan)->Unit){
    val name=book.displayName
    val opens=remember(spans){spans.associateBy{it.first.id}}
    val list=rememberLazyListState(view.size)
    Column(Modifier.fillMaxSize()){
        Header("Start a chapter",close)
        LazyColumn(Modifier.weight(1f).testTag("chapter-letters"),state=list,contentPadding=PaddingValues(horizontal=edge,vertical=12.dp)){
            item(key="about"){
                Minor("Tap the letter a new chapter begins with. The newest letters are at the end. Exchanges you excluded in Memory aren’t listed.",
                    Modifier.padding(bottom=8.dp))
            }
            items(view,key={it.id}){e->
                val span=opens[e.id]
                if(span!=null){
                    Spacer(Modifier.height(12.dp))
                    Label(span.title)
                }
                Column(Modifier.fillMaxWidth().clickable{if(span!=null)edit(span) else pick(e)}.testTag("chapter-letter-"+e.id).padding(vertical=11.dp)){
                    Text(if(e.outgoing)"$name wrote first" else "You · "+e.user.take(480).plain(110).ifBlank{"Photo"},
                        color=Ink,fontSize=15.sp,lineHeight=21.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(day(e.posted)+" · "+name+": "+e.answer.orEmpty().take(480).plain(100),color=Muted,fontSize=13.sp,lineHeight=19.sp,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                HorizontalDivider(color=Rule)
            }
        }
    }
}

@Composable private fun ChapterEdit(span:ChapterSpan,first:Boolean,free:Boolean,save:(String,String)->Unit,merge:()->Unit,close:()->Unit){
    var title by rememberSaveable(span.chapter.start){mutableStateOf(span.title)}
    var words by rememberSaveable(span.chapter.start){mutableStateOf(span.chapter.note)}
    AlertDialog(onDismissRequest=close,containerColor=Paper,title={Text("Chapter",fontFamily=Serif)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Minor(chapterFacts(span))
            OutlinedTextField(title,{title=chapterField(it,CHAPTER_TITLE)},Modifier.fillMaxWidth().padding(top=10.dp).testTag("chapter-title"),
                singleLine=true,shape=fieldShape,colors=lineColors(),label={Text("Title")})
            Minor("Up to "+CHAPTER_TITLE+" characters. Leave it empty to name the chapter by its dates.",Modifier.padding(top=4.dp))
            OutlinedTextField(words,{words=chapterField(it,CHAPTER_NOTE)},Modifier.fillMaxWidth().padding(top=10.dp).testTag("chapter-note"),
                singleLine=true,shape=fieldShape,colors=lineColors(),label={Text("Note · optional")})
            TextButton(onClick=merge,enabled=free,contentPadding=PaddingValues(0.dp)){
                Text(if(first)"Remove this chapter" else "Merge into the previous chapter",color=Clay)
            }
        }
    },confirmButton={TextButton(onClick={save(title,words)},enabled=free){Text("Save")}},
        dismissButton={TextButton(onClick=close){Text("Cancel")}})
}

@Composable private fun ChapterStart(book:LetterBook,e:Exchange,free:Boolean,start:(String,String)->Unit,close:()->Unit){
    var title by rememberSaveable(e.id){mutableStateOf("")}
    var words by rememberSaveable(e.id){mutableStateOf("")}
    AlertDialog(onDismissRequest=close,containerColor=Paper,title={Text("Start a chapter here?",fontFamily=Serif)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Minor(chapterDay(e)+" · "+(if(e.outgoing)book.displayName+" wrote first" else e.user.take(480).plain(90).ifBlank{"Photo"}))
            OutlinedTextField(title,{title=chapterField(it,CHAPTER_TITLE)},Modifier.fillMaxWidth().padding(top=10.dp).testTag("chapter-title"),
                singleLine=true,shape=fieldShape,colors=lineColors(),label={Text("Title")})
            Minor("Up to "+CHAPTER_TITLE+" characters. Leave it empty to name the chapter by its dates.",Modifier.padding(top=4.dp))
            OutlinedTextField(words,{words=chapterField(it,CHAPTER_NOTE)},Modifier.fillMaxWidth().padding(top=10.dp).testTag("chapter-note"),
                singleLine=true,shape=fieldShape,colors=lineColors(),label={Text("Note · optional")})
            Minor("This letter and those after it, up to the next chapter, become the new chapter.",Modifier.padding(top=8.dp))
        }
    },confirmButton={TextButton(onClick={start(title,words)},enabled=free){Text("Start chapter")}},
        dismissButton={TextButton(onClick=close){Text("Cancel")}})
}
