package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

// The event path (CheckinSweep.kt, design-checkin §2.3b, research option B), golden over literal lines as the sources
// give them, and the window decided once (CheckinWork.kt). Zone America/Chicago; December 18, 2026 is a Friday.
class CheckinSweepTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(d:Int,h:Int,min:Int=0)=ZonedDateTime.of(2026,12,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val now=at(18,14,0)
    private val board="go" to WorldLine(Tier.NOW,"Correspondence Go · 9 × 9, Chinese area scoring, komi 6.5 to White.\n"+
        "Last moves, newest last: 5 B F3, 6 W D7, 7 B C5.\nNow: it's your move. You have until Monday at 2 PM.",
        "Correspondence Go · 9 × 9, move 7, your move.")
    private val bet="wagers" to WorldLine(Tier.NOW,"A bet due today: \"The tap stops by Friday\", the writer for, you against.")
    private val part="chapters" to WorldLine(Tier.AMBIENT,"This part of the correspondence is the chapter \"Winter\".")
    private val quietLine="quiet" to WorldLine(Tier.AMBIENT,"Quiet hours begin at 10 PM.")
    private val yearAgo="lookback" to WorldLine(Tier.AMBIENT,"On this day a year ago the writer wrote about the first snow.")
    private val yearLetter="lookback" to WorldLine(Tier.NEWS,"Your letter looking back at 2025 reached the writer today at 9 AM.",at=at(18,9,0))
    private val planned="agenda" to WorldLine(Tier.NOW,"You plan to write first tomorrow at 9:20 AM about \"the exam\".")
    private val set="agenda" to WorldLine(Tier.NEWS,"From your last letter the app set the writer a reminder, \"call the landlord\", today at 5 PM.",at=at(18,11,0))
    private val recorded="meetings" to WorldLine(Tier.NEWS,"The writer recorded a meeting today at 11 AM, 40 minutes long.",at=at(18,12,0))
    private val settled="wagers" to WorldLine(Tier.NEWS,"The writer settled the bet \"The tap stops by Friday\": you won.",at=at(18,13,30))

    @Test fun scoresBySourceAndTier(){
        assertEquals(0.8,checkinScore(board.first,board.second),1e-9)
        assertEquals(0.64,checkinScore(bet.first,bet.second),1e-9)
        assertEquals(0.8,checkinScore(settled.first,settled.second),1e-9)
        assertEquals(0.7,checkinScore(recorded.first,recorded.second),1e-9)
        assertEquals("On this day",0.6,checkinScore(yearAgo.first,yearAgo.second),1e-9)
        assertEquals("her own year letter",0.0,checkinScore(yearLetter.first,yearLetter.second),1e-9)
        assertEquals("her own plans",0.0,checkinScore(planned.first,planned.second),1e-9)
        assertEquals("a reminder set from her letter",0.0,checkinScore(set.first,set.second),1e-9)
        assertEquals(0.0,checkinScore(part.first,part.second),1e-9)
        assertEquals(0.0,checkinScore(quietLine.first,quietLine.second),1e-9)
        assertEquals(0.0,checkinScore("postbox",WorldLine(Tier.NEWS,"A letter waits to be posted.")),1e-9)
        assertEquals(0.0,checkinScore("go",WorldLine(Tier.LETTER,"Your letter asks to play.")),1e-9)
        // Her own move changed the board's line: no event.
        assertEquals(0.0,checkinScore("go",WorldLine(Tier.NOW,"Correspondence Go · 9 × 9.\nNow: it's the writer's move. They have no clock.")),1e-9)
    }

    @Test fun theBestNewLineWakesHer(){
        val lines=listOf(bet,board,part,quietLine,planned,set)
        val seen=checkinSeenRead(checkinSeenPacked(listOf(bet,part)))
        val e=checkinEvent(lines,seen,now)
        assertEquals(CheckinEvent(now,"of something new around your letters, \"Correspondence Go · 9 × 9, move 7, your move.\""),e)
        // Her topic carries the reason.
        assertEquals("a Friday-afternoon letter of your own, because of something new around your letters, \"Correspondence Go "+
            "· 9 × 9, move 7, your move.\", only if it's worth a few lines to you now: at most one question, and nothing "+
            "about how long it has been since they wrote",checkinTopic(now,0,zone,e!!.reason))
        // News happened at its own time; a line with no short form gives its first line.
        assertEquals(CheckinEvent(at(18,13,30),"of something new around your letters, \"The writer settled the bet \\\"The tap "+
            "stops by Friday\\\": you won.\""),checkinEvent(listOf(settled,part,yearAgo),emptySet(),now))
        assertEquals(CheckinEvent(now,"of something new around your letters, \"On this day a year ago the writer wrote about "+
            "the first snow.\""),checkinEvent(listOf(yearAgo,part,yearLetter),emptySet(),now))
        // Found in the night, it pulls the morning's minute: 20 to 90 minutes into the first window, before its own draw.
        val night=CheckinEvent(at(17,23,10),"of something new around your letters, \"a stone\"")
        val few=CheckinPlan(CheckinRhythm.FEW)
        val f=CheckinFacts(now=at(17,23,15),ownerLast=at(17,12,0))
        val plain=nextCheckin(few,"b",f,zone)!!
        val pulled=nextCheckin(few,"b",f,zone,event=night)!!
        assertEquals(plain.windowStart,pulled.windowStart)
        assertEquals(at(18,9,0),pulled.windowStart)
        assertTrue(pulled.at<=plain.at)
        if(pulled.at<plain.at){
            assertEquals(night.reason,pulled.event)
            // (A round minute moves on to the next.)
            assertTrue(pulled.at>=at(18,9,20) && pulled.at<=at(18,10,31))
        }
    }

    @Test fun nothingWakesHerOtherwise(){
        val lines=listOf(bet,board,part,quietLine,planned,recorded,yearAgo,yearLetter,set,settled)
        assertNull("all seen",checkinEvent(lines,checkinSeenRead(checkinSeenPacked(lines)),now))
        assertNull("only what weighs too little",checkinEvent(listOf(part,quietLine,planned,set,yearLetter),emptySet(),now))
        assertNull(checkinEvent(emptyList(),emptySet(),now))
    }

    // The sweep arms again when nothing is armed, or the minute is far off and no event pulled it; never at the worker's
    // own time.
    @Test fun whenTheSweepArmsAgain(){
        val hour=3_600_000L
        assertTrue(checkinRearms(null,now))
        assertTrue(checkinRearms(CheckinSlot(now+2*hour,now,now+3*hour),now))
        assertTrue("its worker was lost",checkinRearms(CheckinSlot(now-2*hour,now-3*hour,now),now))
        assertFalse("the worker's time",checkinRearms(CheckinSlot(now+10*60_000L,now,now+hour),now))
        assertFalse("the worker's time",checkinRearms(CheckinSlot(now-10*60_000L,now-hour,now+hour),now))
        assertFalse("an event pulled it",checkinRearms(CheckinSlot(now+2*hour,now,now+3*hour,"a stone"),now))
        assertTrue("an event's minute long past",checkinRearms(CheckinSlot(now-2*hour,now-3*hour,now,"a stone"),now))
    }

    @Test fun whatWasSeen(){
        assertEquals(checkinHash("go",board.second),checkinHash("go",board.second.copy(short="another short form")))
        assertNotEquals(checkinHash("go",board.second),checkinHash("wagers",board.second))
        assertNotEquals(checkinHash("go",board.second),checkinHash("go",board.second.copy(text=board.second.text+" ")))
        assertEquals(16,checkinHash("go",board.second).length)
        assertEquals(setOf(checkinHash("go",board.second),checkinHash("wagers",bet.second)),checkinSeenRead(checkinSeenPacked(listOf(board,bet,board))))
        assertEquals(emptySet<String>(),checkinSeenRead(""))
        assertEquals(emptySet<String>(),checkinSeenRead(null))
        assertEquals("checkin/seen/b",checkinSeenKey("b"))
    }

    // A window is decided once at its minute: what is armed later starts at its end.
    @Test fun aWindowIsDecidedOnce(){
        val few=CheckinPlan(CheckinRhythm.FEW)
        val log=listOf(CheckinEntry(at(18,14,7),"Passed: you wrote at 1:40 PM","window",at(18,13,0)))
        assertEquals(at(18,17,0),checkinDecided(few,log,zone))
        assertEquals(at(18,21,0),checkinDecided(CheckinPlan(CheckinRhythm.NOW_AND_THEN,780,1260),log,zone))
        // The hours changed since: no window of today's starts there.
        assertNull(checkinDecided(CheckinPlan(CheckinRhythm.FEW,600,1260),log,zone))
        assertNull(checkinDecided(few,emptyList(),zone))
        assertNull(checkinDecided(few,listOf(CheckinEntry(at(18,14,7),"Passed: Tally was open")),zone))
        // Armed from there, the next minute is in the evening's window.
        val f=CheckinFacts(now=checkinDecided(few,log,zone)!!,ownerLast=at(18,13,40))
        val slot=nextCheckin(few,"b",f,zone)!!
        assertEquals(at(18,17,0),slot.windowStart)
    }
}
