package org.wholemachine.tally

// Specialists in Tally's world (design-014 §3.5). While true: the writer is asking a second model a question. News once,
// at its answer time: they have its answer and haven't shared it (design-015 D17). Never the question or the answer: an
// answer reaches Tally only when the writer shares an excerpt, which then rides in that letter itself. Two lines at most,
// newest first. Reads only.
fun consultWorld(ctx:WorldContext):List<WorldLine> =
    runCatching{consultLines(ConsultStore(ctx.app.tape).list(ctx.book.id),ctx.book.letters,ctx.turn,ctx.now,ctx.told)}.getOrDefault(emptyList())

// A request ends within five minutes (the client's call timeout), so one still "asking" after ten was cut off when
// Tally closed.
private const val CONSULT_ASKING=10*60_000L
private const val CONSULT_LINES=2

fun consultLines(all:List<Consultation>,letters:List<Exchange>,turn:String,now:Long,told:Long):List<WorldLine>{
    // A letter that shares an excerpt gets its receipt (the specialist and model) with its reply. Until then, this letter
    // may be sharing any of the answers, so none is said to be unshared.
    val sharing=letters.any{it.id==turn && it.browserTurn && it.answer==null}
    fun shared(c:Consultation)=sharing || letters.any{e->e.browserTurn && e.answer!=null && e.posted>=c.at &&
        specialistLabel(e.webRefs)==(c.name+" "+c.model).trim()}
    return all.filter{c->when{
        c.asking->c.at>=now-CONSULT_ASKING
        c.answered->worldNews(c.at,told,now) && !shared(c)
        else->false
    }}.sortedByDescending{it.at}.take(CONSULT_LINES).map{c->
        val who=c.label.replace(Regex("""\s+""")," ").trim().take(80)
        fun say(model:String)=if(c.asking)"The writer is asking a second model$model a question. Its answer reaches you only if they share it."
            else "The writer asked a second model$model a question and got its answer. It reaches you only if they share it."
        if(c.asking)WorldLine(Tier.NOW,say(" ($who)"),say("")) else WorldLine(Tier.NEWS,say(" ($who)"),say(""),c.at)
    }
}
