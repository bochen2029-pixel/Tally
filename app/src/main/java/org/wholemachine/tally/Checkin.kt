package org.wholemachine.tally

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Check-ins (design-checkin): the pure core, with no Android calls and no storage. When the next one is armed
// (nextCheckin), whether it goes ahead at its minute (checkinVerdict, the L1 gates R1-R10) and the topic that gives
// her the floor (checkinTopic). The worker, the page and the world line are the wiring lane's.
const val CHECKIN_ID="checkin-"
const val CHECKIN_BATTERY="checkin/battery"
// The last decisions the page shows under Lately.
const val CHECKIN_LOG=12
// Three unanswered letters of hers, of any kind, and she waits for the owner (R6, Dave's MAX_UNANSWERED_REACHES).
const val CHECKIN_UNANSWERED=3
// Answered exchanges under the profile's current prompt before the first check-in (R4b).
const val CHECKIN_EXCHANGES=3
// The owner's hours sit inside Write first's daytime, 9 AM to 9 PM (R2), in minutes after local midnight.
const val CHECKIN_DAY_START=9*60
const val CHECKIN_DAY_END=21*60
private const val MINUTE=60_000L
private const val HOUR=3_600_000L
private const val DAY=86_400_000L
// A slot is armed at least this long ahead, and at least this long before its window ends.
private const val LEAD=10*MINUTE
// A window shorter than this after its gates is passed over.
private const val SHORTEST=20*MINUTE
// The gap after her letters doubles per miss up to this many times, and never beyond 48 h (R3).
private const val SHIFTS=4
private const val LONGEST_GAP=48*HOUR
// The owner's rhythm is read from the last 60 days of their letters (§2.3b).
private const val RHYTHM_DAYS=60L
// No hour weighs less than a fifth of the busiest, so the minute never clusters at one peak (research option A).
private const val FLOOR=0.2
// "Too regular": never within half an hour of the clock time of her last letter, [PASS] or drop.
private const val REGULAR=30
// An event pulls its window's slot to 20-90 minutes after it, so the letter doesn't read as surveillance.
private const val EVENT_SOONEST=20
private const val EVENT_LATEST=90
private const val DAYS_AHEAD=7

// A letter she wrote at a check-in is an outreach line whose turn is the check-in's id.
fun isCheckin(id:String)=id.startsWith(CHECKIN_ID)
fun checkinKey(book:String)="checkin/"+book
fun checkinNextKey(book:String)="checkin/next/"+book
fun checkinLogKey(book:String)="checkin/log/"+book

// R1: two rhythms and Off. cap is her letters written first in a day, base the gap after one (R3), idle the time
// since the owner's last letter (R4), windows the parts the hours are split into (§2.3).
enum class CheckinRhythm(val code:String,val label:String,val cap:Int,val base:Long,val idle:Long,val windows:Int){
    OFF("off","Off",0,0L,0L,0),
    NOW_AND_THEN("now","Now and then",1,12*HOUR,6*HOUR,1),
    FEW("few","A few times a day",3,3*HOUR,3*HOUR,3);
    companion object { fun of(code:String?)=values().firstOrNull{it.code==code} ?:OFF }
}

// The owner's choice for one profile: the rhythm and the hours, in minutes after local midnight, kept inside 9 AM to
// 9 PM and at least an hour long. Stored in checkin/<book> as rhythm|start|end; a missing key reads as Off.
data class CheckinPlan(val rhythm:CheckinRhythm=CheckinRhythm.OFF,val start:Int=CHECKIN_DAY_START,val end:Int=CHECKIN_DAY_END){
    val on get()=rhythm!=CheckinRhythm.OFF
    val packed get()=listOf(rhythm.code,start,end).joinToString("|")
    // The hours as the owner meant them, clamped.
    fun clamped():CheckinPlan{
        val s=start.coerceIn(CHECKIN_DAY_START,CHECKIN_DAY_END-60)
        return copy(start=s,end=end.coerceIn(s+60,CHECKIN_DAY_END))
    }
    // The windows of one day, as minutes after midnight: the hours whole, or split in three equal parts.
    fun windows():List<Pair<Int,Int>>{
        val n=rhythm.windows
        if(n==0)return emptyList()
        return (0 until n).map{start+(end-start)*it/n to start+(end-start)*(it+1)/n}
    }
    companion object {
        fun read(v:String?):CheckinPlan=runCatching{
            val p=v!!.split('|')
            require(p.size==3)
            CheckinPlan(CheckinRhythm.of(p[0]),p[1].toInt(),p[2].toInt()).clamped()
        }.getOrDefault(CheckinPlan())
    }
}

// R3: base x 2^min(misses,4), never beyond 48 h. Misses count since the owner's last letter: her unanswered
// letters, her [PASS]es and the letters the filter held back. The owner's letter resets them.
fun checkinGap(rhythm:CheckinRhythm,misses:Int):Long=
    if(rhythm==CheckinRhythm.OFF)0L else min(rhythm.base shl misses.coerceIn(0,SHIFTS),LONGEST_GAP)

// What the tape and the settings say at one moment. The wiring reads them; everything here only decides.
// herLast is the latest of her last letter written by herself, her last [PASS] and her last held-back letter.
// firstToday counts every letter she wrote first today (R5): Write first's, her promises kept and check-ins.
data class CheckinFacts(
    val now:Long,
    val ownerLast:Long?=null,
    val herLast:Long?=null,
    val unanswered:Int=0,
    val misses:Int=0,
    val firstToday:Int=0,
    val answered:Int=CHECKIN_EXCHANGES,
    // The owner's letters, for their rhythm (§2.3b); only the last 60 days count.
    val ownerLetters:List<Long> = emptyList(),
    // The switches the verdict reads (R7-R9, R4c). Quiet hours and the budget are read, never counted (R8).
    val breaker:Boolean=true,
    val writeFirst:Boolean=true,
    val key:Boolean=true,
    val openProfile:Boolean=true,
    val onScreen:Boolean=false,
    val planned:Boolean=false,
    val openToALetter:Boolean=true,
    val quiet:Boolean=false,
    val budget:Boolean=true,
)

enum class CheckinOutcome{GO,PASS,STOP}

// The verdict's reasons in the order they are tried; the first wins. STOP arms nothing until a setting changes or
// the owner writes; PASS lets the window go and arms the next one.
enum class CheckinReason(val outcome:CheckinOutcome){
    BREAKER(CheckinOutcome.STOP),
    OFF(CheckinOutcome.STOP),
    FIRST_OFF(CheckinOutcome.STOP),
    NO_KEY(CheckinOutcome.STOP),
    NOT_OPEN(CheckinOutcome.PASS),
    ON_SCREEN(CheckinOutcome.PASS),
    WAITING(CheckinOutcome.STOP),
    TOO_NEW(CheckinOutcome.STOP),
    OWNER_WROTE(CheckinOutcome.PASS),
    GAP(CheckinOutcome.PASS),
    CAP(CheckinOutcome.PASS),
    PLANNED(CheckinOutcome.PASS),
    BUSY(CheckinOutcome.PASS),
    OUTSIDE(CheckinOutcome.PASS),
    QUIET(CheckinOutcome.PASS),
    BUDGET(CheckinOutcome.PASS),
    GO(CheckinOutcome.GO),
}

data class CheckinVerdict(val reason:CheckinReason,val why:String,val topic:String?=null){
    val outcome get()=reason.outcome
}

// The free decision at the armed minute (§2.3, R1-R10). event is the reason an event pulled this slot earlier.
fun checkinVerdict(plan:CheckinPlan,facts:CheckinFacts,zone:ZoneId=ZoneId.systemDefault(),event:String?=null,
                   locale:Locale=Locale.getDefault()):CheckinVerdict{
    val f=facts
    val r=plan.rhythm
    fun v(reason:CheckinReason,why:String)=CheckinVerdict(reason,why)
    if(!f.breaker)return v(CheckinReason.BREAKER,"Check-ins are off in Circuit breakers")
    if(!plan.on)return v(CheckinReason.OFF,"Check-ins are off for this profile")
    if(!f.writeFirst)return v(CheckinReason.FIRST_OFF,"Write first is off for this profile")
    if(!f.key)return v(CheckinReason.NO_KEY,"There is no key for this profile")
    if(!f.openProfile)return v(CheckinReason.NOT_OPEN,"Another profile was open in Tally")
    if(f.onScreen)return v(CheckinReason.ON_SCREEN,"Tally was open")
    if(f.unanswered>=CHECKIN_UNANSWERED)return v(CheckinReason.WAITING,"Waiting for your letter")
    if(f.answered<CHECKIN_EXCHANGES)return v(CheckinReason.TOO_NEW,"Waiting for a few more letters between you")
    f.ownerLast?.let{if(f.now-it<r.idle)return v(CheckinReason.OWNER_WROTE,"You wrote at "+checkinClock(it,zone,locale))}
    f.herLast?.let{if(f.now-it<checkinGap(r,f.misses))return v(CheckinReason.GAP,"Too soon after her last letter")}
    if(f.firstToday>=r.cap)return v(CheckinReason.CAP,"She has written first today")
    if(f.planned)return v(CheckinReason.PLANNED,"Another letter of hers is planned")
    if(!f.openToALetter)return v(CheckinReason.BUSY,"A letter is on its way")
    if(!checkinInside(plan,f.now,zone))return v(CheckinReason.OUTSIDE,"Outside your hours")
    if(f.quiet)return v(CheckinReason.QUIET,"Quiet hours")
    if(!f.budget)return v(CheckinReason.BUDGET,"The background budget is spent")
    return CheckinVerdict(CheckinReason.GO,"Asked to write",checkinTopic(f.now,f.unanswered,zone,event))
}

// Whether now falls inside the owner's hours, by the wall clock.
fun checkinInside(plan:CheckinPlan,now:Long,zone:ZoneId=ZoneId.systemDefault()):Boolean{
    val t=Instant.ofEpochMilli(now).atZone(zone)
    val m=t.hour*60+t.minute
    return m>=plan.start && m<plan.end
}

fun checkinClock(t:Long,zone:ZoneId=ZoneId.systemDefault(),locale:Locale=Locale.getDefault()):String=
    DateTimeFormatter.ofPattern("h:mm a",locale).format(Instant.ofEpochMilli(t).atZone(zone))

// "Friday-afternoon": the weekday and part of day reach her only here, because a letter she writes first has no
// date line and its own "now" is an ISO stamp with no weekday (§3, finding 2).
fun checkinWhen(now:Long,zone:ZoneId=ZoneId.systemDefault()):String{
    val t=Instant.ofEpochMilli(now).atZone(zone)
    val part=when{
        t.hour<12 -> "morning"
        t.hour<17 -> "afternoon"
        else -> "evening"
    }
    return t.dayOfWeek.getDisplayName(TextStyle.FULL,Locale.ENGLISH)+"-"+part
}

// The topic for Write first (§2.4): her floor, never an errand. It never says "check in", which would pull the model
// toward "Just checking in!". Each unanswered letter makes the next lighter (R6). event is the reason an event woke
// her (§2.3b), in words about the writer, such as "the writer played F3 on the board an hour ago without a word".
fun checkinTopic(now:Long,unanswered:Int,zone:ZoneId=ZoneId.systemDefault(),event:String?=null):String{
    val because=event?.trim()?.trimEnd('.',',',';')?.takeIf{it.isNotEmpty()}
    val lead="a "+checkinWhen(now,zone)+" letter of your own"+(because?.let{", because "+it} ?:"")
    return when{
        unanswered<=0 && because!=null -> "$lead, only if it's worth a few lines to you now: at most one question, and " +
            "nothing about how long it has been since they wrote"
        unanswered<=0 -> "$lead, only if one specific thing from your recent letters or from what is going on around them " +
            "is worth a few lines to you now: at most one question, and nothing about how long it has been since they wrote"
        unanswered==1 -> "$lead; your last one hasn't been answered, so only something small and specific that needs no " +
            "reply, or nothing. Don't repeat a question or mention the silence"
        else -> "$lead; your last two haven't been answered, so only something they would be glad to find later, " +
            "asking nothing, or nothing at all"
    }
}

// An event the sweep scored above its threshold (§2.3b, research option B): when it happened and why it matters.
data class CheckinEvent(val at:Long,val reason:String)

// An armed minute, the window it belongs to, and the event's reason when an event pulled it earlier.
data class CheckinSlot(val at:Long,val windowStart:Long,val windowEnd:Long,val event:String?=null)

// The owner's rhythm (research option A): a smoothed 24-hour histogram of their letters in the 60 days before at,
// scaled to the busiest hour and floored at a fifth of it. With no letters every hour weighs the same.
fun checkinHours(ownerLetters:List<Long>,at:Long,zone:ZoneId=ZoneId.systemDefault()):DoubleArray{
    val counts=DoubleArray(24)
    for(t in ownerLetters)if(t<at && t>=at-RHYTHM_DAYS*DAY)counts[Instant.ofEpochMilli(t).atZone(zone).hour]+=1.0
    val smooth=DoubleArray(24){0.25*counts[(it+23)%24]+0.5*counts[it]+0.25*counts[(it+1)%24]}
    val peak=smooth.maxOrNull() ?:0.0
    if(peak<=0.0)return DoubleArray(24){1.0}
    return DoubleArray(24){max(smooth[it],FLOOR*peak)/peak}
}

// A log-normal over the owner's gaps between letters, fitted by moments on their logs (in minutes). Fewer than
// three gaps give a day, give or take a factor of e.
data class CheckinGaps(val mu:Double=ln(24.0*60),val sigma:Double=1.0){
    // The hazard at a gap of the given minutes: how likely the owner is to write now, having been quiet this long.
    fun hazard(minutes:Double):Double{
        if(minutes<=1.0)return 0.0
        val z=(ln(minutes)-mu)/sigma
        if(z>5.0)return z/(sigma*minutes*(1.0-1.0/(z*z)))
        val pdf=exp(-z*z/2)/(minutes*sigma*sqrt(2*PI))
        val survival=0.5*checkinErfc(z/sqrt(2.0))
        return if(survival<=1e-12)0.0 else pdf/survival
    }
}

fun checkinGaps(ownerLetters:List<Long>,at:Long):CheckinGaps{
    val times=ownerLetters.filter{it<at && it>=at-RHYTHM_DAYS*DAY}.sorted()
    val logs=times.zipWithNext{a,b->b-a}.filter{it>=MINUTE}.map{ln(it/MINUTE.toDouble())}
    if(logs.size<3)return CheckinGaps()
    val mu=logs.average()
    val sd=sqrt(logs.sumOf{(it-mu)*(it-mu)}/(logs.size-1))
    return CheckinGaps(mu,sd.coerceIn(0.35,2.5))
}

// The complementary error function (Abramowitz and Stegun 7.1.26), good to about 1e-7.
internal fun checkinErfc(x:Double):Double{
    if(x<0)return 2.0-checkinErfc(-x)
    val t=1.0/(1.0+0.3275911*x)
    val y=t*(0.254829592+t*(-0.284496736+t*(1.421413741+t*(-1.453152027+t*1.061405429))))
    return y*exp(-x*x)
}

// A round minute is one a person would set a clock by: on the hour or a quarter past, half past or a quarter to.
fun checkinRound(t:Long,zone:ZoneId=ZoneId.systemDefault()):Boolean=Instant.ofEpochMilli(t).atZone(zone).minute%15==0

// The stable seed of a window or a day: the same book and the same start always give the same draw. SplitMix64's
// finalizer spreads neighbouring days and windows apart; java.util.Random's first draw from close seeds is close.
fun checkinSeed(book:String,n:Long):Long{
    var z=((book.hashCode().toLong() shl 32) xor n)+-7046029254386353131L
    z=(z xor (z ushr 30))*-4658895280553007687L
    z=(z xor (z ushr 27))*-7723592293110705685L
    return z xor (z ushr 31)
}

// Now and then rests on about one day in three, by a roll that is stable within the day.
fun checkinDayOff(book:String,day:LocalDate):Boolean=java.util.Random(checkinSeed(book,day.toEpochDay())).nextInt(3)==0

// The next armed minute (§2.3, research option E), or null when nothing should be armed: Off, three letters of
// hers unanswered, or fewer than three answered exchanges (R4b, R6). For each window from now on, up to a week
// ahead, the earliest time is the latest of the window's start, her last letter or miss plus the doubled gap (R3) and
// the owner's last letter plus the idle threshold (R4), past quiet hours; the latest is the window's end less 10
// minutes. A window she already wrote or passed in is spent, and today's are spent once the day's cap is (R5).
// The minute is drawn from the window's own seed, weighted by the owner's hours and the hazard of their gaps; round
// minutes, quiet minutes and minutes within half an hour of her last one's clock time weigh nothing. A recompute
// before the minute gives the same minute. An event may pull the slot of the window it falls in EARLIER, never
// later, and never adds a slot.
fun nextCheckin(plan:CheckinPlan,book:String,facts:CheckinFacts,zone:ZoneId=ZoneId.systemDefault(),
                quietUntil:(Long)->Long? = {null},event:CheckinEvent?=null):CheckinSlot?{
    val f=facts
    val r=plan.rhythm
    if(!plan.on || f.unanswered>=CHECKIN_UNANSWERED || f.answered<CHECKIN_EXCHANGES)return null
    val today=Instant.ofEpochMilli(f.now).atZone(zone).toLocalDate()
    val gapEnd=f.herLast?.let{it+checkinGap(r,f.misses)} ?:Long.MIN_VALUE
    val idleEnd=f.ownerLast?.let{it+r.idle} ?:Long.MIN_VALUE
    val soonest=checkinCeil(f.now+LEAD)
    for(d in 0..DAYS_AHEAD){
        val day=today.plusDays(d.toLong())
        if(r==CheckinRhythm.NOW_AND_THEN && checkinDayOff(book,day))continue
        if(d==0 && f.firstToday>=r.cap)continue
        for((i,w) in plan.windows().withIndex()){
            val start=checkinAt(day,w.first,zone)
            val end=checkinAt(day,w.second,zone)
            if(end<=f.now)continue
            if(f.herLast!=null && f.herLast in start until end)continue
            val latest=checkinFloor(end-LEAD)
            val earliest=checkinPastQuiet(checkinCeil(maxOf(start,gapEnd,idleEnd)),latest,quietUntil)
            if(latest-max(earliest,soonest)<SHORTEST)continue
            val weight=checkinWeight(f,zone,start,quietUntil)
            val rnd=java.util.Random(checkinSeed(book,start))
            var at=checkinDraw(earliest,latest,weight,rnd) ?:continue
            if(at<soonest)at=checkinDraw(max(earliest,soonest),latest,weight,rnd) ?:continue
            val slot=CheckinSlot(at,start,end)
            // The event's window is the first that ends after it: overnight events belong to the morning's.
            val opens=if(i==0)checkinAt(day.minusDays(1),plan.end,zone) else start
            val e=event?.takeIf{it.at>=opens && it.at<end} ?:return slot
            return checkinEarlier(slot,e,book,max(earliest,soonest),latest,weight) ?:slot
        }
    }
    return null
}

// The event's slot: 20-90 minutes after it, or after the window opens (stable per event), at the next minute that
// may be drawn, if that comes before the slot already armed. Otherwise the armed slot stands.
private fun checkinEarlier(slot:CheckinSlot,e:CheckinEvent,book:String,from:Long,latest:Long,weight:(Long)->Double):CheckinSlot?{
    val jitter=EVENT_SOONEST+java.util.Random(checkinSeed(book,e.at)).nextInt(EVENT_LATEST-EVENT_SOONEST+1)
    var t=checkinCeil(max(max(e.at,slot.windowStart)+jitter*MINUTE,from))
    while(t<slot.at && t<=latest){
        if(weight(t)>0.0)return slot.copy(at=t,event=e.reason)
        t+=MINUTE
    }
    return null
}

// The weight of one minute of a window that starts at start.
private fun checkinWeight(f:CheckinFacts,zone:ZoneId,start:Long,quietUntil:(Long)->Long?):(Long)->Double{
    val hours=checkinHours(f.ownerLetters,start,zone)
    val gaps=checkinGaps(f.ownerLetters,start)
    val herClock=f.herLast?.let{Instant.ofEpochMilli(it).atZone(zone).let{t->t.hour*60+t.minute}}
    return weight@{t->
        val local=Instant.ofEpochMilli(t).atZone(zone)
        if(local.minute%15==0 || quietUntil(t)!=null)return@weight 0.0
        if(herClock!=null){
            val m=local.hour*60+local.minute
            val apart=abs(m-herClock).let{min(it,24*60-it)}
            if(apart<=REGULAR && t-f.herLast!!>=12*HOUR)return@weight 0.0
        }
        hours[local.hour]*(f.ownerLast?.let{gaps.hazard((t-it)/MINUTE.toDouble())} ?:1.0)
    }
}

// One minute between from and to, drawn by weight; the hazard is scaled to its largest value in the range and
// floored at a fifth of it, so a long silence still leaves the owner's hours in charge.
private fun checkinDraw(from:Long,to:Long,weight:(Long)->Double,rnd:java.util.Random):Long?{
    val minutes=generateSequence(checkinCeil(from)){it+MINUTE}.takeWhile{it<=to}.toList()
    if(minutes.isEmpty())return null
    val raw=minutes.map(weight)
    val top=raw.maxOrNull() ?:0.0
    if(top<=0.0)return null
    val w=raw.map{if(it<=0.0)0.0 else max(it,FLOOR*top)}
    var u=rnd.nextDouble()*w.sum()
    for(i in minutes.indices){
        if(w[i]<=0.0)continue
        u-=w[i]
        if(u<0)return minutes[i]
    }
    return minutes[w.indexOfLast{it>0.0}]
}

private fun checkinPastQuiet(t:Long,latest:Long,quietUntil:(Long)->Long?):Long{
    var at=t
    repeat(3){
        val until=quietUntil(at) ?:return at
        if(until<=at || at>latest)return at
        at=checkinCeil(until)
    }
    return at
}

private fun checkinAt(day:LocalDate,minutes:Int,zone:ZoneId):Long=
    day.atTime(minutes/60,minutes%60).atZone(zone).toInstant().toEpochMilli()
private fun checkinCeil(t:Long)=Math.floorDiv(t+MINUTE-1,MINUTE)*MINUTE
private fun checkinFloor(t:Long)=Math.floorDiv(t,MINUTE)*MINUTE

// One decision for Lately and for a learned timer later (research option E.5): when, what, which path woke her
// (window or event) and the window it fell in.
data class CheckinEntry(val at:Long,val what:String,val path:String="window",val windowStart:Long?=null)

// The log after one more decision, newest last, the last 12 kept, as lines at|path|window|what.
fun checkinLogged(old:String?,e:CheckinEntry,keep:Int=CHECKIN_LOG):String{
    val line=listOf(e.at.toString(),e.path.filter{it.isLetterOrDigit()},e.windowStart?.toString() ?:"",
        e.what.replace('\n',' ').replace('|','/')).joinToString("|")
    return (checkinLog(old).map{it.checkinLine()}+line).takeLast(keep).joinToString("\n")
}

fun checkinLog(v:String?):List<CheckinEntry> = v.orEmpty().lines().mapNotNull{l->
    val p=l.split('|',limit=4)
    if(p.size<4)null else p[0].toLongOrNull()?.let{CheckinEntry(it,p[3],p[1],p[2].toLongOrNull())}
}

private fun CheckinEntry.checkinLine()=listOf(at.toString(),path,windowStart?.toString() ?:"",what).joinToString("|")
