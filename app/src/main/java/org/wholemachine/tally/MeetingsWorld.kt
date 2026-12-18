package org.wholemachine.tally

import java.time.ZoneId

// Meetings in Tally's world (World.kt, design-014 §3.5), a source that starts off. NEWS: a meeting the writer recorded
// in this profile since her last letter, by its title, time and length; the three latest at most. Never captions, the
// brief's notes or a transcript. One still recording isn't recorded yet. Reads only.

fun meetingsWorld(ctx:WorldContext):List<WorldLine> =
    meetingsLines(runCatching{ctx.app.meetings.inventory(ctx.book.id)}.getOrDefault(emptyList()),ctx.now,ctx.told,ctx.zone)

// "under a minute", "42 minutes", "1 hour", "1 hour 5 minutes".
private fun meetingLength(ms:Long):String{
    val minutes=(ms.coerceAtLeast(0L)+30_000L)/60_000L
    fun n(k:Long,unit:String)=if(k==1L)"1 $unit" else "$k ${unit}s"
    return when{
        minutes<1L -> "under a minute"
        minutes<60L -> n(minutes,"minute")
        else -> n(minutes/60,"hour")+(if(minutes%60==0L)"" else " "+n(minutes%60,"minute"))
    }
}

// sessions: this profile's recordings (MeetingVault.inventory). A meeting is news when it ended. A title the app made
// up when the writer left it empty ("Meeting · Dec 18, 2026 · 2:00 PM") says nothing the time doesn't.
fun meetingsLines(sessions:List<Session>,now:Long,told:Long,zone:ZoneId):List<WorldLine> =
    sessions.filter{it.status!="recording" && worldNews(it.started+it.duration,told,now)}
        .sortedBy{it.started+it.duration}.takeLast(3).map{s->
            val title=s.brief.title.trim().takeUnless{it.isEmpty() || it.startsWith("Meeting · ")}?.let{", "+worldQuote(it,80)+","}.orEmpty()
            val at=worldWhen(s.started,now,zone).let{if(it.firstOrNull()?.isUpperCase()==true)"on $it" else it}
            val cut=if(s.status=="interrupted")", cut short" else ""
            WorldLine(Tier.NEWS,"The writer recorded a meeting$title $at (${meetingLength(s.duration)}$cut).",at=s.started+s.duration)
        }
