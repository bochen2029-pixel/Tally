package org.wholemachine.tally

import java.time.ZoneId

// The agenda in Tally's world (World.kt, design-014 §3.5). NEWS (design-015 D6): a reminder or a to-do the app set the
// writer from her letter since her last letter, once. NOW: the Write first letters she plans in this profile, two at
// most, soonest first, and only while Write first is on (the breaker and this profile's switch). The writer's own
// reminders and to-dos stay out, and so does the plan this note's letter is written for. Reads only.

fun agendaWorld(ctx:WorldContext):List<WorldLine>{
    val app=ctx.app
    val plans=runCatching{app.tape.agenda(ctx.book.id)}.getOrDefault(emptyList())
    // When each was set is on its tape line, read only while one of hers could be news.
    val set=if(plans.none(::setFromHerLetter))emptyMap()
        else runCatching{planStamps(app,ctx.book.id,maxOf(ctx.told,ctx.now-WORLD_NEWS_AGE))}.getOrDefault(emptyMap())
    val news=agendaNews(plans,set,ctx.now,ctx.told,ctx.zone)
    if(!app.allows(Module.FIRST) || !runCatching{app.tape.awake(ctx.book.id)}.getOrDefault(false))return news
    return news+agendaLines(plans,ctx.turn,ctx.now,ctx.told,ctx.zone)
}

// A reminder or a to-do the planner set from her letter (Wakes.kt, ConsiderWorker): hers, not one the writer made.
private fun setFromHerLetter(p:Plan)=p.origin=="model" && (p.mode=="alert" || p.mode=="todo")
// Since: when each plan of hers went on the tape (kind plan, voice agent, Tape.add), by its id.
private fun planStamps(app:TallyApp,book:String,since:Long):Map<String,Long> = app.tape.readableDatabase.rawQuery(
    "SELECT turn_id,stamped_ms FROM tape WHERE kind='plan' AND book=? AND voice='agent' AND stamped_ms>?",arrayOf(book,since.toString())
).use{c->buildMap{while(c.moveToNext())put(c.getString(0),c.getLong(1))}}

private fun onWhen(t:Long,now:Long,zone:ZoneId)=worldWhen(t,now,zone).let{if(it.firstOrNull()?.isUpperCase()==true)"on $it" else it}

// News once: what the app set the writer from her letter (set: when each plan's line went on the tape), three at most,
// oldest first. "From your last letter the app set the writer a reminder, "call the landlord", today at 5 PM." One the
// writer cancelled since is no news.
fun agendaNews(plans:List<Plan>,set:Map<String,Long>,now:Long,told:Long,zone:ZoneId):List<WorldLine> =
    plans.filter{setFromHerLetter(it) && it.state!="cancelled" && (it.mode=="todo" || it.due!=null)}
        .mapNotNull{p->set[p.id]?.takeIf{worldNews(it,told,now)}?.let{p to it}}
        .sortedBy{it.second}.takeLast(3).map{(p,at)->
            fun line(topic:String)=if(p.mode=="todo")"From your last letter the app added a to-do for the writer, $topic."
                else "From your last letter the app set the writer a reminder, $topic, "+onWhen(p.due ?:0L,now,zone)+"."
            val text=line(worldQuote(p.topic))
            WorldLine(Tier.NEWS,text,line(worldQuote(p.topic,60)).takeIf{it!=text},at)
        }

// plans: this profile's agenda. turn: the letter the note goes with; for a Write first letter, its own plan.
// One being written right now (claimed) is on its way and isn't a plan any more.
fun agendaLines(plans:List<Plan>,turn:String,now:Long,told:Long,zone:ZoneId):List<WorldLine> =
    plans.filter{it.mode=="wake" && it.state=="open" && it.due!=null && it.attempt==0L && it.id!=turn}
        .sortedBy{it.due}.take(2).map{p->
            val due=p.due ?:0L
            val at=onWhen(due,now,zone)
            val asked=if(p.origin=="me")" (the writer asked you to)" else ""
            // Its time came while a letter was in progress: it goes between turns, so it hasn't yet.
            fun line(topic:String)=if(due>now)"You plan to write first $at about $topic$asked."
                else "You planned to write first $at about $topic$asked; that letter hasn't gone yet."
            val text=line(worldQuote(p.topic))
            WorldLine(Tier.NOW,text,line(worldQuote(p.topic,60)).takeIf{it!=text})
        }
