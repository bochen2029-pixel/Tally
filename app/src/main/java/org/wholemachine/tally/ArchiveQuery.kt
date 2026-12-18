package org.wholemachine.tally

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.*
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.ln

data class ArchiveQuery(val terms:List<String>,val from:Long=0L,val until:Long=Long.MAX_VALUE,val explicit:Boolean=false){
    val range get()=from!=0L || until!=Long.MAX_VALUE
    val expression get()=terms.joinToString(" OR "){"\""+it+"\""}
}
private val recallWords=Regex("""(?i)\b(remember|recall|recordings?|recorded|meetings?|transcripts?|captions?|voice notes?|discussed|we discuss|talked about|we talk about|did .{1,40} (?:say|promise|agree|mention|decide)|what was said|hear again|when did we)\b""")
private val request=Regex("""(?i)^(?:(?:hey )?tally[, ]+|please )*(?:when|what|why|where|who|how|which|did|do you|can you|could you|would you|were|was|is|have we|search|check|look|tell|show|play|find|remind|recall|remember|bring up|go back|pull up)\b""")
private val optOut=Regex("""(?i)\b(?:don't|do not|never|without|avoid|stop)\s+(?:(?:please|ever|use|using|check|checking|access|accessing|search|searching|look|looking|read|reading|open|in|at|through|my|the|any|our|your)\s+){0,6}(?:recordings?|meetings?|transcripts?|captions?|notes?)\b""")
fun archiveBlocked(s:String)=optOut.containsMatchIn(s.replace('’','\''))
private val skipWords=("a an are am was were is my the all and but with in your their for to on of it its at if do does did that this those they them us he she his her me we i can could would should will you please how which what where who when why now there find look up from since before after our ours some any regarding about out back again one once never tell said say talk listen discussed discuss talked recall remember recording recordings recorded meeting meetings transcript transcripts caption captions voice notes note through between until during check search show bring hear play give mention mentioned decide agree promise need know happened much than then had has have here like just think tally hey hi really something anything last first earlier time date recently by into around").split(" ").toSet()
private val words=Regex("""[\p{L}\p{N}]+""")
private val monthNames="jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"
// A part of the day belongs to its day. Left as a search word, "yesterday evening" would only find
// lines that say "evening". "Tonight" and "this evening" can mean a time still to come, so they stay
// words. The T of an ISO time follows a digit, where there is no word boundary.
private val dates=Regex("""\b(?:\d{4}-\d{1,2}-\d{1,2}|(?:$monthNames)\.?\s+\d{1,2}(?:st|nd|rd|th)?(?:,?\s+\d{4})?|(?:today|yesterday)(?: (?:morning|afternoon|evening|night))?|this morning|last night|(?:this|last) (?:week|month|year))(?:\b|(?=t\d))(?:[ ,t]+(?:at )?(?:\d{1,2}:\d{2}(?:\s*[ap]\.?m\.?)?|\d{1,2}\s*[ap]\.?m\.?))?""")
private val timeText=Regex("""(?:[ ,]|(?<=\d)t)+(?:at )?(\d{1,2})(?::(\d{2}))?\s*([ap]\.?m\.?)?$""")
private val dayPart=Regex(""" (morning|afternoon|evening|night)$""")
private val months="jan feb mar apr may jun jul aug sep oct nov dec".split(" ")
// A day named without a year. Recordings are in the past, so "Dec 15" asked in
// January is last month, not eleven months from now. The end of a range is the
// first such day on or after its start, which lets a range cross New Year.
private fun yearless(month:Int,day:Int,anchor:LocalDate,forward:Boolean):LocalDate{
    require(month in 1..12)
    for(step in 0..8){
        val d=runCatching{LocalDate.of(anchor.year+if(forward)step else -step,month,day)}.getOrNull()?:continue
        if(if(forward)!d.isBefore(anchor) else !d.isAfter(anchor))return d
    }
    throw IllegalArgumentException("No such day")
}
private fun period(s:String,now:LocalDate,zone:ZoneId,notBefore:LocalDate?=null):Pair<Long,Long>{
    val clock=timeText.find(s)?.takeIf{it.value.contains(':')||it.groupValues[3].isNotEmpty()}
    val whole=if(clock==null)s else s.substring(0,clock.range.first).trim()
    // "This morning" is today. "Last night" is yesterday.
    val part=dayPart.find(whole)
    val raw=if(part==null)whole else when(val day=whole.substring(0,part.range.first)){"this"->"today";"last"->"yesterday";else->day}
    val first=when(raw){
        "today"->now
        "yesterday"->now.minusDays(1)
        "this week","last week"->now.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(if(raw.startsWith("last"))1 else 0)
        "this month","last month"->now.withDayOfMonth(1).minusMonths(if(raw.startsWith("last"))1 else 0)
        "this year","last year"->now.withDayOfYear(1).minusYears(if(raw.startsWith("last"))1 else 0)
        else ->{
            val digits=Regex("""\d+""").findAll(raw).map{it.value.toInt()}.toList()
            val month=months.indexOf(raw.take(3))+1
            when{
                '-' in raw->LocalDate.of(digits[0],digits[1],digits[2])
                digits.size>1->LocalDate.of(digits[1],month,digits.first())
                notBefore!=null->yearless(month,digits.first(),notBefore,true)
                else->yearless(month,digits.first(),now,false)
            }
        }
    }
    fun ms(d:LocalDateTime)=d.atZone(zone).toInstant().toEpochMilli()
    if(clock!=null){
        val a=clock.groupValues
        var h=a[1].toInt()
        if(a[3].isNotEmpty()){require(h in 1..12);h=h%12+if(a[3].startsWith('p'))12 else 0}
        val at=first.atTime(h,a[2].toIntOrNull()?:0)
        return ms(at) to ms(if(a[2].isBlank())at.plusHours(1) else at.plusMinutes(1))
    }
    // Wide on purpose, so a recording a little outside the usual hours is still found.
    if(part!=null)return when(part.groupValues[1]){
        "morning"->ms(first.atStartOfDay()) to ms(first.atTime(12,0))
        "afternoon"->ms(first.atTime(12,0)) to ms(first.atTime(18,0))
        "evening"->ms(first.atTime(17,0)) to ms(first.plusDays(1).atStartOfDay())
        else->ms(first.atTime(18,0)) to ms(first.plusDays(1).atTime(6,0))
    }
    val next=when{
        raw.endsWith("week")->first.plusWeeks(1)
        raw.endsWith("month")->first.plusMonths(1)
        raw.endsWith("year")->first.plusYears(1)
        else->first.plusDays(1)
    }
    return ms(first.atStartOfDay()) to ms(next.atStartOfDay())
}

fun archiveQuery(input:String,now:ZonedDateTime=ZonedDateTime.now()):ArchiveQuery{
    val plain=input.lowercase(Locale.ROOT).trim()
    val matched=dates.findAll(plain).toList()
    require(matched.size<=2)
    var a=0L;var b=Long.MAX_VALUE
    if(matched.isNotEmpty()){
        val x=period(matched.first().value,now.toLocalDate(),now.zone)
        val prefix=plain.take(matched.first().range.first).trimEnd()
        when{
            matched.size==2->{
                a=x.first
                val start=Instant.ofEpochMilli(a).atZone(now.zone).toLocalDate()
                b=period(matched.last().value,now.toLocalDate(),now.zone,start).second
            }
            prefix.endsWith("before")->b=x.first
            prefix.endsWith("after")->a=x.second
            prefix.endsWith("since")||prefix.endsWith("from")->a=x.first
            else->{a=x.first;b=x.second}
        }
        require(b>a)
    }
    val terms=words.findAll(dates.replace(plain," ")).map{it.value}
        .filter{it.length in 2..48 && it !in skipWords}.distinct().take(12).toList()
    return ArchiveQuery(terms,a,b,request.containsMatchIn(plain) && recallWords.containsMatchIn(plain) && !archiveBlocked(plain))
}

// Single-column SQLite FTS4 matchinfo('pcnalx'). The index supplies the
// document lengths, hit frequencies and number of matching documents.
fun bm25(blob:ByteArray):Pair<Double,Int>{
    val info=ByteBuffer.wrap(blob).order(ByteOrder.nativeOrder()).asIntBuffer()
    val phrases=info[0]
    require(info[1]==1 && phrases in 1..12 && info.limit()==5+3*phrases)
    val count=info[2].toDouble()
    val average=info[3].coerceAtLeast(1)
    val length=info[4]
    val k=1.2*(.25+.75*length/average)
    var score=0.0
    var hits=0
    repeat(phrases){i->
        val tf=info[5+i*3];val df=info[7+i*3]
        if(tf>0){
            hits++
            score+=ln(1+(count-df+.5)/(df+.5))*tf*2.2/(tf+k)
        }
    }
    return score to hits
}
