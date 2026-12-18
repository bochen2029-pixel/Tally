package org.wholemachine.tally

import java.time.ZoneId

// Errands in Tally's world (design-014 §3.5). News once: an errand the writer made (one made from a draft that stays
// unsent too), one the app made of her promise (design-015 #1), its letter delivered with its count of sources, one that
// couldn't finish, a check that found no change, one called off after she heard of it. While true: an errand planned,
// being looked into or written and waiting, each with "don't answer it here", soonest first. Never the letter or its
// sources. Only while this profile runs errands. Three lines of each at most. Reads only.
fun errandsWorld(ctx:WorldContext):List<WorldLine> = runCatching{
    val store=ErrandStore(ctx.app)
    // An errand that ended a week ago or more can't be news (worldNews), so only open and recent ones are read.
    if(!store.enabled(ctx.book.id))emptyList<WorldLine>()
    else errandsLines(store.around(ctx.book.id,ctx.now-WORLD_NEWS_AGE),ctx.now,ctx.told,ctx.zone)
}.getOrDefault(emptyList())

private const val ERRAND_LINES=3
private const val ERRAND_QUOTE=160
private const val ERRAND_SHORT=48

// How it looks into the question, from the sources the Errands page names (errandSourcesLabel): Web, Web page (a check
// that reads its page again) and the writer's saved records.
private fun errandHow(e:Errand):String{
    val saved="My records" in errandSourcesLabel(e).split(" + ")
    return when{
        e.web>0 && saved->"with a web search and the writer's saved records"
        e.web==2->"by reading the same page again"
        e.web>0->if(e.check)"with the same web search" else "with a web search"
        saved->"in the writer's saved records"
        else->""
    }
}

fun errandsLines(all:List<Errand>,now:Long,told:Long,zone:ZoneId):List<WorldLine>{
    val news=mutableListOf<WorldLine>()
    val standing=mutableListOf<Pair<Long,WorldLine>>()
    for(e in all.sortedBy{it.created}){
        val how=errandHow(e)
        fun at(t:Long)=worldWhen(t,now,zone)
        val asks=if(e.next>now)at(e.next) else "soon"
        // The question quoted in full with how it looks into it, and a short form: the question cut, without how.
        fun line(tier:Tier,t:Long,say:(q:String,how:String)->String):WorldLine{
            val text=say(worldQuote(e.question,ERRAND_QUOTE),if(how.isEmpty())"" else ", $how")
            return WorldLine(tier,text,say(worldQuote(e.question,ERRAND_SHORT),"").takeIf{it.length<text.length},t)
        }
        fun tell(say:(q:String,how:String)->String){news+=line(Tier.NEWS,e.finished,say)}
        when(e.state){
            "planned","running","ready"->{
                val made=e.state=="planned" && worldNews(e.created,told,now)
                // A look into it that keeps the reply it came from is her promise, kept by the app (ErrandPromise.kt).
                val promised=!e.check && e.reply.isNotEmpty()
                val l=when{
                    made && promised->line(Tier.NEWS,e.created){q,h->"The app made an errand of your promise to look into $q: "+
                        "you'll write that letter $asks$h, so don't answer it here."}
                    made && !e.check->line(Tier.NEWS,e.created){q,h->"The writer made an errand of a question for you: $q. "+
                        (if(h.isEmpty())"The app" else "You'll look into it ${h.removePrefix(", ")}; the app")+
                        " asks you for that letter $asks, so don't answer it here."}
                    made->line(Tier.NEWS,e.created){q,h->"The writer asked the app to check again on your answer to $q$h. "+
                        "If anything changed, the app asks you for a short letter about it $asks, so don't answer it here."}
                    e.state=="planned" && !e.check->line(Tier.NOW,0L){q,h->"You're looking into $q for the writer$h. "+
                        "The app asks you for that letter $asks, so don't answer it here."}
                    e.state=="planned"->line(Tier.NOW,0L){q,h->"The app checks again on your answer to $q $asks$h. "+
                        "If anything changed, it asks you for a short letter about it then, so don't answer it here."}
                    e.state=="running" && !e.check->line(Tier.NOW,0L){q,h->"You're looking into $q for the writer right now$h. "+
                        "The app asks you for that letter separately, so don't answer it here."}
                    e.state=="running"->line(Tier.NOW,0L){q,h->"The app is checking again on your answer to $q right now$h. "+
                        "If anything changed, it asks you for a short letter about it separately, so don't answer it here."}
                    !e.check->line(Tier.NOW,0L){q,_->"Your errand letter about $q is written. "+
                        "It reaches the writer once this exchange is over, so don't answer it here."}
                    else->line(Tier.NOW,0L){q,_->"Your letter on what changed since your answer to $q is written. "+
                        "It reaches the writer once this exchange is over, so don't answer it here."}
                }
                if(made)news+=l else standing+=(if(e.state=="planned")e.next else 0L) to l
            }
            "done"->if(worldNews(e.finished,told,now)){
                val n=errandSources(e.sources).size
                val sources=if(n==0)"" else if(n==1)", with 1 source" else ", with $n sources"
                tell{q,_->(if(e.check)"Your letter on what changed since your answer to $q" else "Your errand letter about $q")+
                    " reached the writer "+at(e.finished)+sources+". It's among your letters above."}
            }
            "failed"->if(worldNews(e.finished,told,now))tell{q,_->(if(e.check)"The check on your answer to $q" else "Your errand about $q")+
                " couldn't finish "+at(e.finished)+", so no letter came of it."}
            "unchanged"->if(worldNews(e.finished,told,now))tell{q,_->"The app checked again on your answer to $q "+at(e.finished)+
                ": nothing had changed, so no letter went."}
            // Called off before she heard of it: nothing to tell.
            "cancelled"->if(worldNews(e.finished,told,now) && !worldNews(e.created,told,now))tell{q,_->"The writer called off "+
                (if(e.check)"the check on your answer to $q." else "your errand about $q.")}
        }
    }
    return news.sortedBy{it.at}.takeLast(ERRAND_LINES)+standing.sortedBy{it.first}.take(ERRAND_LINES).map{it.second}
}
