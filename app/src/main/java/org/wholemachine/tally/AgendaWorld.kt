package org.wholemachine.tally

import java.time.ZoneId

// The agenda in Tally's world (World.kt, design-014 §3.5). NOW: the Write first letters she plans in this profile, two
// at most, soonest first, and only while Write first is on (the breaker and this profile's switch). The writer's own
// reminders and to-dos stay out, and so does the plan this note's letter is written for. Reads only.

fun agendaWorld(ctx:WorldContext):List<WorldLine>{
    val app=ctx.app
    if(!app.allows(Module.FIRST) || !runCatching{app.tape.awake(ctx.book.id)}.getOrDefault(false))return emptyList()
    val plans=runCatching{app.tape.agenda(ctx.book.id)}.getOrDefault(emptyList())
    return agendaLines(plans,ctx.turn,ctx.now,ctx.told,ctx.zone)
}

// plans: this profile's agenda. turn: the letter the note goes with; for a Write first letter, its own plan.
// One being written right now (claimed) is on its way and isn't a plan any more.
fun agendaLines(plans:List<Plan>,turn:String,now:Long,told:Long,zone:ZoneId):List<WorldLine> =
    plans.filter{it.mode=="wake" && it.state=="open" && it.due!=null && it.attempt==0L && it.id!=turn}
        .sortedBy{it.due}.take(2).map{p->
            val due=p.due ?:0L
            val at=worldWhen(due,now,zone).let{if(it.firstOrNull()?.isUpperCase()==true)"on $it" else it}
            val asked=if(p.origin=="me")" (the writer asked you to)" else ""
            // Its time came while a letter was in progress: it goes between turns, so it hasn't yet.
            fun line(topic:String)=if(due>now)"You plan to write first $at about $topic$asked."
                else "You planned to write first $at about $topic$asked; that letter hasn't gone yet."
            val text=line(worldQuote(p.topic))
            WorldLine(Tier.NOW,text,line(worldQuote(p.topic,60)).takeIf{it!=text})
        }
