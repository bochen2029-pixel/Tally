package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// The tally as Tally's world tells it (WagersWorld.kt). The dates are the design's situations moved back a day
// (December 18, 2026 is a Friday), zone America/Chicago.
class WagersWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private fun bet(id:String,claim:String,backer:String,created:Long,due:Long,state:String="open",settled:Long=0L)=
        Wager(id,"b",claim,backer,created,due,state,settled=settled)
    private fun lines(all:List<Wager>,now:Long,told:Long)=wagersLines(all,now,told,zone)
    private fun texts(all:List<Wager>,now:Long,told:Long)=lines(all,now,told).map{it.text}

    // Three of hers held and three of the writer's held before: the snow makes it 4 to 3.
    private val before=(1..3).map{bet("a$it","Old bet $it","agent",at(2026,11,1,9),at(2026,11,20,18),"held",at(2026,12,it,10))}+
        (4..6).map{bet("m$it","Old bet $it","me",at(2026,11,1,9),at(2026,11,20,18),"held",at(2026,12,it,10))}
    private val snow=bet("snow","The first real snow comes before the 15th","agent",at(2026,12,1,9),at(2026,12,15,18),"held",at(2026,12,17,19,30))
    private val parcel=bet("parcel","The package from Duluth arrives by Saturday","me",at(2026,12,14,10),at(2026,12,19,18))
    private val kettle=bet("kettle","The new kettle arrives before the weekend","me",at(2026,12,12,10),at(2026,12,19,18))
    private val lake=bet("lake","The lake freezes over before New Year's","agent",at(2026,12,20,10,15),at(2026,12,30,18))

    @Test fun theSituationsInTheDesignsWords(){
        // 1 · Thursday 9:12 PM, the last reply 4 hours before.
        val one=lines(before+snow+parcel,at(2026,12,17,21,12),at(2026,12,17,17,12))
        assertEquals(listOf(
            "The writer settled your bet \"The first real snow comes before the 15th\": it held, a point to you. The tally: you 4, the writer 3.",
            "The writer's bet \"The package from Duluth arrives by Saturday\" is due Saturday at 6 PM."),one.map{it.text})
        assertEquals(listOf(Tier.NEWS,Tier.NOW),one.map{it.tier})
        assertEquals(snow.settled,one[0].at)
        // 2 · Saturday 7:30 AM, posted later.
        assertEquals(listOf("The writer's bet \"The new kettle arrives before the weekend\" is due today at 6 PM."),
            texts(listOf(kettle),at(2026,12,19,7,30),at(2026,12,18,18)))
        // 3 · Sunday 7:05 PM: her lake bet kept since, the kettle still open.
        val three=lines(listOf(kettle,lake),at(2026,12,20,19,5),at(2026,12,19,7,31))
        assertEquals(listOf(
            "The writer kept your bet \"The lake freezes over before New Year's\" as a wager, due Wednesday, December 30.",
            "The writer's bet \"The new kettle arrives before the weekend\" was due yesterday at 6 PM and isn't settled yet."),three.map{it.text})
        assertEquals(lake.created,three[0].at)
    }

    @Test fun newsIsToldOnce(){
        val now=at(2026,12,17,21,12)
        // The letter after the one that told it: the settlement is no longer news, the bet due stays.
        assertEquals(listOf("The writer's bet \"The package from Duluth arrives by Saturday\" is due Saturday at 6 PM."),
            texts(before+snow+parcel,now,at(2026,12,17,20)))
        // A bet kept since the last letter says its day once, in its news, and isn't repeated as due.
        val soon=bet("soon","The ferry runs on Christmas Eve","agent",at(2026,12,17,20,30),at(2026,12,19,18))
        assertEquals(listOf("The writer kept your bet \"The ferry runs on Christmas Eve\" as a wager, due Saturday at 6 PM."),
            texts(listOf(soon),now,at(2026,12,17,17,12)))
        assertEquals(listOf("Your bet \"The ferry runs on Christmas Eve\" is due Saturday at 6 PM."),texts(listOf(soon),now,at(2026,12,17,21)))
        // Kept and already past its day by this letter.
        assertEquals(listOf("The writer kept your bet \"The ferry runs on Christmas Eve\" as a wager. It was due today at 6 PM and isn't settled yet."),
            texts(listOf(soon.copy(created=at(2026,12,17,17,30),due=at(2026,12,17,18))),now,at(2026,12,17,17,12)))
        // Kept and settled since: the settlement says it all.
        val done=soon.copy(state="missed",settled=at(2026,12,17,21))
        assertEquals(listOf("The writer settled your bet \"The ferry runs on Christmas Eve\": it didn't hold, a point to the writer. The tally: you 0, the writer 1."),
            texts(listOf(done),now,at(2026,12,17,17,12)))
        // Never older than a week, even with no note told yet.
        assertEquals(emptyList<String>(),texts(listOf(snow.copy(settled=at(2026,12,9,9))),now,0L))
    }

    // The tally's "Write to <name> about it" leaves the result to her next note only while that note will tell it; any
    // other settled bet opened from the list gets the old draft (review 0.15).
    @Test fun aResultIsLeftToTheNoteOnlyWhileItIsNews(){
        val now=at(2026,12,17,21,12)
        val all=before+snow+parcel
        // Settled at 7:30 PM, her last reply at 5:12 PM: the next letter tells it.
        assertTrue(wagerToldNext(snow,all,now,at(2026,12,17,17,12)))
        // A letter answered since told it already.
        assertFalse(wagerToldNext(snow,all,now,at(2026,12,17,20)))
        // Over a week old, though no note was told since.
        assertFalse(wagerToldNext(before[0],all,now,0L))
        // Four results since the last letter: the note keeps the newest three.
        val four=(1..4).map{bet("n$it","New bet $it","me",at(2026,12,10,9),at(2026,12,16,18),"held",at(2026,12,17,18,it))}
        assertFalse(wagerToldNext(four[0],four,now,at(2026,12,17,17,12)))
        assertTrue(wagerToldNext(four[3],four,now,at(2026,12,17,17,12)))
        // An open bet has no result to tell.
        assertFalse(wagerToldNext(parcel,all,now,0L))
    }

    @Test fun theWritersBetsAndOneCalledOffKeepTheTallyAsItThenStood(){
        val now=at(2026,12,20,19,5)
        val told=at(2026,12,19,7,31)
        val own=bet("own","It snows on the dock by Friday","me",at(2026,12,1,9),at(2026,12,18,18),"held",at(2026,12,19,9))
        val hers=bet("hers","The ice holds by Saturday","agent",at(2026,12,1,9),at(2026,12,19,18),"missed",at(2026,12,19,19))
        val off=bet("off","The ferry keeps its winter timetable","me",at(2026,12,1,9),at(2026,12,30,18),"void",at(2026,12,20,9))
        val mine=bet("mine","The lake freezes over before New Year's","me",at(2026,12,20,10),at(2026,12,30,18))
        assertEquals(listOf(
            "The writer kept their own bet \"The lake freezes over before New Year's\" as a wager, due Wednesday, December 30.",
            "The writer settled their bet \"It snows on the dock by Friday\": it held, a point to the writer. The tally: you 0, the writer 1.",
            "The writer settled your bet \"The ice holds by Saturday\": it didn't hold, a point to the writer. The tally: you 0, the writer 2.",
            "The writer called off their bet \"The ferry keeps its winter timetable\", so it scores nothing. The tally: you 0, the writer 2."),
            texts(listOf(off,mine,hers,own),now,told))
        val lost=own.copy(state="missed")
        assertEquals("The writer settled their bet \"It snows on the dock by Friday\": it didn't hold, a point to you. The tally: you 1, the writer 0.",
            texts(listOf(lost),now,told).single())
    }

    @Test fun atMostThreeBetsDueWithinAWeekSoonestFirst(){
        val now=at(2026,12,17,21,12)
        val told=at(2026,12,17,17,12)
        val open=listOf(
            bet("late","The heron comes back","agent",at(2026,11,1,9),at(2026,12,10,18)),
            bet("sat","The package from Duluth arrives by Saturday","me",at(2026,12,1,9),at(2026,12,19,18)),
            bet("tue","The plow comes by Tuesday","me",at(2026,12,1,9),at(2026,12,22,18)),
            bet("thu","The ice is a foot thick","agent",at(2026,12,1,9),at(2026,12,24,18)),
            bet("far","The lake freezes over before New Year's","me",at(2026,12,1,9),at(2026,12,30,18)))
        assertEquals(listOf(
            "Your bet \"The heron comes back\" was due Thursday, December 10 and isn't settled yet.",
            "The writer's bet \"The package from Duluth arrives by Saturday\" is due Saturday at 6 PM.",
            "The writer's bet \"The plow comes by Tuesday\" is due Tuesday at 6 PM."),texts(open.reversed(),now,told))
        // Beyond a week nothing is due yet, and three kept since come with their news, the newest three.
        assertEquals(emptyList<String>(),texts(open.filter{it.id=="far"},now,told))
        val kept=(1..4).map{bet("k$it","Kept bet $it","agent",at(2026,12,17,18,it),at(2026,12,30,18))}
        assertEquals(listOf("Kept bet 2","Kept bet 3","Kept bet 4"),lines(kept,now,told).map{it.text.substringAfter('"').substringBefore('"')})
    }

    @Test fun aLongClaimHasAShortForm(){
        val claim="The first real snow comes before the 15th and stays on the ground through the whole of the holidays, the dock included"
        val l=lines(listOf(bet("x",claim,"me",at(2026,12,1,9),at(2026,12,19,18))),at(2026,12,17,21,12),at(2026,12,17,17,12)).single()
        assertEquals("The writer's bet "+worldQuote(claim)+" is due Saturday at 6 PM.",l.text)
        assertEquals("The writer's bet "+worldQuote(claim,48)+" is due Saturday at 6 PM.",l.short)
        assertTrue(l.short!!.length<l.text.length)
        assertNull(lines(listOf(parcel),at(2026,12,17,21,12),at(2026,12,17,17,12)).single().short)
    }

    @Test fun noWagersNoLines(){
        val now=at(2026,12,17,21,12)
        assertEquals(emptyList<WorldLine>(),lines(emptyList(),now,0L))
        assertEquals(emptyList<WorldLine>(),lines(before,now,at(2026,12,17,17,12)))
    }
}
