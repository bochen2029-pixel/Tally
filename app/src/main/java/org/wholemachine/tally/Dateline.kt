package org.wholemachine.tally

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

// Between calls the model has no clock. A letter written after a pause says
// when it was written, the way a letter is dated, so the reply can know that
// time has passed. Within a running conversation nothing is added.
const val DATELINE_GAP=2L*3600_000

private val dayFormat=DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy, h:mm a",Locale.US)
private val shortDay=DateTimeFormatter.ofPattern("EEEE, MMMM d",Locale.US)
private val wholeDay=DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy",Locale.US)
private val weekClock=DateTimeFormatter.ofPattern("EEEE h:mm a",Locale.US)
private val dayClock=DateTimeFormatter.ofPattern("EEEE, MMMM d, h:mm a",Locale.US)

// The latest reply or unprompted letter. Pauses and unanswered asks do not count.
fun LetterBook.lastReplyAt():Long? = letters.asReversed().firstOrNull{it.answer!=null && it.posted>0}?.posted

internal fun since(then:ZonedDateTime,now:ZonedDateTime):String {
    val minutes=ChronoUnit.MINUTES.between(then,now).coerceAtLeast(0)
    val days=ChronoUnit.DAYS.between(then.toLocalDate(),now.toLocalDate())
    return when {
        days==0L && minutes<90 -> "within the hour"
        days==0L -> (minutes/60).let{if(it==1L)"an hour ago" else "$it hours ago"}
        days==1L -> "yesterday"
        days<14 -> "$days days ago"
        days<60 -> (days/7).toString()+" weeks ago"
        days<365 -> (days/30).let{if(it<=1L)"a month ago" else "$it months ago"}
        days<730 -> "over a year ago"
        else -> (days/365).toString()+" years ago"
    }
}

// Null when the last reply is recent and from the same day. When the last letters before this one are letters she wrote
// by herself, it names them instead, after any gap (herself, as a stamp names them: "your letter of Tuesday 9:04 AM,
// which you wrote first"). lived: her calendar, in a profile written from another time (Era.kt).
fun datelineFor(lastReply:Long?,now:Long,zone:ZoneId=ZoneId.systemDefault(),herself:String="",
                lived:(ZonedDateTime)->ZonedDateTime={it}):String? {
    val at=lived(Instant.ofEpochMilli(now).atZone(zone))
    val written=at.format(dayFormat)
    if(herself.isNotEmpty())return "[$written · after $herself]"
    if(lastReply==null)return "[$written]"
    val then=lived(Instant.ofEpochMilli(lastReply).atZone(zone))
    if(now-lastReply<DATELINE_GAP && then.toLocalDate()==at.toLocalDate())return null
    val days=ChronoUnit.DAYS.between(then.toLocalDate(),at.toLocalDate())
    val day=if(days in 2..364)", on "+then.format(shortDay) else ""
    return "[$written · your last reply was "+since(then,at)+day+"]"
}

// The date line for this letter and the stamps of the earlier ones (stamped). A photo letter is dated too: the image
// turn carries the line in its words (Frame.messages). Decisions (jsonOnly) never are. A letter of another time is
// dated on her calendar (Frame.era).
fun Frame.dated(book:LetterBook,on:Boolean,now:Long=System.currentTimeMillis(),zone:ZoneId=ZoneId.systemDefault()):Frame{
    if(!on || jsonOnly)return this
    val f=stamped(true,zone)
    val herself=f.pairs.takeLastWhile{it.outgoing}.named(lived(Instant.ofEpochMilli(now).atZone(zone)),zone,this::lived)
    return f.copy(dateline=datelineFor(book.lastReplyAt(),now,zone,herself,this::lived).orEmpty())
}
// A moment as the letter's reader lives it: ours, or her calendar's in a profile of another time (Era.kt).
private fun Frame.lived(t:ZonedDateTime):ZonedDateTime=era?.lived(t) ?:t

// Earlier letters keep their dates (design-015, lane time). On the wire only, as the date line: Frame.wireText puts a
// letter's stamp before its words, and the tape, review and recall keep the words alone. Absolute words only, so a letter
// is stamped the same way in every request and a provider's cached prefix holds. Stamps count toward PAST_BYTES with the
// recent letters, as frame() counts them: while they don't fit, the oldest recent exchange gives way, with any letters she
// wrote by herself that would then lead.
fun Frame.stamped(on:Boolean=true,zone:ZoneId=ZoneId.systemDefault()):Frame{
    if(!on || jsonOnly)return this
    val back=recalled.mapTo(hashSetOf()){it.source}
    var f=this
    var marks=stampsOf(zone)
    var bytes=pairs.sumOf{if(it.id in back)0 else it.sizeInContext()}
    while(bytes+marks.values.sumOf{it.toByteArray().size+2}>PAST_BYTES){
        val recent=f.pairs.filter{it.id !in back}
        if(recent.count{!it.outgoing}<2)break
        var n=1
        while(recent[n].outgoing)n++
        val gone=recent.take(n)
        bytes-=gone.sumOf{it.sizeInContext()}
        val ids=gone.mapTo(hashSetOf()){it.id}
        f=f.copy(pairs=f.pairs.filter{it.id !in ids},omitted=f.omitted+n)
        marks=f.stampsOf(zone)
    }
    return f.copy(stamps=marks)
}

// The stamps by letter. A recalled letter (first in pairs, Memory.kt) says when it's from. Each recent letter of the writer
// begins with its date where the day changed from the writer's letter before it or two hours passed, and always the first
// of them, so letters brought back from long ago never read as part of them. A letter that follows letters she wrote by
// herself (glued to her reply in messages()) names them. Letters carried along inside another (inSequence) stay as they
// are: the letter that carried them has the one stamp.
private fun Frame.stampsOf(zone:ZoneId):Map<String,String>{
    val back=recalled.mapTo(hashSetOf()){it.source}
    val out=HashMap<String,String>()
    val herself=ArrayList<Exchange>()
    var seen=false
    var before:ZonedDateTime?=null
    for(e in pairs){
        val at=e.written(zone,this::lived)
        when{
            e.outgoing->if(seen)herself+=e
            e.id in back->out[e.id]=at?.let{"[From "+it.format(wholeDay)+" · brought back from earlier letters]"} ?:"[Brought back from earlier letters]"
            else->{
                val prev=before
                if(at!=null && (prev==null || herself.isNotEmpty() || at.toLocalDate()!=prev.toLocalDate() ||
                        at.toInstant().toEpochMilli()-prev.toInstant().toEpochMilli()>=DATELINE_GAP))
                    out[e.id]="["+at.format(dayFormat)+(if(herself.isEmpty())"" else " · after "+herself.named(at,zone,this::lived))+"]"
                before=at
                seen=true
                herself.clear()
            }
        }
    }
    return out
}

// When a letter was written: a letter that waited, when it came (its pause); else when its reply went on the tape. On the
// clock it was saved under, as its postmark and the bound volume date it (VolumeText.kt), and as its reader lives it.
private fun Exchange.written(zone:ZoneId,lived:(ZonedDateTime)->ZonedDateTime):ZonedDateTime?=
    (pause?.at?.takeIf{it>0L} ?:posted).takeIf{it>0L}?.let{t->
        lived(Instant.ofEpochMilli(t).atZone(offset?.let{runCatching{ZoneOffset.of(it)}.getOrNull()} ?:zone))
    }

// A letter she wrote by herself as the next stamp names it, by the feature that wrote it (Features.mark): its weekday and
// time when it was written within the week before ref, else its date.
private fun Exchange.byHerself(ref:ZonedDateTime,zone:ZoneId,lived:(ZonedDateTime)->ZonedDateTime):String{
    val at=written(zone,lived)?.let{t->
        val days=ChronoUnit.DAYS.between(t.toLocalDate(),ref.toLocalDate())
        " of "+t.format(if(days in 0L..6L)weekClock else if(t.year==ref.year)dayClock else dayFormat)
    }.orEmpty()
    return when(Features.mark(this)?.by){
        null->"your letter$at, which you wrote first"
        "errands"->"your errand letter$at"
        "lookback"->"your letter$at looking back at the year"
        else->"your letter$at, which you wrote by yourself"
    }
}
private fun List<Exchange>.named(ref:ZonedDateTime,zone:ZoneId,lived:(ZonedDateTime)->ZonedDateTime):String=
    map{it.byHerself(ref,zone,lived)}.let{n->
    if(n.size<2)n.joinToString("") else n.dropLast(1).joinToString(", ")+", and "+n.last()
}
