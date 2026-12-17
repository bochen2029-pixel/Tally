package org.wholemachine.tally

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

// The tally: a checkable bet with a date, settled by the writer. Plain text work with no
// Android calls: a bet in a sentence, a likely due day, the labels and an honest score.
const val WAGER_HOUR=18
const val WAGER_CLAIM=400
const val WAGER_STAKE=120
const val WAGER_NOTE=300

data class Wager(val id:String,val book:String,val claim:String,val backer:String,val created:Long,val due:Long,
                 val state:String="open",val stake:String="",val note:String="",val settled:Long=0,
                 val source:String="",val notified:Long=0){
    val open get()=state=="open" || state=="proposed"
    // A bet that holds scores for whoever backed it. One that misses scores for the other side.
    val winner get()=when(state){"held"->backer;"missed"->if(backer=="me")"agent" else "me";else->null}
}

data class WagerScore(val me:Int=0,val agent:Int=0,val heldMe:Int=0,val missedMe:Int=0,val heldAgent:Int=0,val missedAgent:Int=0,
                      val open:Int=0,val settled:Int=0,val calledOff:Int=0,val streakBy:String?=null,val streak:Int=0,
                      val agentRight:Wager?=null,val meRight:Wager?=null)

fun wagerScore(all:List<Wager>):WagerScore{
    val done=all.filter{it.winner!=null}.sortedWith(compareByDescending<Wager>{it.settled}.thenByDescending{it.created})
    fun count(backer:String,state:String)=done.count{it.backer==backer && it.state==state}
    val last=done.firstOrNull()?.winner
    return WagerScore(done.count{it.winner=="me"},done.count{it.winner=="agent"},count("me","held"),count("me","missed"),
        count("agent","held"),count("agent","missed"),all.count{it.open},done.size,all.count{it.state=="void"},
        last,if(last==null)0 else done.takeWhile{it.winner==last}.size,
        done.firstOrNull{it.backer=="agent" && it.state=="held"},done.firstOrNull{it.backer=="me" && it.state=="held"})
}
fun WagerScore.board(name:String)="You $me · $name $agent"
fun WagerScore.counts()=listOfNotNull("$settled settled","$open open",if(calledOff>0)"$calledOff called off" else null).joinToString(" · ")
fun WagerScore.streakLine(name:String):String?=when{
    streakBy==null -> null
    streak==1 -> if(streakBy=="me")"You took the last one." else "$name took the last one."
    else -> if(streakBy=="me")"You’ve won the last $streak." else "$name has won the last $streak."
}
private fun WagerScore.stands()=when{me>agent->"$me–$agent to me";agent>me->"$agent–$me to you";else->"$me–$agent"}

fun String.wagerShown()=trim().replaceFirstChar{it.uppercaseChar()}
fun wagerWhose(w:Wager,name:String)=if(w.backer=="me")"Your bet" else "$name’s bet"
fun wagerResult(w:Wager,name:String):String=wagerWhose(w,name)+
    when(w.state){"held"->" held";"missed"->" didn’t hold";else->" was called off"}+
    when(w.winner){"me"->" · point to you";"agent"->" · point to $name";else->""}
fun wagerVerdict(w:Wager,name:String)=when(w.state){
    "held"->"It held. A point to "+(if(w.winner=="me")"you." else "$name.")
    "missed"->"It didn’t hold. A point to "+(if(w.winner=="me")"you." else "$name.")
    else->"Called off. No points."
}

private val betStarts=setOf("the","it","a","an","we","you","my","your","our","there","this","that","these","those","they",
    "he","she","his","her","its","their","someone","somebody","nobody","no","every","everyone","all","some","none","one","both",
    "neither","either","more","most")
// "that the snow comes before Christmas", ready to follow "my bet".
fun wagerThat(claim:String):String{
    var c=claim.trim().trimEnd('.','!','?','…',' ')
    if(c.length>1 && !c[1].isUpperCase() && c.substringBefore(' ').lowercase() in betStarts)c=c.replaceFirstChar{it.lowercaseChar()}
    return if(c.startsWith("that "))c else "that $c"
}

// A draft in the writer's voice. They edit it and send it themselves.
fun wagerTell(w:Wager,s:WagerScore):String{
    val bet=(if(w.backer=="me")"my bet " else "your bet ")+wagerThat(w.claim)
    val stake=w.stake.trim().trimEnd('.','!',' ').takeIf{it.isNotEmpty()}?.let{" Stake: $it."}.orEmpty()
    return when(w.state){
        "held" -> "The tally: $bet — it held. That’s ${s.stands()}.$stake"
        "missed" -> "The tally: $bet — it didn’t hold. That’s ${s.stands()}.$stake"
        else -> "The tally: I’m calling off $bet. The score stays ${s.stands()}."
    }
}

private val betInDraft=Regex("""\b(?:i bet|i'll bet|i will bet|i'd bet|bet you|wanna bet|want to bet|my money's on|my money is on)\b""",RegexOption.IGNORE_CASE)
private val betInReply=Regex("""\b(?:(?:i'll bet|i will bet|i'd bet|i bet|bet you|my money's on|my money is on)\b|wager)""",RegexOption.IGNORE_CASE)
private val betSentenceEnd=Regex("""(?<=[.!?…])\s+|(?<=[.!?…]["”')])\s+|\s*\n\s*""")
private fun betQuotes(s:String)=s.replace('’','\'').replace('‘','\'')
private val betQuoted=Regex("“[^”]*”|\"[^\"]*\"")
// "I bet!" agrees and "I bet you're tired" sympathizes. Neither is a wager unless it names a later day or what will happen.
private const val BET_STATE="""(?:you(?:'re| are| were| must|'ve| have been|'d| had)|(?:that|it)(?:'s| is| was| must))\b"""
private val betAgree=Regex("""^(?:(?:oh|ha|haha|well|yes|yeah|right)\b[,.!]*\s+)*i(?:'ll|'d| would)? bet(?:\s+you)?[\s.!?…]*$""",RegexOption.IGNORE_CASE)
private val betState=Regex("""\bbet\s+(?:that\s+)?$BET_STATE|^$BET_STATE[^.!?…]*\bi(?:'ll|'d| would)? bet[\s.!?…]*$""",RegexOption.IGNORE_CASE)
private val betAhead=Regex("""\b(?:will|won't|going to|gonna|can't|cannot|shall)\b|'ll\b(?!\s+bet)""",RegexOption.IGNORE_CASE)
private val betWord=Regex("""\bbet\b|wager""",RegexOption.IGNORE_CASE)
private fun betIdle(s:String)=betAgree.matches(s) || (betState.containsMatchIn(s) && !betAhead.containsMatchIn(s) &&
    betWord.findAll(s).count()==1 && LocalDate.now().let{today->wagerDate(s,today).let{it==null || !it.isAfter(today)}})
private fun betSentence(text:String,bets:Regex):String?{
    val t=betQuotes(text)
    // A bet in double quotation marks is someone else's words, even when the quotation runs over several sentences.
    val own=betQuoted.replace(t){" ".repeat(it.value.length)}
    var from=0
    for(cut in betSentenceEnd.findAll(t).map{it.range}+sequenceOf(t.length..t.length)){
        val s=t.substring(from,cut.first).trim()
        val mine=own.substring(from,cut.first).trim()
        if(s.length in 6..WAGER_CLAIM && bets.containsMatchIn(mine) && !betIdle(mine))return s
        from=cut.last+1
    }
    return null
}
// The sentence of a draft that makes a bet, or null.
fun draftBet(text:String)=if(text.isBlank() || text.length>4000)null else betSentence(text,betInDraft)
// The sentence of a reply that makes or mentions a bet, or null.
fun replyBet(text:String)=if(text.isBlank() || text.length>40000)null else betSentence(text,betInReply)

// "You" after the bet is the other party only before a stake or the claim's own subject: "I bet you a coffee it
// rains", "I bet you the ice holds". In "I bet you can't" it is the claim's subject and stays with the claim.
private val betYou="""(?:\s+you(?=\s*[,:]|\s+(?:(?:the|a|an|it|that|this|these|those|there|he|she|they|we|i|you|my|your|his|her|its|our|their|"""+
    """someone|somebody|nobody|no|every|everyone|some|anything|good|money|one|two|five|ten|twenty)\b|(?-i:[A-Z])|[\d${'$'}£€])))?"""
private val betLead=Regex("""^(?:(?:oh|ha|haha|well|ok|okay|look|honestly|fine|alright|so|and|but|then|still|anyway|right|yes|no)\b[,.!]*\s+)*"""+
    """(?:(?:i(?:'ll| will|'d| would)?\s+)?(?:bet|wager)|wanna bet|want to bet|my money(?:'s| is) on)"""+betYou+
    """(?:\s+(?:anything|good money|money|(?:a|an|one|two|five|ten|twenty|\d+)\s+(?:coffees?|beers?|pints?|drinks?|dinner|lunch|poem|sonnet|limerick|haiku|letter|fiver|tenner|quid|pounds?|dollars?|euros?|bucks?|cookies?)|[${'$'}£€]\d+))?"""+
    """(?:\s+on\s+it)?[,:]?\s+""",RegexOption.IGNORE_CASE)
private val betThat=Regex("""^[Tt]hat\s+(?=(?:(?:the|it|a|an|we|you|i|my|your|our|there|they|he|she|his|her|their|this|someone|somebody|nobody|no|every|everyone|all|some)\b|[A-Z]))""")
private val betTail=Regex("""[,;]?\s*\b(?:i'll bet|i bet|i'd bet|i wager)(?:\s+(?:you|on it))?\s*[.!?…]*$""",RegexOption.IGNORE_CASE)
// The claim without its lead-in: "I'll bet you a poem the ice holds." -> "the ice holds".
fun wagerClaim(sentence:String):String{
    val s=betQuotes(sentence).trim()
    val lead=betLead.find(s)
    var rest=if(lead==null)s else s.substring(lead.range.last+1).let{r->betThat.find(r)?.let{r.substring(it.range.last+1)} ?:r}
    rest=betTail.replace(rest,"").trim().trimStart('"','“').trimEnd('.','!','?','…',' ','"','”')
    if(rest.length<3)rest=s.trimEnd('.','!','?','…',' ')
    return rest.take(WAGER_CLAIM)
}

private const val DUE_MONTH="(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
private const val DUE_COUNT="(\\d{1,3}|a couple of|a couple|couple of|a few|few|a|an|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)"
private val dueIso=Regex("""\b(\d{4})-(\d{2})-(\d{2})\b""")
private val dueMonthDay=Regex("""\b(?:(by|before|on|until|till)\s+)?(?:the\s+)?(?:$DUE_MONTH\.?\s+(\d{1,2})(?:st|nd|rd|th)?|(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?$DUE_MONTH)\b(?:,?\s+(\d{4})\b)?""")
private val dueWithin=Regex("""\b(?:in|within)\s+(?:the\s+next\s+)?$DUE_COUNT\s+(day|week|fortnight|month|year)s?\b|\b$DUE_COUNT\s+(day|week|fortnight|month|year)s?\s+from\s+(?:now|today)\b""")
private val dueEndOf=Regex("""\bend\s+of\s+(?:the\s+|this\s+)?(next\s+)?(week|month|year)\b|\b(month|year)(?:'s|s)?\s+end\b""")
private val dueHoliday=Regex("""\b(?:(by|before|on|for|until|till|at|over)\s+)?(christmas eve|christmas|xmas|new year'?s eve|new year'?s day|new year'?s|new year|halloween|valentine'?s(?:\s+day)?)\b""")
private val dueMonth=Regex("""\b(by|before|in|during|until|till|(?:the\s+)?end\s+of|(?:the\s+)?(?:start|beginning)\s+of)\s+$DUE_MONTH\b""")
private val dueWeekday=Regex("""\b(?:(by|before|on|until|till|this|next|coming)\s+)?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)s?\b""")
private val dueWeekend=Regex("""\b(next\s+)?weekend\b""")
private val dueDayAfter=Regex("""\bday\s+after\s+tomorrow\b""")
private val dueTomorrow=Regex("""\btomorrow\b""")
private val dueToday=Regex("""\b(?:today|tonight|this\s+(?:morning|afternoon|evening)|end\s+of\s+(?:the\s+)?day)\b""")
private val dueNextSpan=Regex("""\b(next|this)\s+(week|month|year)\b""")

// A likely due day for a bet written in plain words, or null when none is named.
fun wagerDate(text:String,today:LocalDate):LocalDate?{
    val t=betQuotes(text).lowercase(Locale.ROOT)
    fun month(w:String)=listOf("jan","feb","mar","apr","may","jun","jul","aug","sep","oct","nov","dec").indexOf(w.take(3))+1
    fun count(w:String)=w.toIntOrNull() ?: when(w){"two","a couple of","a couple","couple of"->2;"three","a few","few"->3
        "four"->4;"five"->5;"six"->6;"seven"->7;"eight"->8;"nine"->9;"ten"->10;"eleven"->11;"twelve"->12;else->1}
    // The next time a day of the year comes round. "Before" needs it still ahead and means the day before.
    fun next(m:Int,d:Int,before:Boolean):LocalDate?{
        if(m !in 1..12 || d !in 1..31)return null
        fun on(y:Int)=YearMonth.of(y,m).let{it.atDay(minOf(d,it.lengthOfMonth()))}
        val x=on(today.year).let{if(it.isBefore(today) || (before && !it.isAfter(today)))on(today.year+1) else it}
        return if(before)x.minusDays(1) else x
    }
    val found:LocalDate?=dueIso.find(t)?.let{m->
            runCatching{LocalDate.of(m.groupValues[1].toInt(),m.groupValues[2].toInt(),m.groupValues[3].toInt())}.getOrNull()}
        ?: dueMonthDay.find(t)?.let{m->
            val g=m.groupValues
            val mo=month(g[2].ifEmpty{g[5]})
            val d=g[3].ifEmpty{g[4]}.toInt()
            val before=g[1]=="before"
            if(g[6].isEmpty())next(mo,d,before)
            else runCatching{LocalDate.of(g[6].toInt(),mo,d).let{if(before)it.minusDays(1) else it}}.getOrNull()
        }
        ?: dueWithin.find(t)?.let{m->
            val g=m.groupValues
            val n=count(g[1].ifEmpty{g[3]}).toLong()
            when(g[2].ifEmpty{g[4]}){"day"->today.plusDays(n);"week"->today.plusWeeks(n);"fortnight"->today.plusWeeks(2*n)
                "month"->today.plusMonths(n);else->today.plusYears(n)}
        }
        ?: dueEndOf.find(t)?.let{m->
            val ahead=if(m.groupValues[1].isEmpty())0L else 1L
            when(m.groupValues[2].ifEmpty{m.groupValues[3]}){
                "week"->today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).plusWeeks(ahead)
                "month"->today.plusMonths(ahead).with(TemporalAdjusters.lastDayOfMonth())
                else->LocalDate.of(today.year+ahead.toInt(),12,31)
            }
        }
        ?: dueHoliday.find(t)?.let{m->
            val name=m.groupValues[2]
            val (mo,d)=when{name=="christmas eve"->12 to 24;name=="christmas" || name=="xmas"->12 to 25
                name.endsWith("eve")->12 to 31;name.startsWith("new year")->1 to 1;name=="halloween"->10 to 31;else->2 to 14}
            next(mo,d,m.groupValues[1]=="before")
        }
        ?: dueMonth.find(t)?.let{m->
            val prep=m.groupValues[1]
            val mo=month(m.groupValues[2])
            when{
                prep=="before" -> next(mo,1,true)
                prep=="in" || prep=="during" || prep.endsWith("end of") -> next(mo,31,false)
                else -> next(mo,1,false)
            }
        }
        ?: (if(dueDayAfter.containsMatchIn(t))today.plusDays(2) else null)
        ?: (if(dueTomorrow.containsMatchIn(t))today.plusDays(1) else null)
        ?: dueWeekday.find(t)?.let{m->
            val named=DayOfWeek.valueOf(m.groupValues[2].uppercase(Locale.ROOT))
            // "Next Friday" is the Friday of next week, never tomorrow. "This Friday" said on a Friday is today.
            val day=when(m.groupValues[1]){
                "next"->today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).with(TemporalAdjusters.nextOrSame(named))
                "this"->today.with(TemporalAdjusters.nextOrSame(named))
                else->today.with(TemporalAdjusters.next(named))
            }
            if(m.groupValues[1]=="before")day.minusDays(1) else day
        }
        ?: dueWeekend.find(t)?.let{m->
            (if(m.groupValues[1].isEmpty())today else today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)))
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
        }
        ?: (if(dueToday.containsMatchIn(t))today else null)
        ?: dueNextSpan.find(t)?.let{m->
            val ahead=m.groupValues[1]=="next"
            when(m.groupValues[2]){
                "week"->if(ahead)today.plusWeeks(1) else today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
                "month"->if(ahead)today.plusMonths(1) else today.with(TemporalAdjusters.lastDayOfMonth())
                else->if(ahead)today.plusYears(1) else LocalDate.of(today.year,12,31)
            }
        }
    return found?.takeIf{!it.isBefore(today) && it.isBefore(today.plusYears(20))}
}
// With no day named, a week from today.
fun wagerDue(text:String,today:LocalDate):LocalDate=wagerDate(text,today) ?: today.plusDays(7)

// A day becomes a moment: early evening, or the last minute of today once evening has passed.
fun wagerDueAt(date:LocalDate,now:Long=System.currentTimeMillis(),zone:ZoneId=ZoneId.systemDefault()):Long{
    val evening=date.atTime(WAGER_HOUR,0).atZone(zone).toInstant().toEpochMilli()
    return if(evening>now)evening else date.atTime(23,59).atZone(zone).toInstant().toEpochMilli()
}
fun wagerDueLabel(due:Long,now:Long,zone:ZoneId=ZoneId.systemDefault()):String{
    val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day=Instant.ofEpochMilli(due).atZone(zone).toLocalDate()
    val days=ChronoUnit.DAYS.between(today,day)
    return when{
        days<0 -> "overdue"
        days==0L -> "due today"
        days==1L -> "due tomorrow"
        days<14 -> "due in $days days"
        days<63 -> "due in ${days/7} weeks"
        else -> ChronoUnit.MONTHS.between(today,day).let{if(it<24)"due in $it months" else "due in ${it/12} years"}
    }
}
fun wagerDay(t:Long,now:Long,zone:ZoneId=ZoneId.systemDefault()):String{
    val d=Instant.ofEpochMilli(t).atZone(zone)
    val sameYear=d.year==Instant.ofEpochMilli(now).atZone(zone).year
    return d.format(DateTimeFormatter.ofPattern(if(sameYear)"MMM d" else "MMM d, yyyy"))
}
// Midnight at the start of a day, for the date picker's lower bound.
fun wagerMidnight(day:LocalDate,zone:ZoneId=ZoneId.systemDefault())=day.atStartOfDay(zone).toInstant().toEpochMilli()
