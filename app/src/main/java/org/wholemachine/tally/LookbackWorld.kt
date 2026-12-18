package org.wholemachine.tally

import java.time.Instant
import java.time.ZoneId

// Year in letters in Tally's world (design-014 §3.5). Ambient, for the day: the anniversary the chat line shows, by
// the same rules (OnThisDayLine): on for this profile, not hidden today, not Text only, the nearest year first and an
// exchange excluded in Memory never. News once: her letter looking back at a year reached the writer. Reads only.
fun lookbackWorld(ctx:WorldContext):List<WorldLine>{
    val store=LookbackStore(ctx.app.tape)
    val book=ctx.book
    val today=Instant.ofEpochMilli(ctx.now).atZone(ctx.zone).toLocalDate()
    val day=runCatching{
        if(ctx.app.switches.plain || !store.lineOn(book.id) || store.hiddenOn(book.id)==today.toString())null
        else onThisDay(lookLetters(book,lookWrittenAt(ctx.app.tape,book.id),ctx.zone),today){book.replies.forReader(it)}.firstOrNull()
    }.getOrNull()
    return lookbackLines(day,runCatching{store.get(book.id)}.getOrNull(),ctx.now,ctx.told,ctx.zone)
}

// When each of the writer's letters went on the tape, as the chat line reads it (a loaded book keeps only the reply's).
private fun lookWrittenAt(tape:Tape,book:String):Map<String,Long> = tape.readableDatabase.rawQuery(
    "SELECT turn_id,stamped_ms FROM tape WHERE book=? AND kind='ask'",arrayOf(book)).use{c->
    buildMap{while(c.moveToNext())put(c.getString(0),c.getLong(1))}
}

private const val LOOK_SHORT=48

fun lookbackLines(day:OnThisDay?,record:LookRecord?,now:Long,told:Long,zone:ZoneId):List<WorldLine> = buildList{
    if(record!=null && record.state=="done" && worldNews(record.at,told,now))
        add(WorldLine(Tier.NEWS,"Your letter looking back at "+record.year+" reached the writer "+worldWhen(record.at,now,zone)+
            ". It's among your letters above.",at=record.at))
    if(day!=null){
        val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        // A letter of February 29 comes round on February 28 in a year without one, and says its own day.
        val then=if(day.day.monthValue==today.monthValue && day.day.dayOfMonth==today.dayOfMonth)"On this day in "+day.day.year
            else "On "+day.day.format(lookDate)
        if(!day.outgoing && day.line==PAST_PHOTO)add(WorldLine(Tier.AMBIENT,"$then the writer sent you a photo."))
        else{
            val said=then+(if(day.outgoing)" you wrote: " else " the writer wrote: ")
            val text=said+worldQuote(day.line)
            add(WorldLine(Tier.AMBIENT,text,(said+worldQuote(day.line,LOOK_SHORT)).takeIf{it.length<text.length}))
        }
    }
}
