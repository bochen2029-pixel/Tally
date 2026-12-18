package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Quiet hours in Tally's world (QuietWorld.kt). The design's words (design-014 §3.6), its dates a day back as
// WorldTests explains: Saturday, December 19, 2026 at 7:30 AM, a letter posted during quiet hours.
class QuietWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val night=QuietPlan(on=true,start=22*60,end=8*60)
    private val saturday=at(2026,12,19,7,30)

    @Test fun quietHoursInTheDesignsWords(){
        assertEquals(listOf(WorldLine(Tier.AMBIENT,"Quiet hours on the writer's phone until 8 AM: anything you'd start by yourself waits until then. This reply goes now.")),
            quietLines(night,0,true,saturday,0L,zone))
        // Late in the evening the end is the next morning, said the same way; an end on the half hour has its minutes.
        assertEquals("Quiet hours on the writer's phone until 7:30 AM: anything you'd start by yourself waits until then. This reply goes now.",
            quietLines(night.copy(end=7*60+30),0,true,at(2026,12,18,23,42),0L,zone).single().text)
        assertEquals("Quiet hours on the writer's phone until midnight: anything you'd start by yourself waits until then. This reply goes now.",
            quietLines(QuietPlan(on=true,start=21*60,end=0),0,true,at(2026,12,18,22),0L,zone).single().text)
        // A Write first letter is her own, not a reply.
        assertTrue(quietLines(night,0,false,saturday,0L,zone).single().text.endsWith("waits until then. This letter goes now."))
    }

    @Test fun nothingWhileBackgroundWorkCanStart(){
        assertEquals(emptyList<WorldLine>(),quietLines(night,0,true,at(2026,12,19,8),0L,zone))
        assertEquals(emptyList<WorldLine>(),quietLines(night.copy(on=false),0,true,saturday,0L,zone))
        assertEquals(emptyList<WorldLine>(),quietLines(QuietPlan(on=true,start=600,end=600),0,true,saturday,0L,zone))
        assertEquals(emptyList<WorldLine>(),quietLines(QuietPlan(limit=10),9,true,saturday,0L,zone))
        assertEquals(emptyList<WorldLine>(),quietLines(QuietPlan(),500,true,saturday,0L,zone))
    }

    @Test fun theDaysBudgetSpent(){
        val afternoon=at(2026,12,19,15)
        assertEquals(listOf(WorldLine(Tier.AMBIENT,"The day's background budget on the writer's phone is spent: anything you'd start by yourself waits until midnight. This reply goes now.")),
            quietLines(QuietPlan(limit=3),3,true,afternoon,0L,zone))
        // Quiet hours that cover midnight hold it to their end.
        assertEquals("The day's background budget on the writer's phone is spent: anything you'd start by yourself waits until tomorrow at 8 AM. This reply goes now.",
            quietLines(night.copy(limit=3),4,true,afternoon,0L,zone).single().text)
        // Quiet hours come first while they last: they end on a new day, with a new count.
        assertEquals("Quiet hours on the writer's phone until 8 AM: anything you'd start by yourself waits until then. This reply goes now.",
            quietLines(night.copy(limit=3),3,true,at(2026,12,18,23,42),0L,zone).single().text)
        // None at all is no day's budget: nothing starts in the background until the writer changes it.
        assertEquals("The writer has set the background budget on their phone to none: anything you'd start by yourself is held. This reply goes now.",
            quietLines(QuietPlan(limit=0),0,true,afternoon,0L,zone).single().text)
    }

    // What waits until quiet hours end must go then. None holds it at every hour, and a budget spent today still
    // holds it when quiet hours end the same day.
    @Test fun quietHoursSayWhenItReallyGoes(){
        assertEquals("The writer has set the background budget on their phone to none: anything you'd start by yourself is held. This reply goes now.",
            quietLines(night.copy(limit=0),0,true,saturday,0L,zone).single().text)
        // Spent before quiet hours that end at 8 AM today: held to midnight, then to the end of that night's quiet hours.
        assertEquals("The day's background budget on the writer's phone is spent: anything you'd start by yourself waits until tomorrow at 8 AM. This reply goes now.",
            quietLines(night.copy(limit=3),3,true,saturday,0L,zone).single().text)
        // An afternoon rest from 1 to 3 PM with the day's budget spent: midnight.
        val rest=QuietPlan(on=true,start=13*60,end=15*60,limit=10)
        assertEquals("The day's background budget on the writer's phone is spent: anything you'd start by yourself waits until midnight. This reply goes now.",
            quietLines(rest,10,true,at(2026,12,19,14),0L,zone).single().text)
        assertEquals("Quiet hours on the writer's phone until 3 PM: anything you'd start by yourself waits until then. This reply goes now.",
            quietLines(rest,9,true,at(2026,12,19,14),0L,zone).single().text)
    }
}
