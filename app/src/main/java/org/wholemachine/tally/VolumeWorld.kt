package org.wholemachine.tally

import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.ZoneId

// The bound volume in Tally's world (design-014 §3.5). News once: the writer made a book of this correspondence, and
// whether it carried her foreword. Its receipt volume/made/<book> is written when a made book is saved (BookPage); the
// source only reads it.
fun volumeWorld(ctx:WorldContext):List<WorldLine> =
    runCatching{volumeLines(ctx.app.tape.setting(VOLUME_MADE+ctx.book.id),ctx.now,ctx.told,ctx.zone)}.getOrDefault(emptyList())

private const val VOLUME_MADE="volume/made/"

// The receipt: when it was saved, the letters and pages of the book, the days of its first and last letters, and whether
// it carried her foreword.
fun volumeReceipt(at:Long,letters:Int,pages:Int,first:LocalDate?,last:LocalDate?,foreword:Boolean=false):String=buildJsonObject{
    put("at",at);put("letters",letters);put("pages",pages)
    if(first!=null && last!=null){put("first",first.toString());put("last",last.toString())}
    if(foreword)put("foreword",true)
}.toString()

// A made book was saved: its letters are the ones the options chose when it was made.
fun TallyApp.volumeMade(done:VolumeState.Done,now:Long=System.currentTimeMillis()){
    val days=done.book.volumeLetters(done.options,done.volume.made).mapNotNull{it.volumeTime()?.toLocalDate()}
    tape.configure(VOLUME_MADE+done.book.id,volumeReceipt(now,done.volume.letters,done.volume.pages,days.minOrNull(),days.maxOrNull(),
        done.options.foreword!=null))
}

fun volumeLines(receipt:String?,now:Long,told:Long,zone:ZoneId):List<WorldLine>{
    val o=runCatching{Json.parseToJsonElement(receipt.orEmpty()).jsonObject}.getOrNull() ?:return emptyList()
    fun value(k:String)=(o[k] as? JsonPrimitive)?.contentOrNull
    val at=value("at")?.toLongOrNull() ?:return emptyList()
    if(!worldNews(at,told,now))return emptyList()
    val letters=value("letters")?.toIntOrNull() ?:0
    val pages=value("pages")?.toIntOrNull() ?:0
    fun day(k:String)=runCatching{value(k)?.let{LocalDate.parse(it)}}.getOrNull()
    val first=day("first")
    val last=day("last")
    val span=when{
        first==null || last==null->""
        first==last->" of "+first.format(volumeDate)
        else->" from "+first.format(volumeDate)+" to "+last.format(volumeDate)
    }
    val head="The writer made a bound volume of your correspondence "+worldWhen(at,now,zone)
    val what=if(letters<=0)"" else ": "+volumeLettersLabel(letters)+span+
        (if(pages<=0)"" else (if(span.isEmpty())" on " else ", on ")+volumePagesLabel(pages))
    val yours=if(value("foreword")=="true")", with your foreword" else ""
    return listOf(WorldLine(Tier.NEWS,"$head$what$yours.",if(what.isEmpty())null else "$head$yours.",at))
}
