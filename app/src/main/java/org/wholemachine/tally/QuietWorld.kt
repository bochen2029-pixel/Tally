package org.wholemachine.tally

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Quiet hours in Tally's world (World.kt, design-014 §3.5). AMBIENT, while true: quiet hours on the writer's phone, or
// the day's background budget spent, so she knows that what she would start by herself (a letter by post, Write first,
// a Go move while they're away, an errand) waits, while this letter goes now. Phone-wide, as the plan is. Reads only.

fun quietWorld(ctx:WorldContext):List<WorldLine>{
    val plan=runCatching{Unattended.plan(ctx.app)}.getOrNull() ?:return emptyList()
    val used=runCatching{Unattended.used(ctx.app,ctx.now)}.getOrDefault(0)
    return quietLines(plan,used,ctx.route!=null || ctx.letter!=null,ctx.now,ctx.told,ctx.zone)
}

// "8 AM", "7:30 AM" or "midnight".
private fun quietClock(t:Long,zone:ZoneId)=Instant.ofEpochMilli(t).atZone(zone).let{
    if(it.toLocalTime()==LocalTime.MIDNIGHT)"midnight" else it.format(DateTimeFormatter.ofPattern(if(it.minute==0)"h a" else "h:mm a",Locale.US))
}

// used: background requests counted today. reply: the note goes with a reply to the writer; a Write first letter is
// her own. The plan's own allowance decides, as Unattended does for every background request.
fun quietLines(plan:QuietPlan,used:Int,reply:Boolean,now:Long,told:Long,zone:ZoneId):List<WorldLine>{
    val a=plan.allowance(now,used,zone,Locale.US)
    if(a.ok)return emptyList()
    val goes=if(reply)"This reply goes now." else "This letter goes now."
    val quiet=plan.until(now,zone)
    val text=when{
        quiet!=null -> "Quiet hours on the writer's phone until ${quietClock(quiet,zone)}: anything you'd start by yourself waits until then. $goes"
        plan.limit==0 -> "The writer has set the background budget on their phone to none: anything you'd start by yourself is held. $goes"
        // Held to midnight, or to the end of quiet hours that cover it ("tomorrow at 8 AM").
        else -> "The day's background budget on the writer's phone is spent: anything you'd start by yourself waits until "+
            (if(quietClock(a.at,zone)=="midnight")"midnight" else worldWhen(a.at,now,zone))+". $goes"
    }
    return listOf(WorldLine(Tier.AMBIENT,text))
}
