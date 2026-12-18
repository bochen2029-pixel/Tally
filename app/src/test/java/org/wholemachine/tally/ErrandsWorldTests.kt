package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Errands as Tally's world tells them (ErrandsWorld.kt). The dates are the design's situations moved back a day
// (December 18, 2026 is a Friday), zone America/Chicago.
class ErrandsWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    // saved: the errand also searches the writer's saved records (Errand's eighth field, given by place).
    private fun errand(id:String,question:String,created:Long,due:Long,state:String="planned",web:Int=1,saved:Boolean=false,
                       finished:Long=0L,sources:Int=0,check:Boolean=false,wait:Long=0L)=
        Errand(ERRAND_ID+id,"b",created,if(check)"check" else "look",question,due,web,saved,state=state,wait=wait,finished=finished,
            sources=List(sources){ErrandSource(true,"example.com/$it","Source $it","https://example.com/$it")}.packedSources())
    private fun lines(all:List<Errand>,now:Long,told:Long)=errandsLines(all,now,told,zone)
    private fun texts(all:List<Errand>,now:Long,told:Long)=lines(all,now,told).map{it.text}

    private val ferry=errand("ferry","ferry times between Bayfield and Madeline Island over the holidays",at(2026,12,17,20,40),at(2026,12,18,8))
    private val aquarium=errand("aquarium","the aquarium's Sunday hours in winter",at(2026,12,18,17),at(2026,12,19,9))

    @Test fun theSituationsInTheDesignsWords(){
        // 1 · Thursday 9:12 PM: made from a draft since her last letter.
        val one=lines(listOf(ferry),at(2026,12,17,21,12),at(2026,12,17,17,12)).single()
        assertEquals("The writer made an errand of a question for you: \"ferry times between Bayfield and Madeline Island over the holidays\". "+
            "You'll look into it with a web search; the app asks you for that letter tomorrow at 8 AM, so don't answer it here.",one.text)
        assertEquals(Tier.NEWS,one.tier)
        assertEquals(ferry.created,one.at)
        // 2 · Saturday 7:30 AM: planned before her last letter, due at 9.
        val two=lines(listOf(aquarium),at(2026,12,19,7,30),at(2026,12,18,18)).single()
        assertEquals("You're looking into \"the aquarium's Sunday hours in winter\" for the writer, with a web search. "+
            "The app asks you for that letter today at 9 AM, so don't answer it here.",two.text)
        assertEquals(Tier.NOW,two.tier)
        // 3 · Sunday 7:05 PM: its letter went out yesterday with two sources.
        val done=aquarium.copy(state="done",finished=at(2026,12,19,9,4),
            sources=List(2){ErrandSource(true,"aquarium.example/$it","Hours $it","https://aquarium.example/$it")}.packedSources())
        val three=lines(listOf(done),at(2026,12,20,19,5),at(2026,12,19,7,31)).single()
        assertEquals("Your errand letter about \"the aquarium's Sunday hours in winter\" reached the writer yesterday at 9:04 AM, with 2 sources. "+
            "It's among your letters above.",three.text)
        assertEquals(done.finished,three.at)
    }

    @Test fun everyStateInItsOwnWords(){
        val now=at(2026,12,20,19,5)
        val told=at(2026,12,19,7,31)
        val made=at(2026,12,18,10)
        val due=at(2026,12,21,8)
        fun say(e:Errand)=texts(listOf(e),now,told).single()
        assertEquals("You're looking into \"the night train on Sundays\" for the writer right now, with a web search. "+
            "The app asks you for that letter separately, so don't answer it here.",say(errand("r","the night train on Sundays",made,due,"running")))
        assertEquals("Your errand letter about \"the night train on Sundays\" is written. It reaches the writer once this exchange is over, "+
            "so don't answer it here.",say(errand("w","the night train on Sundays",made,due,"ready")))
        assertEquals("Your errand about \"the night train on Sundays\" couldn't finish today at 8 AM, so no letter came of it.",
            say(errand("f","the night train on Sundays",made,due,"failed",finished=at(2026,12,20,8))))
        assertEquals("Your errand letter about \"the night train on Sundays\" reached the writer today at 8:02 AM, with 1 source. "+
            "It's among your letters above.",say(errand("d1","the night train on Sundays",made,due,"done",finished=at(2026,12,20,8,2),sources=1)))
        assertEquals("Your errand letter about \"the night train on Sundays\" reached the writer today at 8:02 AM. It's among your letters above.",
            say(errand("d0","the night train on Sundays",made,due,"done",finished=at(2026,12,20,8,2))))
        assertEquals("The writer called off your errand about \"the night train on Sundays\".",
            say(errand("c","the night train on Sundays",made,due,"cancelled",finished=at(2026,12,20,8))))
        // Made and called off since her last letter: she never heard of it.
        assertEquals(emptyList<String>(),texts(listOf(errand("c2","the night train on Sundays",at(2026,12,20,7),due,"cancelled",
            finished=at(2026,12,20,8))),now,told))
        // Its sources: the writer's saved records, or both.
        assertEquals("You're looking into \"the dentist's letter\" for the writer, in the writer's saved records. "+
            "The app asks you for that letter tomorrow at 8 AM, so don't answer it here.",say(errand("s","the dentist's letter",made,due,web=0,saved=true)))
        assertEquals("You're looking into \"the ferry\" for the writer, with a web search and the writer's saved records. "+
            "The app asks you for that letter tomorrow at 8 AM, so don't answer it here.",say(errand("b","the ferry",made,due,saved=true)))
        // Past its time (Android runs it late) and moved by quiet hours.
        assertEquals("You're looking into \"the ferry\" for the writer, with a web search. The app asks you for that letter soon, so don't answer it here.",
            say(errand("l","the ferry",made,at(2026,12,20,18))))
        assertEquals("You're looking into \"the ferry\" for the writer, with a web search. The app asks you for that letter tomorrow at 8:15 AM, "+
            "so don't answer it here.",say(errand("q","the ferry",made,at(2026,12,20,18),wait=at(2026,12,21,8,15))))
    }

    @Test fun aCheckAgainIsAboutHerEarlierAnswer(){
        val now=at(2026,12,20,19,5)
        val told=at(2026,12,19,7,31)
        val asked="Does the ferry still run on Sundays?"
        fun check(state:String,created:Long=at(2026,12,18,10),web:Int=1,finished:Long=0L)=
            errand("k$state",asked,created,at(2026,12,22,8),state,web,web==0,finished,sources=if(state=="done")2 else 0,check=true)
        assertEquals("The writer asked the app to check again on your answer to \"Does the ferry still run on Sundays?\", with the same web search. "+
            "If anything changed, the app asks you for a short letter about it Tuesday at 8 AM, so don't answer it here.",
            texts(listOf(check("planned",at(2026,12,20,9))),now,told).single())
        assertEquals("The app checks again on your answer to \"Does the ferry still run on Sundays?\" Tuesday at 8 AM, by reading the same page again. "+
            "If anything changed, it asks you for a short letter about it then, so don't answer it here.",
            texts(listOf(check("planned",web=2)),now,told).single())
        assertEquals("The app is checking again on your answer to \"Does the ferry still run on Sundays?\" right now, in the writer's saved records. "+
            "If anything changed, it asks you for a short letter about it separately, so don't answer it here.",
            texts(listOf(check("running",web=0)),now,told).single())
        assertEquals("The app checked again on your answer to \"Does the ferry still run on Sundays?\" today at 8 AM: nothing had changed, so no letter went.",
            texts(listOf(check("unchanged",finished=at(2026,12,20,8))),now,told).single())
        assertEquals("Your letter on what changed since your answer to \"Does the ferry still run on Sundays?\" reached the writer today at 8 AM, "+
            "with 2 sources. It's among your letters above.",texts(listOf(check("done",finished=at(2026,12,20,8))),now,told).single())
    }

    @Test fun newsIsToldOnceAndStandingErrandsAreCapped(){
        val now=at(2026,12,20,19,5)
        val done=aquarium.copy(state="done",finished=at(2026,12,19,9,4))
        assertEquals(emptyList<String>(),texts(listOf(done),now,at(2026,12,19,10)))
        // A made errand told in the letter before is standing now, no longer news.
        val made=lines(listOf(ferry),at(2026,12,17,22),at(2026,12,17,21,12)).single()
        assertEquals(Tier.NOW,made.tier)
        // Three at most, the one being looked into first, then by the time each is asked for.
        val planned=(1..4).map{errand("p$it","question number $it",at(2026,12,10,9),at(2026,12,20+it,8))}+
            errand("run","question being looked into",at(2026,12,10,9),at(2026,12,20,19),"running")
        assertEquals(listOf("question being looked into","question number 1","question number 2"),
            lines(planned,now,at(2026,12,19,7,31)).map{it.text.substringAfter('"').substringBefore('"')})
    }

    @Test fun aLongQuestionHasAShortForm(){
        val q="whether the night train from Chicago to Minneapolis still runs on Sundays in winter, and what a sleeper costs"
        val l=lines(listOf(errand("x",q,at(2026,12,10,9),at(2026,12,21,8))),at(2026,12,20,19,5),at(2026,12,19,7,31)).single()
        assertEquals("You're looking into "+worldQuote(q)+" for the writer, with a web search. The app asks you for that letter tomorrow at 8 AM, "+
            "so don't answer it here.",l.text)
        assertEquals("You're looking into "+worldQuote(q,48)+" for the writer. The app asks you for that letter tomorrow at 8 AM, "+
            "so don't answer it here.",l.short)
    }

    @Test fun noErrandsNoLines(){
        assertEquals(emptyList<WorldLine>(),lines(emptyList(),at(2026,12,20,19,5),0L))
        // Long finished: nothing to tell.
        assertEquals(emptyList<WorldLine>(),lines(listOf(aquarium.copy(state="done",finished=at(2026,12,1,9))),at(2026,12,20,19,5),0L))
    }
}
