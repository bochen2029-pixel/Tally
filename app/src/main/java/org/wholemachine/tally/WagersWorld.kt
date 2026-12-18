package org.wholemachine.tally

import java.time.ZoneId

// The tally in Tally's world (design-014 §3.5). News once: a bet the writer kept as a wager, one settled or called off,
// with the tally as that settlement left it. While true: open bets due within a week or already past due, soonest
// first. A bet kept since the last letter says its due day in its news and isn't repeated below it. backer "me" is the
// writer's bet, "agent" is hers ("your bet"). Three lines of each at most. Reads only.
fun wagersWorld(ctx:WorldContext):List<WorldLine> =
    runCatching{wagersLines(WagerStore(ctx.app).list(ctx.book.id),ctx.now,ctx.told,ctx.zone)}.getOrDefault(emptyList())

private const val WAGER_SOON=7*86_400_000L
private const val WAGER_LINES=3
private const val WAGER_QUOTE=160
private const val WAGER_SHORT=48

// The line with the claim quoted in full, and a short form with the claim cut when that makes it shorter.
private fun wagerLine(tier:Tier,at:Long,say:(quote:Int)->String):WorldLine{
    val text=say(WAGER_QUOTE)
    return WorldLine(tier,text,say(WAGER_SHORT).takeIf{it.length<text.length},at)
}

fun wagersLines(all:List<Wager>,now:Long,told:Long,zone:ZoneId):List<WorldLine>{
    fun yours(w:Wager)=w.backer=="agent"
    val kept=all.filter{it.open && worldNews(it.created,told,now)}.sortedBy{it.created}.takeLast(WAGER_LINES)
    val keptLines=kept.map{w->wagerLine(Tier.NEWS,w.created){q->
        "The writer kept "+(if(yours(w))"your bet " else "their own bet ")+worldQuote(w.claim,q)+" as a wager"+
            (if(w.due<=now)". It was due "+worldWhen(w.due,now,zone)+" and isn't settled yet." else ", due "+worldWhen(w.due,now,zone)+".")
    }}
    val settled=settledNews(all,now,told)
    val settledLines=settled.map{w->
        // The tally as this settlement left it: every bet settled up to it.
        val s=wagerScore(all.filter{!it.open && it.settled in 1L..w.settled})
        val tally=" The tally: you "+s.agent+", the writer "+s.me+"."
        val bet=if(yours(w))"your bet " else "their bet "
        wagerLine(Tier.NEWS,w.settled){q->when(w.state){
            "held","missed"->"The writer settled "+bet+worldQuote(w.claim,q)+": "+(if(w.state=="held")"it held" else "it didn't hold")+
                ", a point to "+(if(w.winner=="agent")"you" else "the writer")+"."+tally
            else->"The writer called off "+bet+worldQuote(w.claim,q)+", so it scores nothing."+tally
        }}
    }
    val toldKept=kept.mapTo(hashSetOf()){it.id}
    val dueLines=all.filter{it.open && it.due<=now+WAGER_SOON && it.id !in toldKept}.sortedBy{it.due}.take(WAGER_LINES).map{w->
        wagerLine(Tier.NOW,0L){q->(if(yours(w))"Your bet " else "The writer's bet ")+worldQuote(w.claim,q)+
            (if(w.due<=now)" was due "+worldWhen(w.due,now,zone)+" and isn't settled yet." else " is due "+worldWhen(w.due,now,zone)+".")}
    }
    return keptLines+settledLines+dueLines
}

// The settlements a note tells as news: since the last told note, within the week, the newest three.
private fun settledNews(all:List<Wager>,now:Long,told:Long):List<Wager> =
    all.filter{!it.open && it.settled>0L && worldNews(it.settled,told,now)}.sortedBy{it.settled}.takeLast(WAGER_LINES)
// Whether the next letter's note tells this settlement (the tally's "Write to <name> about it"). Once it was told, or a
// week has passed, or newer ones crowd it out, it isn't, and the draft must say it.
fun wagerToldNext(w:Wager,all:List<Wager>,now:Long,told:Long):Boolean = settledNews(all,now,told).any{it.id==w.id}
