package org.wholemachine.tally

import java.time.Instant
import java.time.ZoneId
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

// Null when the last reply is recent and from the same day.
fun datelineFor(lastReply:Long?,now:Long,zone:ZoneId=ZoneId.systemDefault()):String? {
    val at=Instant.ofEpochMilli(now).atZone(zone)
    val written=at.format(dayFormat)
    if(lastReply==null)return "[$written]"
    val then=Instant.ofEpochMilli(lastReply).atZone(zone)
    if(now-lastReply<DATELINE_GAP && then.toLocalDate()==at.toLocalDate())return null
    val days=ChronoUnit.DAYS.between(then.toLocalDate(),at.toLocalDate())
    val day=if(days in 2..364)", on "+then.format(shortDay) else ""
    return "[$written · your last reply was "+since(then,at)+day+"]"
}

fun Frame.dated(book:LetterBook,on:Boolean,now:Long=System.currentTimeMillis()):Frame =
    if(!on || jpeg!=null || jsonOnly)this else copy(dateline=datelineFor(book.lastReplyAt(),now).orEmpty())
