package org.wholemachine.tally

import android.app.Application
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.*

// Lane trial: try a draft prompt on one letter. One request on the usual chat wire: the prompt editor's text as the
// system prompt and one letter of the owner's choice, with the few exchanges before it only when the owner asks.
// The reply shows on the page and is kept nowhere: nothing goes on the tape, into memory, onto a letter list or into
// chat. The profile's display rules apply to it (Remove em dashes). Length cues, reply review, Room for quiet,
// recall, web, records and the date line do not run. The usage meter counts the call like any other.

const val TRIAL_LIST=30
const val TRIAL_BEFORE=6

// The owner's own letters a trial can answer, newest first. Excluded and set-aside exchanges stay out, and so do
// letters with a photo: a trial sends words only.
fun trialLetters(book:LetterBook):List<Exchange> = book.visibleHistory().asReversed().asSequence()
    .filter{!it.outgoing && !it.abandoned && it.photo==null && it.user.isNotBlank()}.take(TRIAL_LIST).toList()

// Where the letter stands: the book as a real send would see it just before that letter, with the draft as its
// prompt. A draft that differs from the saved prompt would be a new revision, and an unanswered letter written under
// an old revision doesn't carry into a new one.
private class TrialSpot(val source:Exchange?,val letter:String,val scene:LetterBook)
private fun trialSpot(book:LetterBook,draft:String,past:String?,typed:String):TrialSpot?{
    if(draft.isBlank() || draft.length>MAX_PROMPT)return null
    val source=if(past==null)null else trialLetters(book).firstOrNull{it.id==past} ?:return null
    val letter=source?.user ?:typed
    if(letter.isBlank() || letter.length>MAX_LETTER)return null
    val at=if(source==null)book.letters.size else book.letters.indexOfFirst{it.id==source.id}
    return TrialSpot(source,letter,book.copy(prompt=draft,letters=book.letters.subList(0,at),
        versions=if(draft==book.prompt)book.versions else book.versions+draft))
}
// The last n exchanges the owner began, with any letter Tally wrote first after them.
private fun List<Exchange>.lastExchanges(n:Int):List<Exchange>{
    var count=0
    for(i in indices.reversed())if(!this[i].outgoing && ++count==n)return subList(i,size)
    return this
}
// Off: the draft and the one letter. On: the builder a real send uses, without recall, keeps the exchanges that
// preceded the letter, the last TRIAL_BEFORE of them. Never web results, records, a recording note, a photo, a length
// cue or a date line.
private fun TrialSpot.request(context:Boolean):Frame{
    if(!context)return frame(scene.prompt,emptyList(),letter)
    val all=conversation(scene,letter,false)
    val tail=all.pairs.lastExchanges(TRIAL_BEFORE)
    return all.copy(pairs=tail,omitted=all.omitted+all.pairs.size-tail.size)
}

// One trial, ready to send. before: the owner's letters that go ahead of this one, each with its reply. carried: an
// unanswered letter of the owner's rides in the same turn, as it would in chat.
class TrialPlan(val frame:Frame,val letter:String,val source:Exchange?,val before:Int,val carried:Boolean)
// past names one of trialLetters. Without it the typed test letter stands after everything in the book.
fun trialPlan(book:LetterBook,draft:String,past:String?,typed:String,context:Boolean):TrialPlan?{
    val spot=trialSpot(book,draft,past,typed) ?:return null
    val f=runCatching{spot.request(context)}.getOrNull() ?:return null
    return TrialPlan(f,spot.letter,spot.source,f.pairs.count{!it.outgoing},f.fresh!=spot.letter)
}
fun trialFrame(book:LetterBook,draft:String,past:String?,typed:String,context:Boolean):Frame? =
    trialPlan(book,draft,past,typed,context)?.frame

// Exactly what goes where, before it happens.
fun trialReview(r:ModelRoute,p:TrialPlan):String=specialistName(r)+" · "+r.model+" receives the draft prompt and this letter"+
    when(p.before){0->"";1->" and the letter before it with its reply";else->" and the "+p.before+" letters before it with their replies"}+"."+
    (if(p.carried)" An unanswered letter of yours goes with it, as it would in chat." else "")+
    " One paid request. The reply isn’t saved."
fun trialSent(p:TrialPlan):String="Sent with the draft prompt"+
    when(p.before){0->if(p.carried)"" else " alone";1->" and the exchange before it";else->" and the "+p.before+" exchanges before it"}+"."+
    (if(p.carried)" An unanswered letter of yours went with it." else "")
// The page's own lines with the switch on, and above Try it. An unanswered letter that rides along is named here as
// the dialog names it, so the page never says "nothing else" while it goes.
fun trialSwitch(p:TrialPlan):String=when(p.before){
    0->if(p.carried)"On: nothing comes before this letter, but an unanswered letter of yours goes with it, as it would in chat."
        else "On, but nothing comes before this letter. Only the draft prompt and the letter are sent."
    else->"On: "+(if(p.before==1)"the exchange before this letter goes" else "the "+p.before+" exchanges before this letter go")+
        " too, built as for a real reply. No recalled letters, web results, records or date line."+
        (if(p.carried)" An unanswered letter of yours goes with it." else "")
}
fun trialAbout(p:TrialPlan):String=when(p.before){
    0->if(p.carried)"The draft prompt, this letter and an unanswered letter of yours that goes with it will be sent."
        else "The draft prompt and this letter will be sent, and nothing else."
    else->"The draft prompt, this letter and "+(if(p.before==1)"the exchange" else "the "+p.before+" exchanges")+" before it will be sent."+
        (if(p.carried)" An unanswered letter of yours goes with it." else "")
}

// The wire’s messages speak of a saved letter. A trial saves nothing, so that ending comes off.
private val savedNote=Regex(""" Your (?:message|letter) is (?:saved|still here)\.$""")
fun trialFailure(e:Throwable,stopped:Boolean,provider:String):String=when{
    stopped->"Stopped. A request that was already sent may still be billed."
    e is RequestIssue->savedNote.replace(e.human,"")
    e is java.net.SocketTimeoutException->"The connection timed out. Try again."
    e is java.io.IOException->"Couldn’t reach "+provider+". Check the network and try again."
    else->"The trial didn’t finish. Try again."
}

// Lives with the activity, so a turn of the phone keeps a trial and its reply. Leaving the page stops the request
// and forgets the reply. The chosen letter and the switch stay for the next visit, in memory only.
class TrialModel(application:Application):AndroidViewModel(application){
    private val app=application as TallyApp
    var book by mutableStateOf("")
        private set
    var past by mutableStateOf<String?>(null)
        private set
    var own by mutableStateOf(false)
        private set
    var typed by mutableStateOf("")
    var context by mutableStateOf(false)
    var asking by mutableStateOf<TrialPlan?>(null)
        private set
    var shown by mutableStateOf<TrialPlan?>(null)
        private set
    var running by mutableStateOf(false)
        private set
    var live by mutableStateOf("")
        private set
    var reply by mutableStateOf<String?>(null)
        private set
    var failure by mutableStateOf("")
        private set
    private var transport:Transport?=null
    // The request the owner confirmed on this visit, and the connection it went to.
    private var agreed:Pair<Frame,ModelRoute>?=null

    fun enter(id:String){
        if(book==id)return
        leave()
        past=null;own=false;typed="";context=false
        book=id
    }
    fun choose(id:String?){own=id==null;past=id}
    // Try it, Try again and Retry. The request already confirmed goes again without asking. A changed prompt, letter,
    // set of letters before it or connection asks first.
    fun ask(plan:TrialPlan,route:ModelRoute){
        if(running)return
        if(agreed==(plan.frame to route))start(plan,route) else asking=plan
    }
    fun again(route:ModelRoute){shown?.let{ask(it,route)}}
    fun confirm(plan:TrialPlan,route:ModelRoute){
        agreed=plan.frame to route
        start(plan,route)
    }
    fun dismiss(){asking=null}
    // One request. Nothing is written anywhere: the reply stays in this object until the page is left.
    private fun start(plan:TrialPlan,route:ModelRoute){
        if(running)return
        val t=Transport(app.client)
        transport=t;asking=null;shown=plan;running=true;live="";reply=null;failure=""
        viewModelScope.launch{
            var text:String?=null
            var problem=""
            try{
                text=withContext(Dispatchers.IO){
                    if(!app.allows(Module.TRIAL))throw RequestIssue("Try a voice is off in Circuit breakers.")
                    // A profile of another time tries the voice with its era's writer, as its letters go (Era.kt).
                    val era=app.era(book)?.takeIf{it.route==route}
                    val secret=app.connection(book) ?:throw RequestIssue(era?.missing ?:"Add an AI provider key in Settings, then try again.")
                    if((era?.route ?:secret.route)!=route)throw RequestIssue("The connection changed. Go back to the editor and try again.")
                    ReplyFeed{if(transport===t)live=it}.use{feed->t.receive(plan.frame.copy(era=era),secret){feed.add(it)}}
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){problem=trialFailure(e,t.stopped,specialistName(route))}
            if(transport!==t)return@launch
            transport=null;running=false;live="";reply=text;failure=problem
        }
    }
    fun stop(){transport?.stop()}
    // Try another letter: stops a running request and forgets the reply. The chosen letter stays.
    fun back(){
        transport?.stop()
        transport=null;asking=null;shown=null;running=false;live="";reply=null;failure=""
    }
    // The page was left. The next trial asks again before it sends.
    fun leave(){back();agreed=null}
    override fun onCleared(){
        transport?.stop()
        super.onCleared()
    }
}

// In the prompt editor, above its own buttons: shown when the breaker is on and a chat key is saved.
@Composable fun TryVoice(vm:HomeModel){
    if(!vm.app.allows(Module.TRIAL) || vm.latest?.keySet!=true || vm.book==null)return
    val draft=vm.promptEdit
    val keyboard=LocalSoftwareKeyboardController.current
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
        TextButton(enabled=draft.isNotBlank() && draft.length<=MAX_PROMPT && !vm.busy,onClick={keyboard?.hide();vm.page=Page.TRIAL}){
            Icon(Icons.Outlined.RecordVoiceOver,null,Modifier.size(18.dp))
            Text("Try this voice",Modifier.padding(start=7.dp))
        }
        Spacer(Modifier.weight(1f))
        Minor("One letter · the reply isn’t saved",Modifier.padding(end=12.dp))
    }
    HorizontalDivider(color=Rule)
}

@Composable private fun TrialLetterRow(title:String,detail:String,selected:Boolean,tag:String,pick:()->Unit){
    Row(Modifier.fillMaxWidth().testTag(tag).selectable(selected,role=Role.RadioButton,onClick=pick).padding(vertical=8.dp),
        verticalAlignment=Alignment.Top){
        RadioButton(selected,null)
        Column(Modifier.weight(1f).padding(start=10.dp)){
            Text(title,color=Ink,fontSize=15.sp,lineHeight=21.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(detail.isNotBlank())Text(detail,color=Muted,fontSize=13.sp,lineHeight=19.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable fun TrialPage(vm:HomeModel){
    val book=vm.book ?:return
    val desk=viewModel<TrialModel>()
    LaunchedEffect(book.id){desk.enter(book.id)}
    // A turn of the phone keeps the trial. Leaving the page ends it.
    DisposableEffect(desk){onDispose{if(vm.page!=Page.TRIAL)desk.leave()}}
    if(desk.book!=book.id){
        Column(Modifier.fillMaxSize()){Header("Try a voice",vm::closePage)}
        return
    }
    // From New correspondence the draft is for a profile with no letters yet: only the draft and the letter go, and
    // the reply shows without the open profile's display rules. The open profile's letters are offered as samples.
    val unstarted=vm.returnTo!=Page.SETTINGS
    val name=if(unstarted)vm.profileName.trim().ifBlank{"Tally"} else book.displayName
    // An open profile of another time tries its era's writer (Era.kt); a draft for a new correspondence, the connection.
    val era=remember(book.id,unstarted){if(unstarted)null else vm.app.era(book.id)}
    val route=(era?.route ?:vm.latest?.routes?.active)?.takeIf{vm.app.allows(Module.TRIAL)}
    val shown=desk.shown
    if(shown==null)TrialChooser(vm,desk,book,unstarted,route,name)
    else TrialOutcome(vm,desk,book,if(unstarted)ReplySettings() else book.replies,shown,route,name)
    val ask=desk.asking
    if(ask!=null && route!=null)AlertDialog(onDismissRequest=desk::dismiss,containerColor=Paper,
        title={Text("Try this voice?",fontFamily=Serif)},
        text={Text(trialReview(route,ask),Modifier.verticalScroll(rememberScrollState()))},
        confirmButton={TextButton(onClick={desk.confirm(ask,route)},modifier=Modifier.testTag("trial-confirm")){Text("Try it")}},
        dismissButton={TextButton(onClick=desk::dismiss){Text("Cancel")}})
}

// Choose the letter and whether the exchanges before it go too.
@Composable private fun TrialChooser(vm:HomeModel,desk:TrialModel,book:LetterBook,unstarted:Boolean,route:ModelRoute?,name:String){
    val keyboard=LocalSoftwareKeyboardController.current
    val on=vm.app.allows(Module.TRIAL)
    val draft=vm.promptEdit
    val letters=remember(book){trialLetters(book)}
    val pictured=remember(book){book.letters.any{!it.outgoing && !it.abandoned && it.photo!=null}}
    val own=desk.own || letters.isEmpty()
    val past=if(own)null else desk.past?.takeIf{id->letters.any{it.id==id}}
    val context=desk.context && !unstarted
    val words=if(own)desk.typed else ""
    val plan=remember(book,draft,own,past,words,context){if(own || past!=null)trialPlan(book,draft,past,words,context) else null}
    Column(Modifier.fillMaxSize()){
        Header("Try a voice",vm::closePage)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
            Label("Draft voice · "+name)
            Spacer(Modifier.height(8.dp))
            Text("Hear it on one letter",fontFamily=Serif,fontSize=27.sp,color=Ink)
            Minor(name+" answers one letter with the prompt as it stands in the editor, saved or not. The reply shows on this page only. "+
                "Nothing goes on the tape, into memory or into chat.",Modifier.padding(vertical=9.dp))
            Minor(when{
                unstarted->"The draft is for a correspondence you haven’t started · "
                draft==book.prompt->"The draft is the saved prompt, unchanged · "
                else->"The draft has changes you haven’t saved · "
            }+draft.length+" characters",color=Leaf)
            Spacer(Modifier.height(6.dp))
            if(unstarted)Minor("A new correspondence has no letters before it, so only the draft prompt and the letter are sent.",Modifier.padding(vertical=8.dp))
            else ChoiceRow("With the letters before it",when{
                !context->"Off: only the draft prompt and the letter are sent."
                plan==null->"On: up to "+TRIAL_BEFORE+" exchanges before the letter go too, built as for a real reply. No recalled letters, web results, records or date line."
                else->trialSwitch(plan)
            },context){desk.context=it}
            Spacer(Modifier.height(8.dp))
            Label("The letter")
            Spacer(Modifier.height(4.dp))
            TrialLetterRow("A test letter","Write one here. It stays on this page.",own,"trial-own"){desk.choose(null)}
            if(own)OutlinedTextField(desk.typed,{if(it.length<=MAX_LETTER)desk.typed=it else vm.info="A letter can be up to 100,000 characters."},
                Modifier.fillMaxWidth().padding(top=2.dp,bottom=8.dp).testTag("trial-typed"),minLines=3,maxLines=8,shape=fieldShape,colors=lineColors(),
                placeholder={Text("Write a letter for "+name+" to answer")})
            if(letters.isEmpty())Minor("No letters of yours to choose from yet.",Modifier.padding(top=6.dp))
            else{
                Minor((if(unstarted)"Or a letter you wrote to "+book.displayName+", as a sample" else "Or one of your letters to "+book.displayName)+" · newest first",
                    Modifier.padding(top=8.dp,bottom=2.dp))
                for(e in letters)TrialLetterRow(e.user.plain(110),
                    (if(e.posted>0)day(e.posted)+" · " else "")+(if(e.answer!=null)book.displayName+": "+e.answer.orEmpty().plain(90) else "Not answered"),
                    !own && past==e.id,"trial-letter-"+e.id){keyboard?.hide();desk.choose(e.id)}
            }
            if(pictured)Minor("Letters with a photo aren’t listed. A trial sends words only.",Modifier.padding(top=6.dp))
            Spacer(Modifier.height(14.dp))
        }
        HorizontalDivider(color=Rule)
        Column(Modifier.padding(horizontal=edge,vertical=10.dp)){
            Minor(when{
                !on->"Try a voice is off in Circuit breakers."
                route==null->"Add an AI provider key in Settings first."
                plan==null->if(letters.isEmpty())"Write a test letter." else if(own)"Write a test letter, or choose one of yours." else "Choose a letter, or write a test letter."
                else->trialAbout(plan)
            },Modifier.padding(bottom=8.dp),if(route==null)Clay else Muted)
            MainButton("Try it",route!=null && plan!=null,false){
                keyboard?.hide()
                if(route!=null && plan!=null)desk.ask(plan,route)
            }
        }
    }
}

// The trial reply, and under it the reply this letter really got, when it got one.
@Composable private fun TrialOutcome(vm:HomeModel,desk:TrialModel,book:LetterBook,style:ReplySettings,p:TrialPlan,route:ModelRoute?,name:String){
    val source=p.source
    val original=source?.answer
    val answer=desk.reply
    var whole by remember(p){mutableStateOf(false)}
    Column(Modifier.fillMaxSize()){
        Header("Try a voice",vm::closePage)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=edge,vertical=16.dp)){
            Label(if(source==null)"A test letter" else "Your letter"+if(source.posted>0)" · "+day(source.posted) else "")
            Spacer(Modifier.height(8.dp))
            Text(p.letter,Modifier.fillMaxWidth().clip(fieldShape).background(Tint).clickable{whole=!whole}.padding(horizontal=15.dp,vertical=12.dp),
                color=Ink,fontSize=16.sp,lineHeight=24.sp,maxLines=if(whole)Int.MAX_VALUE else 6,overflow=TextOverflow.Ellipsis)
            Minor(trialSent(p),Modifier.padding(top=7.dp))
            Spacer(Modifier.height(18.dp))
            Label("With this prompt")
            Spacer(Modifier.height(6.dp))
            when{
                desk.running->{
                    ReplyActivity("Waiting for "+name,"trial")
                    if(desk.live.isNotEmpty())Text(style.displayReply(desk.live,true),fontFamily=Serif,fontSize=18.sp,lineHeight=28.sp,color=Ink)
                    TextButton(onClick=desk::stop){Text("Stop")}
                }
                answer!=null->SelectionContainer{
                    Text(remember(answer,style.removeEmDashes){style.displayReply(answer)},Modifier.testTag("trial-reply"),
                        fontFamily=Serif,fontSize=18.sp,lineHeight=28.sp,color=Ink)
                }
                else->{
                    Minor(desk.failure.ifBlank{"The trial didn’t finish."},color=Clay)
                    Minor("Nothing was saved. The draft prompt is in the editor as you left it.",Modifier.padding(top=4.dp))
                }
            }
            if(source!=null && original!=null){
                Spacer(Modifier.height(20.dp))
                HorizontalDivider(color=Rule)
                Spacer(Modifier.height(16.dp))
                Label("As it was answered")
                Spacer(Modifier.height(6.dp))
                SelectionContainer{
                    Text(remember(original,book.replies.removeEmDashes){book.replies.displayReply(original)},Modifier.testTag("trial-original"),
                        fontFamily=Serif,fontSize=18.sp,lineHeight=28.sp,color=Ink)
                }
                if(source.webRefs.isNotEmpty() || source.recordRefs.isNotEmpty() || source.recordingRefs.isNotEmpty() || source.browserTurn ||
                    book.memory.receipts[source.id].orEmpty().isNotEmpty())
                    Minor("That reply also had sources or recalled letters. A trial leaves them out.",Modifier.padding(top=6.dp))
                // An enclosure went once with its letter (Enclosures.kt). A trial sends the letter's words only.
                if(source.enclosure.isNotEmpty())
                    Minor("Your letter also carried the enclosure “"+source.enclosure+"”. A trial sends only your words.",Modifier.padding(top=6.dp))
            }
            Spacer(Modifier.height(14.dp))
        }
        HorizontalDivider(color=Rule)
        Column(Modifier.padding(horizontal=edge,vertical=10.dp)){
            if(answer!=null)Minor("Try again sends the same request once more. It is paid like the first.",Modifier.padding(bottom=8.dp))
            MainButton(if(answer==null && !desk.running)"Retry" else "Try again",!desk.running && route!=null,false){route?.let(desk::again)}
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=vm::closePage){Text("Keep editing")}
                Spacer(Modifier.weight(1f))
                TextButton(onClick=desk::back){Text("Try another letter")}
            }
        }
    }
}
