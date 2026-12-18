package org.wholemachine.tally

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TravelExplore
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

// Her word is kept (design-015 #1). A reply in which she promises to look into something ("I'll look into the ferry times
// and write you in the morning") offers one line under it, "Let Tally look into it · tomorrow 8 AM": one tap keeps the
// errand at the time she named, with the profile's sources, and no form. A profile can keep her promises without asking
// (errands/promises/<book>, off). Each reply offers once: errands/promised/<turn> holds the errand's id, or "no" once
// declined or cancelled. The errand keeps the reply it came from (Errand.reply), so her next note says the app made it of
// her promise (ErrandsWorld.kt). Plain text first (pure), then the keeping, then the line.

// ---- Her promise in a reply (pure) ----

// A reply's promise to look into something: her sentence, the question the errand takes and when she named.
data class PromisedErrand(val sentence:String,val question:String,val due:Long)

private const val PROMISE_MINUTE=60_000L
private const val PROMISE_HOUR=3_600_000L
private const val PROMISE_DAY=86_400_000L

private val pledgeEnd=Regex("""(?<=[.!?…])\s+|(?<=[.!?…]["”')])\s+|\s*\n\s*""")
// Words in double quotation marks are someone else's, even across sentences.
private val pledgeQuoted=Regex("“[^”]*”|\"[^\"]*\"")
// I'll, I will, I shall, I'm going to, let me; a few words that keep it a promise; then looking into something.
private val pledgeVerb=Regex("""(?<![\w'])(?:i\s*(?:'ll|will|shall)|i(?:'m|\s+am)\s+(?:going\s+to|gonna)|let\s+me)"""+
    """(?:\s+(?:also|definitely|certainly|happily|gladly|quickly|properly|first|then|now|just|really|personally|still|soon|"""+
    """be\s+sure\s+to|make\s+sure\s+to|try\s+(?:to|and)|go(?:\s+and)?|have\s+to|need\s+to|do\s+my\s+best\s+to))*\s+(?:"""+
    """look\s+(it|this|that|them|those|these)\s+up|check\s+(it|this|that|them)\s+out|"""+
    """look(?:ing)?\s+in(?:to|\s+to)|dig\s+(?:into|around(?:\s+in)?)|delve\s+into|poke\s+around(?:\s+in)?|research|"""+
    """find\s+out(?:\s+more)?(?:\s+(?:about|on|regarding))?|"""+
    """see\s+what\s+i\s+can\s+(?:find(?:\s+out)?|dig\s+up|learn|discover|turn\s+up)(?:\s+(?:about|on|regarding))?|"""+
    """dig\s+up(?:\s+(?:what|whatever|anything|something)(?:\s+i\s+can)?)?(?:\s+(?:about|on))?|"""+
    """do\s+(?:some|a\s+bit\s+of|a\s+little)\s+(?:digging|research|reading)(?:\s+(?:on|into|about|around))?|"""+
    """look\s+up(?!\s+(?:to|at|from|into|toward|towards|through|over|and)\b)|"""+
    """(?:double-?)?check(?!\s+(?:in|back|with\s+(?:you|him|her|them)|on\s+(?:you|him|her|them)|up\s+on\s+(?:you|him|her|them)|yourself|myself)\b)"""+
    """(?:\s+(?:on|into|up\s+on|out))?)(?![\w'-])""",RegexOption.IGNORE_CASE)
// Not a promise: an offer on a condition, a question back, or a hedge.
private val pledgeIf=Regex("""^\W*(?:(?:and|but|so|oh|well|then)\s+)*if\b|\bif\s+(?:you(?:'d|\s+would)?\s+(?:like|want|wish|prefer|think|agree|rather|say\s+so|"""+
    """don't\s+mind|need\s+me|ask(?:\s+me)?)|you're\s+(?:interested|curious|keen|up\s+for)|it\s+(?:helps|would\s+help|'d\s+help|'s\s+(?:useful|helpful)|"""+
    """is\s+(?:useful|helpful))|that\s+(?:helps|would\s+help|'d\s+help|'s\s+(?:useful|helpful|what\s+you\s+want)|is\s+(?:useful|helpful|what\s+you\s+want)|"""+
    """works|suits)|needed|necessary|need\s+be|i\s+(?:can|get|have|find|remember|may|must)|wanted|so|possible|anything)\b|\bunless\b|"""+
    """\bwould\s+you\s+(?:like|want|prefer)\b|\bdo\s+you\s+want\b|\bwant\s+me\s+to\b|\bshall\s+i\b|\bshould\s+i\b|"""+
    """\b(?:maybe|perhaps|probably|possibly|someday|sometime|eventually|one\s+day|at\s+some\s+point|soon\s+enough)\b""",RegexOption.IGNORE_CASE)
private val pledgeHedge=Regex("""\b(?:what|which|whatever|how|where|when|whether)\s*$|\b(?:might|could|would)\b""",RegexOption.IGNORE_CASE)
// Where the thing to look into ends and the rest of her sentence begins ("… and write you in the morning").
private val pledgeCut=Regex("""\s*(?:[;:(]|\s[-–—]\s|[–—])|,\s+(?=(?:and|but|so|then|because|since|as|which|though|although|once|before|after|while|or|plus|"""+
    """i|i'll|let|if|unless|tomorrow|tonight|in|by|first|this|next|on|later|today|within|shortly|right|straight|over)\b)|"""+
    """\s+(?=(?:and|then|so|before|after|once|while)\s+(?:then\s+)?(?:i'll\s+|i\s+will\s+|i\s+shall\s+)?(?:write|get\s+back|report|let\s+you\s+know|"""+
    """tell\s+you|send|come\s+back|reply|answer|drop\s+you|be\s+in\s+touch|fill\s+you\s+in|share|pass)\b)|"""+
    """\s+(?=(?:and|but|so)\s+(?:i'll|i\s+will|let\s+me|i'm|i\s+am|i)\b)|\s+(?=so\s+(?:that\s+)?(?:i|we|you)\b)|"""+
    """\s+(?=(?:before|after|once|when|while|as\s+soon\s+as)\s+(?:i|we|you)\b)""",RegexOption.IGNORE_CASE)

private enum class PledgeTime{EVENING,AFTERNOON,MORNING,TONIGHT,HOUR,WEEKEND,WEEK,DAY}
private const val PLEDGE_DAYS="monday|tuesday|wednesday|thursday|friday|saturday|sunday"
private val pledgeTimes=listOf(
    PledgeTime.EVENING to """tomorrow\s+(?:evening|night)""",
    PledgeTime.AFTERNOON to """tomorrow\s+afternoon""",
    PledgeTime.MORNING to """(?:first\s+thing\s+)?tomorrow(?:\s+morning)?|first\s+thing(?:\s+in\s+the\s+morning)?|(?:in|by)\s+the\s+morning|by\s+morning|overnight""",
    PledgeTime.TONIGHT to """(?:later\s+)?tonight|(?:later\s+)?this\s+evening""",
    PledgeTime.HOUR to """(?:in|within)\s+(?:an|the\s+next|one)\s+hour|within\s+the\s+hour|in\s+a\s+(?:little\s+)?(?:bit|while)|shortly|later\s+today|"""+
        """this\s+afternoon|right\s+away|straight\s+away|right\s+now|today""",
    PledgeTime.WEEKEND to """(?:this|over\s+the|at\s+the|by\s+the|on\s+the)\s+weekend""",
    PledgeTime.WEEK to """(?:early\s+)?next\s+week""",
    PledgeTime.DAY to """(?:on|by|before|this|next|come)\s+(?:$PLEDGE_DAYS)""")
private val pledgeWhen=Regex("""(?<![\w'])(?:(?:by|before|until)\s+)?(?:"""+pledgeTimes.joinToString("|"){"("+it.second+")"}+""")(?![\w'])""",
    RegexOption.IGNORE_CASE)
private val pledgeDay=Regex("""(?<![\w'])($PLEDGE_DAYS)(?![\w'])""",RegexOption.IGNORE_CASE)
// Ends of the thing to look into that aren't part of it: "for you", "properly", and (for a plain thing) when.
private const val PLEDGE_FILL="""for\s+(?:you|us|both\s+of\s+us|myself)|properly|a\s+bit(?:\s+more)?|a\s+little(?:\s+more)?|further|more\s+closely|"""+
    """in\s+(?:more\s+)?detail|later|again|then|now|first|soon|myself|personally|too|as\s+well|thoroughly|carefully"""
private val pledgeFill=Regex("""(?:(?:,?\s+|^)(?:$PLEDGE_FILL))+$""",RegexOption.IGNORE_CASE)
private val pledgeAsks=Regex("""^(?:whether|if|when|what|how|where|which|who|why|whose)\b""",RegexOption.IGNORE_CASE)
// "it", "that", "your question": the writer's own ask in the letter.
private val pledgeThat=Regex("""^(?:it|this|that|them|those|these|this\s+one|that\s+one|(?:the|your|that|this)\s+questions?|what\s+you\s+asked(?:\s+about)?|"""+
    """what\s+you\s+mentioned|your\s+(?:request|idea|suggestion)|more|things|it\s+all|all\s+(?:that|of\s+(?:it|this|that))|everything|anything|"""+
    """something|what\s+i\s+can|whatever\s+i\s+can)$""",RegexOption.IGNORE_CASE)
// Not a question to look into: her or the writer ("check on you", "check that I understood"), what the writer will say
// ("find out when you tell me", "how it went"), or a gaze ("look into the fire").
private val pledgeNot=Regex("""^(?:you|yourself|your\s+(?:eyes|heart|soul|face|mind|thoughts|voice)|my|myself|me|(?:that\s+)?i|"""+
    """(?:when|once|after|as\s+soon\s+as)\s+you|what\s+you\s+(?:think|thought|feel|felt|mean|meant|want|wanted|decide|decided|make\s+of)|"""+
    """how\s+you\s+(?:feel|felt|are|get\s+on|got\s+on)|how\s+(?:it|things|everything|that)\s+(?:went|goes|turned\s+out|turns\s+out))\b""",
    RegexOption.IGNORE_CASE)
// "… when you write": she hears it from the writer, so there is nothing to look into.
private val pledgeTold=Regex("""^\s*(?:when|once|after|as\s+soon\s+as)\s+you(?:'ve|\s+have)?\s+(?:write|wrote|written|tell|told|send|sent|"""+
    """reply|replied|answer|answered|let\s+me\s+know)\b""",RegexOption.IGNORE_CASE)
private val pledgeGaze=Regex("""look(?:ing)?\s+in(?:to|\s+to)$""",RegexOption.IGNORE_CASE)
private val pledgeGazed=Regex("""^the\s+(?:fire|flames?|embers|mirror|sky|stars|dark|darkness|night|distance|water|sea|abyss|void|eyes|glass|light)"""+
    """(?:\s+for\s+a\s+(?:while|moment|bit|time))?(?:\s+and\b.*)?$""",RegexOption.IGNORE_CASE)

private class PledgeWhen(val time:PledgeTime,val day:DayOfWeek?)
private fun pledgeWhenIn(s:String,bare:Boolean):PledgeWhen?{
    pledgeWhen.find(s)?.let{m->
        val t=pledgeTimes[pledgeTimes.indices.first{m.groups[it+1]!=null}].first
        return PledgeWhen(t,if(t==PledgeTime.DAY)pledgeDay.find(m.value)?.let{DayOfWeek.valueOf(it.value.uppercase())} else null)
    }
    if(bare)pledgeDay.find(s)?.let{return PledgeWhen(PledgeTime.DAY,DayOfWeek.valueOf(it.value.uppercase()))}
    return null
}

// What the writer's letter asks, for a promise to look into "it": an errand's request (errandAsk), else its last question
// that isn't about her or the writer ("do you know when…" counts, "how was your day?" doesn't).
private val letterKnow=Regex("""^(?:and\s+)?(?:do|does|did)\s+you\s+(?:happen\s+to\s+)?know\s+(whether|if|when|what|how|where|who|why|which)\s+(.+)$""",
    RegexOption.IGNORE_CASE)
private val letterAsks=Regex("""^(?:and\s+|so\s+|also\s+|but\s+)?(?:when|where|what|which|who|how|why|whether|is|are|was|were|does|do|did|can|could|will|"""+
    """would|has|have|should)\b""",RegexOption.IGNORE_CASE)
private val letterYou=Regex("""\b(?:you|your|yours|yourself)\b""",RegexOption.IGNORE_CASE)
fun errandAsked(letter:String):String?{
    errandAsk(letter)?.let{return it.question}
    if(letter.isBlank() || letter.length>40_000)return null
    val text=pledgeQuoted.replace(letter.replace('’','\'')," ")
    for(raw in text.split(pledgeEnd).asReversed()){
        val s=raw.trim().trimStart('-','*','•',' ')
        if(!s.endsWith("?") || s.length !in 12..ERRAND_QUESTION)continue
        letterKnow.find(s)?.let{m->return (m.groupValues[1]+" "+m.groupValues[2]).replaceFirstChar{it.uppercaseChar()}}
        if(letterAsks.containsMatchIn(s) && !letterYou.containsMatchIn(s))return s.replaceFirstChar{it.uppercaseChar()}
    }
    return null
}

private fun pledgeMoment(d:LocalDate,hour:Int,zone:ZoneId)=d.atTime(hour,0).atZone(zone).toInstant().toEpochMilli()
// On the errands' clock (errandTimes): in an hour; tonight at 8 while it is more than 15 minutes ahead; 8 AM on the
// morning she means (before 5 AM, "tomorrow" is the coming morning), tomorrow afternoon at 2 PM, tomorrow evening at
// 8 PM; a weekday, the weekend or next week at 8 AM; nothing named, tomorrow at 8 AM.
private fun errandPledgeDue(w:PledgeWhen?,at:Long,zone:ZoneId):Long{
    val today=Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val day=Instant.ofEpochMilli(at).atZone(zone).minusHours(5).toLocalDate()
    return when(w?.time){
        PledgeTime.HOUR->at+PROMISE_HOUR
        PledgeTime.TONIGHT->pledgeMoment(today,20,zone).takeIf{it>at+15*PROMISE_MINUTE} ?:(at+PROMISE_HOUR)
        PledgeTime.EVENING->pledgeMoment(day.plusDays(1),20,zone)
        PledgeTime.AFTERNOON->pledgeMoment(day.plusDays(1),14,zone)
        PledgeTime.DAY->pledgeMoment(day.with(TemporalAdjusters.next(w.day!!)),8,zone)
        PledgeTime.WEEKEND->pledgeMoment(if(day.dayOfWeek==DayOfWeek.SATURDAY)day.plusDays(1) else day.with(TemporalAdjusters.next(DayOfWeek.SATURDAY)),8,zone)
        PledgeTime.WEEK->pledgeMoment(day.with(TemporalAdjusters.next(DayOfWeek.MONDAY)),8,zone)
        else->pledgeMoment(day.plusDays(1),8,zone)
    }
}

// The first promise in her reply to look into something, or null. The question is the promise's object; for "it" or
// "that", the writer's own ask in the letter. The time she named maps onto errandTimes; none named means tomorrow at
// 8 AM. No promise in a conditional, a question to the writer, a quotation or a hedge ("maybe I'll…").
fun errandPromise(reply:String,letter:String,at:Long,zone:ZoneId=ZoneId.systemDefault()):PromisedErrand?{
    if(reply.isBlank() || reply.length>40_000)return null
    val text=reply.replace('’','\'').replace('‘','\'')
    val own=pledgeQuoted.replace(text){" ".repeat(it.value.length)}
    var from=0
    for(end in pledgeEnd.findAll(text).map{it.range}+sequenceOf(text.length..text.length)){
        val s=text.substring(from,end.first)
        val mine=own.substring(from,end.first)
        from=end.last+1
        pledgeIn(s,mine,letter,at,zone)?.let{return it}
    }
    return null
}

private fun pledgeIn(s:String,mine:String,letter:String,at:Long,zone:ZoneId):PromisedErrand?{
    if(s.trim().trimEnd('"','”',')',' ').endsWith("?") || s.length>ERRAND_QUESTION+400)return null
    val m=pledgeVerb.find(mine) ?:return null
    val lead=mine.substring(0,m.range.first)
    if(pledgeIf.containsMatchIn(mine) || pledgeHedge.containsMatchIn(lead))return null
    val named=m.groups[1]?.value ?:m.groups[2]?.value
    val after=s.substring(m.range.last+1)
    val cut=pledgeCut.find(after)
    var thing=((named ?:"")+" "+(if(cut==null)after else after.substring(0,cut.range.first))).trim()
    val tail=if(cut==null)"" else after.substring(cut.range.first)
    if(pledgeTold.containsMatchIn(tail))return null
    // When she writes back ("… and write you in the morning"), else when she says she'll look ("Tomorrow I'll…").
    var time=pledgeWhenIn(tail,true) ?:pledgeWhenIn(lead,true)
    // "find out tomorrow whether…": a time right after the verb is hers too.
    pledgeWhen.find(thing)?.takeIf{it.range.first==0}?.let{w->
        if(time==null)time=pledgeWhenIn(w.value,false)
        thing=thing.substring(w.range.last+1).trim().trimStart(',').trim()
    }
    thing=thing.trimEnd('.','!','…',',',';',' ')
    // The end of a plain thing ("the ferry times tomorrow") is when; a question keeps its own words ("whether the market
    // is open tomorrow"). A time after a comma went with the rest of the sentence.
    val asks=pledgeAsks.containsMatchIn(thing)
    while(true){
        val before=thing
        thing=pledgeFill.replace(thing,"").trimEnd('.','!','…',',',';',' ')
        if(!asks)pledgeWhen.findAll(thing).lastOrNull()?.takeIf{it.range.last==thing.length-1}?.let{t->
            if(time==null)time=pledgeWhenIn(t.value,false)
            thing=thing.substring(0,t.range.first).trimEnd('.','!','…',',',';',' ')
        }
        if(thing==before)break
    }
    if(pledgeNot.containsMatchIn(thing) || (pledgeGaze.containsMatchIn(m.value) && pledgeGazed.containsMatchIn(thing)))return null
    val question=if(thing.isEmpty() || pledgeThat.matches(thing))errandAsked(letter) ?:return null
        else if(thing.count{it.isLetter()}<3)return null
        else thing.replaceFirstChar{it.uppercaseChar()}.take(ERRAND_QUESTION)
    return PromisedErrand(s.trim(),question,errandPledgeDue(time,at,zone))
}

// The reply whose promise can be kept: the newest of hers to a letter of the writer's (her own letters aren't replies).
fun LetterBook.errandPromiseReply():Exchange?=letters.lastOrNull{!it.outgoing && it.answer!=null && !it.abandoned}
// A reply's promise as chat sees it: none in a reply that used sources (Check again is under it) or is excluded.
fun errandPromise(book:LetterBook,e:Exchange,zone:ZoneId=ZoneId.systemDefault()):PromisedErrand? =
    if(e.outgoing || e.abandoned || e.answer.isNullOrBlank() || e.browserTurn || e.webRefs.isNotEmpty() || e.recordRefs.isNotBlank() ||
        e.recordingRefs.isNotEmpty() || book.memory.marks[e.id]==Marking.EXCLUDE)null
    else errandPromise(e.answer,e.user,if(e.posted>0)e.posted else System.currentTimeMillis(),zone)
// When a kept promise runs: the time she named, or in an hour once that has passed.
fun errandPromiseDue(p:PromisedErrand,now:Long)=if(p.due>now+PROMISE_MINUTE)p.due else now+PROMISE_HOUR

// What the line under a reply shows, from the reply's receipt and its errand. A reply offers once, while it is her
// newest; a kept promise keeps its line (with Cancel) wherever the reply is. One held because errands are off for the
// profile (ErrandStore.enable) names no time it won't keep, only the way to turn them back on.
enum class ErrandPromiseLine{NONE,TURN_ON,OFFER,PLANNED,UNDER_WAY,FAILED}
fun errandPromiseLine(newest:Boolean,enabled:Boolean,receipt:String,errand:Errand?):ErrandPromiseLine=when{
    receipt=="no" -> ErrandPromiseLine.NONE
    receipt.isNotEmpty() -> when(errand?.state){
        "planned" -> if(enabled)ErrandPromiseLine.PLANNED else ErrandPromiseLine.TURN_ON
        "running","ready" -> ErrandPromiseLine.UNDER_WAY
        "failed" -> ErrandPromiseLine.FAILED
        else -> ErrandPromiseLine.NONE
    }
    !newest -> ErrandPromiseLine.NONE
    !enabled -> ErrandPromiseLine.TURN_ON
    else -> ErrandPromiseLine.OFFER
}
// "tomorrow 8 AM", as the line offers it (the chips' words, errandWhen).
fun errandPromiseWhen(t:Long,now:Long,zone:ZoneId=ZoneId.systemDefault(),locale:java.util.Locale=java.util.Locale.getDefault()):String=
    errandWhen(t,now,zone,locale).let{w->
        listOf("Today","Tomorrow","Yesterday").firstOrNull{w.startsWith("$it ")}?.let{w.replaceFirst(it,it.lowercase())} ?:w
    }
// "tomorrow at 8 AM", "on Friday at 8 AM", as the line says it once kept (worldWhen).
fun errandPromiseAt(t:Long,now:Long,zone:ZoneId=ZoneId.systemDefault()):String=
    worldWhen(t,now,zone).let{if(it.firstOrNull()?.isUpperCase()==true)"on $it" else it}

// ---- Keeping it ----

private fun promisedKey(turn:String)="errands/promised/$turn"
fun TallyApp.errandPromisesKept(book:String)=runCatching{tape.setting("errands/promises/$book")=="1"}.getOrDefault(false)
fun TallyApp.keepErrandPromises(book:String,on:Boolean){tape.configure("errands/promises/$book",if(on)"1" else "0");changed()}
fun TallyApp.errandPromiseReceipt(turn:String):String=runCatching{tape.setting(promisedKey(turn))}.getOrNull().orEmpty()
// Kept from the Errands page (the profile had no source ready, so the page opened with her question).
fun TallyApp.errandPromiseKept(turn:String,id:String){tape.configure(promisedKey(turn),id)}

// The sources a kept promise uses: Web when this profile searches the web, a DeepSeek key is saved and the question can go
// to search as written; else My records when they are on. Null: neither is ready.
internal fun TallyApp.errandPromiseSources(book:String,question:String):Pair<Int,Boolean>?{
    val web=webAccess(book).search && runCatching{tape.accounts().entries[ModelHost.DEEPSEEK]!=null}.getOrDefault(false) &&
        WebIntent(false,errandQuery(question)).valid()
    return when{web->1 to false;errandRecordsOn()->0 to true;else->null}
}

private val promiseLock=Any()
// What keeping a promise came to. id: the errand; first: the phone's first errand (the page asks for notifications);
// open: no source is ready, so the Errands page opens with her question; already: the reply has its receipt.
class ErrandPromiseKept(val id:String?=null,val first:Boolean=false,val open:Boolean=false,val already:Boolean=false)
fun keepErrandPromise(app:TallyApp,book:String,e:Exchange,p:PromisedErrand,now:Long=System.currentTimeMillis()):ErrandPromiseKept{
    synchronized(promiseLock){
        val store=ErrandStore(app)
        if(app.errandPromiseReceipt(e.id).isNotEmpty())return ErrandPromiseKept(already=true)
        if(!app.allows(Module.ERRANDS) || !store.enabled(book))return ErrandPromiseKept()
        val (web,saved)=app.errandPromiseSources(book,p.question) ?:return ErrandPromiseKept(open=true)
        val first=store.none()
        // Given by place: the reply it came from is Errand.reply (a check's own field; a look never had one).
        val errand=Errand(ERRAND_ID+UUID.randomUUID(),book,0,"look",p.question,errandPromiseDue(p,now),web,saved,
            if(web>0)errandQuery(p.question) else "",e.id,e.posted)
        // The receipt goes first: a second keep at the same moment (chat free twice, a tap) finds it and makes no errand.
        app.tape.configure(promisedKey(e.id),errand.id)
        if(!runCatching{store.create(errand,now)}.getOrDefault(false)){app.tape.configure(promisedKey(e.id),"");return ErrandPromiseKept()}
        return ErrandPromiseKept(errand.id,first)
    }
}
fun declineErrandPromise(app:TallyApp,turn:String){app.tape.configure(promisedKey(turn),"no");app.changed()}
fun cancelErrandPromise(app:TallyApp,turn:String,e:Errand):Boolean{
    val ok=ErrandStore(app).cancel(e)
    app.tape.configure(promisedKey(turn),"no")
    app.changed()
    return ok
}

// The newest reply each profile's chat has looked at already (no promise, or one past keeping), so a free chat reads the
// book again only after another reply.
private val promiseLooked=ConcurrentHashMap<String,String>()
// When the profile keeps her promises without asking (ErrandsFeature.chatFree): the newest reply's promise, once, as soon
// as chat is free. Not one from more than three days ago (an errand that late doesn't run), and not without a source.
fun keepErrandPromiseQuietly(app:TallyApp,book:String,now:Long=System.currentTimeMillis()){
    if(!app.errandPromisesKept(book))return
    val (turn,at)=app.tape.readableDatabase.rawQuery("SELECT turn_id,stamped_ms FROM tape WHERE kind='reply' AND book=? ORDER BY seq DESC LIMIT 1",
        arrayOf(book)).use{if(it.moveToFirst())it.getString(0) to it.getLong(1) else null} ?:return
    if(promiseLooked[book]==turn)return
    if(now-at>3*PROMISE_DAY || app.errandPromiseReceipt(turn).isNotEmpty()){promiseLooked[book]=turn;return}
    val b=app.tape.load(book)
    val e=b.errandPromiseReply()?.takeIf{it.id==turn}
    val p=e?.let{errandPromise(b,it)}
    if(e==null || p==null){promiseLooked[book]=turn;return}
    if(!keepErrandPromise(app,book,e,p,now).open)promiseLooked[book]=turn
}

// ---- Under her reply ----

@Composable private fun PromiseButton(label:String,enabled:Boolean,modifier:Modifier=Modifier,onClick:()->Unit)=
    TextButton(enabled=enabled,onClick=onClick,modifier=modifier,contentPadding=PaddingValues(horizontal=3.dp)){
        Icon(Icons.Outlined.TravelExplore,null,Modifier.size(17.dp))
        Text(label,Modifier.padding(start=6.dp))
    }

// Under a reply that used no sources (ErrandLine): her promise to look into something. "Let <name> look into it ·
// tomorrow 8 AM" keeps it in one tap; kept, "<name> writes back about it tomorrow at 8 AM" with Cancel.
@Composable fun ErrandPromiseRow(vm:HomeModel,book:LetterBook,e:Exchange,text:String,free:Boolean){
    val app=vm.app
    val excluded=book.memory.marks[e.id]==Marking.EXCLUDE
    val promised=remember(e.id,text,excluded){if(text.isEmpty())null else errandPromise(book,e)} ?:return
    val newest=book.errandPromiseReply()?.id==e.id
    val revision by app.revision.collectAsState()
    val seen by produceState<Triple<Boolean,String,Errand?>?>(null,book.id,e.id,revision){
        value=withContext(Dispatchers.IO){runCatching{
            val store=ErrandStore(app)
            val receipt=app.errandPromiseReceipt(e.id)
            Triple(store.enabled(book.id),receipt,receipt.takeIf{isErrand(it)}?.let{store.get(it)})
        }.getOrNull()}
    }
    val (enabled,receipt,errand)=seen ?:return
    val name=book.displayName
    val scope=rememberCoroutineScope()
    val ask=rememberAskNotifications(vm)
    var working by remember(e.id){mutableStateOf(false)}
    val now=System.currentTimeMillis()
    when(errandPromiseLine(newest,enabled,receipt,errand)){
        ErrandPromiseLine.NONE->{}
        ErrandPromiseLine.TURN_ON->PromiseButton("Turn on errands to let $name look into it",free){vm.pauseDispatch();vm.page=Page.ERRANDS}
        ErrandPromiseLine.OFFER->Row(verticalAlignment=Alignment.CenterVertically){
            PromiseButton("Let $name look into it · "+errandPromiseWhen(errandPromiseDue(promised,now),now),free && !working,Modifier.weight(1f,false)){
                working=true
                scope.launch{
                    val kept=withContext(Dispatchers.IO){runCatching{keepErrandPromise(app,book.id,e,promised)}.getOrNull()}
                    working=false
                    when{
                        kept!=null && kept.open->{
                            vm.pauseDispatch()
                            ErrandSeed.pending=ErrandDraft(book.id,promised.question,promised.sentence,e.id,errandPromiseDue(promised,System.currentTimeMillis()))
                            vm.page=Page.ERRANDS
                        }
                        kept!=null && kept.id!=null->if(kept.first)ask()
                        kept==null || !kept.already->vm.problem="Couldn’t keep this errand. Check that errands are on for this profile and try again."
                    }
                }
            }
            TextButton(enabled=free && !working,onClick={
                working=true
                scope.launch{withContext(Dispatchers.IO){runCatching{declineErrandPromise(app,e.id)}};working=false}
            }){Text("Not now",fontSize=13.sp)}
        }
        ErrandPromiseLine.PLANNED,ErrandPromiseLine.UNDER_WAY->Row(verticalAlignment=Alignment.CenterVertically){
            val kept=errand!!
            PromiseButton(if(kept.state=="planned")"$name writes back about it "+errandPromiseAt(kept.next,now) else "$name is looking into it",
                free,Modifier.weight(1f,false)){vm.page=Page.ERRANDS}
            TextButton(enabled=free && !working,onClick={
                working=true
                scope.launch{withContext(Dispatchers.IO){runCatching{cancelErrandPromise(app,e.id,kept)}};working=false}
            }){Text("Cancel",fontSize=13.sp)}
        }
        ErrandPromiseLine.FAILED->PromiseButton("$name couldn’t finish looking into it",free){vm.page=Page.ERRANDS}
    }
}
