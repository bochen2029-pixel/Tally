package org.wholemachine.tally

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// Her word is kept (design-015 #1, item 6). A reply in which she promises to write ("I'll write tomorrow about how it
// went") becomes a Write first letter at once, while Write first is on: a wake plan of hers (origin "model"), at the time
// she named on Write first's clock (nightEnd), and the one open automatic follow-up still holds (secondFollowUp). Under
// the reply: "<name> writes first tomorrow at 9 AM · Cancel"; with Write first off, "Turn on Write first to hold <name>
// to it". Each reply once: agenda/promised/<turn> holds the plan's id, or "no" once cancelled or refused.

// ---- Her promise to write, in a reply (pure) ----

// A reply's promise to write: her sentence, what the letter is about and when Write first sends it.
data class PromisedLetter(val sentence:String,val topic:String,val due:Long)

private const val VOW_HOUR=3_600_000L
private const val VOW_DAY=86_400_000L

private val vowEnd=Regex("""(?<=[.!?…])\s+|(?<=[.!?…]["”')])\s+|\s*\n\s*""")
// Words in double quotation marks are someone else's, even across sentences.
private val vowQuoted=Regex("“[^”]*”|\"[^\"]*\"")
private const val VOW_SELF="""(?<![\w'])(?:i\s*(?:'ll|will|shall)|i(?:'m|\s+am)\s+(?:going\s+to|gonna)|let\s+me)"""
// I'll write (to you, again, a proper letter), drop you a line, check in, get back to you, be in touch. Not writing
// something down or up, a poem or a list.
private val vowWrite=Regex(VOW_SELF+"""(?:\s+(?:also|definitely|certainly|happily|gladly|then|just|really|properly|be\s+sure\s+to|make\s+sure\s+to|"""+
    """try\s+(?:to|and)))*\s+(?:write(?!\s+(?:it|that|this(?!\s+(?:weekend|evening|afternoon|morning|week|$VOW_DAYS)\b)|them|those|these|"""+
    """something|everything|down|up|a\s+(?:poem|story|song|list|review|"""+
    """summary|report|book|novel|essay)s?)\b)(?:\s+(?:to\s+you|you|again|back|more|properly|at\s+length|"""+
    """a\s+(?:(?:proper|longer|real|fuller|full|long|better|short|quick|little|new)\s+)?(?:letter|reply|note|line|answer)))*|"""+
    """drop\s+you\s+a\s+(?:line|note)|send\s+you\s+a\s+(?:letter|note|line)|check\s+in(?:\s+with\s+you)?|get\s+back\s+to\s+you|"""+
    """be\s+in\s+touch)(?![\w'-])""",RegexOption.IGNORE_CASE)
// A reply that promises to look something up writes back with that letter, so its promise to write yields to it. Not
// checking her own diary or on the writer: that is no errand. As many words before the look as an errand allows ("do my
// best to"), and its other looks (poking around, some digging or reading).
private val vowLook=Regex(VOW_SELF+"""(?:\s+[\w'-]+){0,4}?\s+(?:look(?:ing)?\s+in(?:to|\s+to)|poke\s+around|"""+
    """do\s+(?:some|a\s+bit\s+of|a\s+little)\s+(?:digging|reading)|"""+
    """look\s+(?:[\w']+\s+)?up(?!\s+(?:to|at|from|into|toward|towards|through|over|and)\b)|find\s+out|dig|delve|"""+
    """research|see\s+what\s+i\s+can|(?:double-?)?check(?!\s+(?:in|back|with\s+you|on\s+you)\b))(?![\w'])"""+
    """(?!\s+(?:on\s+|in\s+|into\s+|up\s+on\s+|out\s+)?(?:my|me|myself|you|yourself|him)\b)""",RegexOption.IGNORE_CASE)
// Not a promise: an offer on a condition, a question back, or a hedge.
private val vowIf=Regex("""^\W*(?:(?:and|but|so|oh|well|then)\s+)*if\b|\bif\s+(?:you(?:'d|\s+would)?\s+(?:like|want|wish|prefer|think|agree|rather|say\s+so|"""+
    """don't\s+mind|need\s+me|ask(?:\s+me)?)|you're\s+(?:interested|curious|keen|up\s+for)|it\s+(?:helps|would\s+help|'d\s+help|'s\s+(?:useful|helpful)|"""+
    """is\s+(?:useful|helpful))|that\s+(?:helps|would\s+help|'d\s+help|'s\s+(?:useful|helpful|what\s+you\s+want)|is\s+(?:useful|helpful|what\s+you\s+want)|"""+
    """works|suits)|needed|necessary|need\s+be|i\s+(?:can|get|have|find|remember|may|must)|wanted|so|possible|anything)\b|\bunless\b|"""+
    """\bwould\s+you\s+(?:like|want|prefer)\b|\bdo\s+you\s+want\b|\bwant\s+me\s+to\b|\bshall\s+i\b|\bshould\s+i\b|"""+
    """\b(?:maybe|perhaps|probably|possibly|someday|sometime|eventually|one\s+day|at\s+some\s+point)\b""",RegexOption.IGNORE_CASE)
private val vowHedge=Regex("""\b(?:what|which|whatever|how|where|when|whether)\s*$|\b(?:might|could|would)\b""",RegexOption.IGNORE_CASE)
// Where the promise ends and the rest of her sentence begins ("…, once I've read it").
private val vowCut=Regex("""\s*(?:[;:(]|\s[-–—]\s|[–—])|,\s+(?=(?:and|but|so|then|because|since|as|which|though|although|once|before|after|while|or|plus|"""+
    """i|i'll|let|if|unless)\b)|\s+(?=(?:and|then|so|before|after|once|while)\s+(?:then\s+)?(?:i'll\s+|i\s+will\s+|i\s+shall\s+)?"""+
    """(?:tell\s+you|let\s+you\s+know|send|share|report)\b)|\s+(?=(?:and|but|so)\s+(?:i'll|i\s+will|let\s+me|i'm|i\s+am|i)\b)|"""+
    """\s+(?=so\s+(?:that\s+)?(?:i|we|you)\b)|\s+(?=(?:before|after|once|while|as\s+soon\s+as)\s+(?:i|we|you)\b)""",RegexOption.IGNORE_CASE)

private enum class VowTime{EVENING,AFTERNOON,MORNING,TONIGHT,HOUR,WEEKEND,WEEK,DAY}
private const val VOW_DAYS="monday|tuesday|wednesday|thursday|friday|saturday|sunday"
private val vowTimes=listOf(
    VowTime.EVENING to """tomorrow\s+(?:evening|night)""",
    VowTime.AFTERNOON to """tomorrow\s+afternoon""",
    VowTime.MORNING to """(?:first\s+thing\s+)?tomorrow(?:\s+morning)?|first\s+thing(?:\s+in\s+the\s+morning)?|(?:in|by)\s+the\s+morning|by\s+morning""",
    VowTime.TONIGHT to """(?:later\s+)?tonight|(?:later\s+)?this\s+evening""",
    VowTime.HOUR to """(?:in|within)\s+(?:an|the\s+next|one)\s+hour|within\s+the\s+hour|in\s+a\s+(?:little\s+)?(?:bit|while)|later\s+today|"""+
        """this\s+afternoon|later\s+on""",
    VowTime.WEEKEND to """(?:this|over\s+the|at\s+the|by\s+the|on\s+the)\s+weekend""",
    VowTime.WEEK to """(?:early\s+)?next\s+week""",
    VowTime.DAY to """(?:on|by|before|this|next|come)\s+(?:$VOW_DAYS)""")
private val vowWhen=Regex("""(?<![\w'])(?:(?:by|before|until)\s+)?(?:"""+vowTimes.joinToString("|"){"("+it.second+")"}+""")(?![\w'])""",
    RegexOption.IGNORE_CASE)
private val vowDay=Regex("""(?<![\w'])($VOW_DAYS)(?![\w'])""",RegexOption.IGNORE_CASE)
private val vowAbout=Regex("""(?<![\w'])about\s+""",RegexOption.IGNORE_CASE)
private val vowFill=Regex("""(?:,?\s+(?:for\s+(?:you|us)|properly|again|then|now|first|soon|too|as\s+well|more))+$""",RegexOption.IGNORE_CASE)
// "about it": no topic of its own, so the topic is her sentence.
private val vowThat=Regex("""^(?:it|this|that|them|those|these|things|it\s+all|all\s+(?:that|of\s+(?:it|this|that))|everything|anything|something|more)$""",
    RegexOption.IGNORE_CASE)

private class VowWhen(val time:VowTime,val day:DayOfWeek?)
private fun vowWhenIn(s:String,bare:Boolean):VowWhen?{
    vowWhen.find(s)?.let{m->
        val t=vowTimes[vowTimes.indices.first{m.groups[it+1]!=null}].first
        return VowWhen(t,if(t==VowTime.DAY)vowDay.find(m.value)?.let{DayOfWeek.valueOf(it.value.uppercase())} else null)
    }
    if(bare)vowDay.find(s)?.let{return VowWhen(VowTime.DAY,DayOfWeek.valueOf(it.value.uppercase()))}
    return null
}

private fun vowMoment(d:LocalDate,hour:Int,zone:ZoneId)=d.atTime(hour,0).atZone(zone).toInstant().toEpochMilli()
// On Write first's clock: an hour ahead at least and a week at most, in its daytime hours (nightEnd); tomorrow and a
// weekday at 9 AM, an evening at 8 PM, tomorrow afternoon at 2 PM. Before 5 AM, "tomorrow" is the coming morning.
private fun letterDue(w:VowWhen,at:Long,zone:ZoneId):Long{
    val today=Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val day=Instant.ofEpochMilli(at).atZone(zone).minusHours(5).toLocalDate()
    val t=when(w.time){
        VowTime.HOUR->at+VOW_HOUR
        VowTime.TONIGHT->vowMoment(today,20,zone).takeIf{it>=at+VOW_HOUR} ?:(at+VOW_HOUR)
        VowTime.EVENING->vowMoment(day.plusDays(1),20,zone)
        VowTime.AFTERNOON->vowMoment(day.plusDays(1),14,zone)
        VowTime.MORNING->vowMoment(day.plusDays(1),9,zone)
        VowTime.DAY->vowMoment(day.with(TemporalAdjusters.next(w.day!!)),9,zone)
        VowTime.WEEKEND->vowMoment(if(day.dayOfWeek==DayOfWeek.SATURDAY)day.plusDays(1) else day.with(TemporalAdjusters.next(DayOfWeek.SATURDAY)),9,zone)
        VowTime.WEEK->vowMoment(day.with(TemporalAdjusters.next(DayOfWeek.MONDAY)),9,zone)
    }
    return nightEnd(t.coerceIn(at+VOW_HOUR,at+7*VOW_DAY),zone)
}

// Her first promise in a reply to write at a time she names, or null: "I'll write (to you) tomorrow / tonight / on
// Friday (about …)". The topic is what follows "about", else her sentence. None without a time, in a conditional, a
// question, a quotation or a hedge, or in a reply that promises to look something up.
fun letterPromise(reply:String,at:Long,zone:ZoneId=ZoneId.systemDefault()):PromisedLetter?{
    if(reply.isBlank() || reply.length>40_000)return null
    val text=reply.replace('’','\'').replace('‘','\'')
    val own=vowQuoted.replace(text){" ".repeat(it.value.length)}
    if(vowLook.containsMatchIn(own))return null
    var from=0
    for(end in vowEnd.findAll(text).map{it.range}+sequenceOf(text.length..text.length)){
        val s=text.substring(from,end.first)
        val mine=own.substring(from,end.first)
        from=end.last+1
        vowIn(s,mine,at,zone)?.let{return it}
    }
    return null
}

private fun vowIn(s:String,mine:String,at:Long,zone:ZoneId):PromisedLetter?{
    if(s.trim().trimEnd('"','”',')',' ').endsWith("?") || s.length>800)return null
    val m=vowWrite.find(mine) ?:return null
    val lead=mine.substring(0,m.range.first)
    if(vowIf.containsMatchIn(mine) || vowHedge.containsMatchIn(lead))return null
    val after=s.substring(m.range.last+1)
    val cut=vowCut.find(after)
    val rest=if(cut==null)after else after.substring(0,cut.range.first)
    val tail=if(cut==null)"" else after.substring(cut.range.first)
    // Right after the promise comes when or what about ("I'll write tomorrow about…"); anything else is something else
    // she'll write ("I'll write more of my novel tomorrow").
    val head=rest.trimStart(' ',',')
    if(head.trimEnd('.','!','…',' ').isNotEmpty() && vowAbout.find(head)?.range?.first!=0 && vowWhen.find(head)?.range?.first!=0)return null
    // "tomorrow about how it went", "about the garden on Friday": when, and what follows "about".
    val about=vowAbout.find(rest)
    var time=vowWhenIn(if(about==null)rest else rest.substring(0,about.range.first),false)
    var topic=if(about==null)"" else rest.substring(about.range.last+1)
    while(true){
        val before=topic
        topic=vowFill.replace(topic.trim(),"").trim().trimEnd('.','!','…',',',';',' ')
        vowWhen.findAll(topic).lastOrNull()?.takeIf{it.range.last==topic.length-1}?.let{
            if(time==null)time=vowWhenIn(it.value,false)
            topic=topic.substring(0,it.range.first)
        }
        if(topic==before)break
    }
    val due=letterDue(time ?:vowWhenIn(tail,true) ?:vowWhenIn(lead,true) ?:return null,at,zone)
    val sentence=s.trim()
    if(topic.count{it.isLetter()}<3 || vowThat.matches(topic))topic=sentence.let{if(it.length>200)it.take(199).trimEnd()+"…" else it}
    return PromisedLetter(sentence,topic.take(400),due)
}

// The reply whose promise is kept: the newest of hers to a letter of the writer's.
fun LetterBook.letterPromiseReply():Exchange?=letters.lastOrNull{!it.outgoing && it.answer!=null && !it.abandoned}
// A reply's promise as chat sees it: none in one excluded from context.
fun letterPromise(book:LetterBook,e:Exchange,zone:ZoneId=ZoneId.systemDefault()):PromisedLetter? =
    if(e.outgoing || e.abandoned || e.answer.isNullOrBlank() || book.memory.marks[e.id]==Marking.EXCLUDE)null
    else letterPromise(e.answer,if(e.posted>0)e.posted else System.currentTimeMillis(),zone)

// What the line under a reply shows: its plan while open (with Cancel), or, under her newest reply with Write first off
// for the profile, the way to turn it on while the time she named is ahead (ahead; once it has passed, chat keeps nothing,
// keepLetterPromise). Nothing once cancelled, written or refused.
enum class AgendaPromiseLine{NONE,TURN_ON,KEPT}
fun agendaPromiseLine(newest:Boolean,allowed:Boolean,awake:Boolean,receipt:String,plan:Plan?,ahead:Boolean=true):AgendaPromiseLine=when{
    receipt.isNotEmpty() -> if(plan!=null && plan.id==receipt && plan.state=="open" && plan.due!=null)AgendaPromiseLine.KEPT else AgendaPromiseLine.NONE
    newest && allowed && !awake && ahead -> AgendaPromiseLine.TURN_ON
    else -> AgendaPromiseLine.NONE
}
// "tomorrow at 9 AM", "on Friday at 9 AM" (worldWhen, as the note says it).
fun letterPromiseAt(t:Long,now:Long,zone:ZoneId=ZoneId.systemDefault()):String=
    worldWhen(t,now,zone).let{if(it.firstOrNull()?.isUpperCase()==true)"on $it" else it}

// ---- Keeping it ----

private fun vowKey(turn:String)="agenda/promised/$turn"
fun TallyApp.letterPromiseReceipt(turn:String):String=runCatching{tape.setting(vowKey(turn))}.getOrNull().orEmpty()

private val vowLock=Any()
// The newest reply each profile's chat has looked at already, so a free chat reads the book again only after another.
private val vowLooked=ConcurrentHashMap<String,String>()
// AgendaFeature.chatFree: while Write first is on, the newest reply's promise to write becomes a plan of hers at once, as
// HomeModel.addPlan keeps one (Tape.add, Wakes.install, Wakes.schedule). Not one whose time has passed. Refused (another
// Write first letter is planned), it is "no". The plan's id, or null.
fun keepLetterPromise(app:TallyApp,book:String,now:Long=System.currentTimeMillis()):String?{
    if(!app.allows(Module.FIRST) || !app.tape.awake(book))return null
    val turn=app.tape.readableDatabase.rawQuery("SELECT turn_id FROM tape WHERE kind='reply' AND book=? ORDER BY seq DESC LIMIT 1",arrayOf(book))
        .use{if(it.moveToFirst())it.getString(0) else null} ?:return null
    if(vowLooked[book]==turn)return null
    synchronized(vowLock){
        if(app.letterPromiseReceipt(turn).isNotEmpty()){vowLooked[book]=turn;return null}
        val b=app.tape.load(book)
        val e=b.letterPromiseReply()?.takeIf{it.id==turn}
        val p=e?.let{letterPromise(b,it)}
        vowLooked[book]=turn
        if(p==null || p.due<=now)return null
        val plan=Plan(UUID.randomUUID().toString(),book,p.topic,p.due,"wake",origin="model")
        app.tape.configure(vowKey(turn),plan.id)
        if(!runCatching{app.tape.add(plan)}.getOrDefault(false)){app.tape.configure(vowKey(turn),"no");return null}
        Wakes.install(app)
        Wakes.schedule(app,plan)
        app.changed()
        return plan.id
    }
}

// ---- Under her reply ----

@Composable private fun VowButton(label:String,enabled:Boolean,modifier:Modifier=Modifier,onClick:()->Unit)=
    TextButton(enabled=enabled,onClick=onClick,modifier=modifier,contentPadding=PaddingValues(horizontal=3.dp)){
        Icon(Icons.Outlined.MailOutline,null,Modifier.size(17.dp))
        Text(label,Modifier.padding(start=6.dp))
    }

// Under a reply that promises to write (AgendaFeature.UnderReply): "<name> writes first tomorrow at 9 AM" with Cancel, or
// "Turn on Write first to hold <name> to it", which opens the agenda.
@Composable fun AgendaPromiseRow(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){
    val app=vm.app
    val excluded=book.memory.marks[e.id]==Marking.EXCLUDE
    val promised=remember(e.id,text,excluded){if(text.isEmpty())null else letterPromise(book,e)} ?:return
    val newest=book.letterPromiseReply()?.id==e.id
    val revision by app.revision.collectAsState()
    val receipt by produceState<String?>(null,book.id,e.id,revision){
        value=withContext(Dispatchers.IO){runCatching{app.letterPromiseReceipt(e.id)}.getOrNull()}
    }
    val r=receipt ?:return
    val snap=vm.latest
    val plan=snap?.plans?.firstOrNull{it.id==r}
    val name=book.displayName
    val scope=rememberCoroutineScope()
    when(agendaPromiseLine(newest,app.allows(Module.FIRST),snap?.initiative==true,r,plan,promised.due>System.currentTimeMillis())){
        AgendaPromiseLine.NONE->{}
        AgendaPromiseLine.TURN_ON->VowButton("Turn on Write first to hold $name to it",free){vm.page=Page.AGENDA}
        AgendaPromiseLine.KEPT->Row(verticalAlignment=Alignment.CenterVertically){
            val kept=plan!!
            VowButton("$name writes first "+letterPromiseAt(kept.due ?:0L,System.currentTimeMillis()),free,Modifier.weight(1f,false)){vm.page=Page.AGENDA}
            TextButton(enabled=free,onClick={
                vm.closeItem(kept)
                scope.launch{withContext(Dispatchers.IO){runCatching{app.tape.configure(vowKey(e.id),"no")}}}
            }){Text("Cancel",fontSize=13.sp)}
        }
    }
}
