package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class QuietTests {
    private val zone=ZoneId.of("America/Chicago")
    private val hour=3_600_000L
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val night=QuietPlan(on=true,start=22*60,end=8*60)
    private fun book(store:MutableMap<String,String> =ConcurrentHashMap()) = QuietBook({store[it]},{k,v->store[k]=v})

    @Test fun overnightAndDaytimeRanges(){
        // 10 PM to 8 AM runs over midnight. The end is the next morning before midnight and this morning after it.
        assertNull(night.until(at(2027,1,5,21,59),zone))
        assertEquals(at(2027,1,6,8),night.until(at(2027,1,5,22),zone))
        assertEquals(at(2027,1,6,8),night.until(at(2027,1,5,23,30),zone))
        assertEquals(at(2027,1,6,8),night.until(at(2027,1,6,0),zone))
        assertEquals(at(2027,1,6,8),night.until(at(2027,1,6,7,59),zone))
        assertNull(night.until(at(2027,1,6,8),zone))
        assertNull(night.until(at(2027,1,6,12),zone))
        // A range within one day, one that starts at midnight and one that ends at it.
        val nap=QuietPlan(on=true,start=13*60,end=15*60)
        assertNull(nap.until(at(2027,1,5,12,59),zone))
        assertEquals(at(2027,1,5,15),nap.until(at(2027,1,5,13),zone))
        assertNull(nap.until(at(2027,1,5,15),zone))
        val early=QuietPlan(on=true,start=0,end=6*60)
        assertNull(early.until(at(2027,1,5,23,59),zone))
        assertEquals(at(2027,1,6,6),early.until(at(2027,1,6,0),zone))
        val evening=QuietPlan(on=true,start=22*60,end=0)
        assertEquals(at(2027,1,6,0),evening.until(at(2027,1,5,23,59),zone))
        assertNull(evening.until(at(2027,1,6,0),zone))
        // Off, or the same start and end, is never quiet.
        assertNull(night.copy(on=false).until(at(2027,1,5,23),zone))
        assertNull(QuietPlan(on=true,start=600,end=600).until(at(2027,1,5,10),zone))
        // The answer inside quiet hours names their end.
        val held=night.allowance(at(2027,1,5,23),0,zone,Locale.US)
        assertEquals(Allowance(false,at(2027,1,6,8),"Quiet hours until 8 AM."),held)
        assertEquals("Quiet hours until 7:30 AM.",night.copy(end=7*60+30).allowance(at(2027,1,5,23),0,zone,Locale.US).why)
        assertEquals(Allowance(true,at(2027,1,6,9)),night.allowance(at(2027,1,6,9),0,zone,Locale.US))
    }

    @Test fun localTimeAndDaylightSaving(){
        // The same instant is quiet in Chicago and afternoon in Tokyo.
        val instant=Instant.parse("2027-01-06T04:00:00Z").toEpochMilli()
        assertNotNull(night.until(instant,zone))
        assertNull(night.until(instant,ZoneId.of("Asia/Tokyo")))
        // Spring forward (March 14, 2027): 8 AM is still 8 AM on the clock, so the night is an hour shorter.
        val spring=at(2027,3,14,1,30)
        assertEquals(at(2027,3,14,8),night.until(spring,zone))
        assertEquals(6*hour+30*60_000L-hour,night.until(spring,zone)!!-spring)
        // Fall back (November 7, 2027): an hour longer.
        val fall=at(2027,11,7,1,30)
        assertEquals(at(2027,11,7,8),night.until(fall,zone))
        assertEquals(6*hour+30*60_000L+hour,night.until(fall,zone)!!-fall)
        // An end the spring gap skips (2:30 AM) ends at the change itself, 3 AM daylight time.
        val gap=QuietPlan(on=true,start=22*60,end=2*60+30)
        assertEquals(ZonedDateTime.of(2027,3,14,3,0,0,0,zone).toInstant().toEpochMilli(),gap.until(at(2027,3,14,1,45),zone))
        // An end the fall overlap repeats (1:30 AM): the first one, then the second once the first has passed.
        val twice=QuietPlan(on=true,start=22*60,end=90)
        val first=ZonedDateTime.of(LocalDateTime.of(2027,11,7,1,15),zone).withEarlierOffsetAtOverlap()
        val second=first.withLaterOffsetAtOverlap()
        assertEquals(hour,second.toInstant().toEpochMilli()-first.toInstant().toEpochMilli())
        assertEquals(first.plusMinutes(15).toInstant().toEpochMilli(),twice.until(first.toInstant().toEpochMilli(),zone))
        val again=twice.until(second.toInstant().toEpochMilli(),zone)!!
        assertEquals(second.plusMinutes(15).toInstant().toEpochMilli(),again)
        assertTrue(again>second.toInstant().toEpochMilli())
    }

    @Test fun budgetCountsByLocalDayAndRollsOverAtMidnight(){
        val store=ConcurrentHashMap<String,String>()
        val b=book(store)
        b.configure(QuietPlan(limit=3))
        val late=at(2027,1,5,23,58)
        repeat(3){assertTrue(b.ask("post","",late,zone).ok)}
        assertEquals(3,b.used(late,zone))
        val spent=b.ask("go","go/a/1",late+30_000L,zone)
        assertEquals(Allowance(false,at(2027,1,6,0),"Today’s background budget is spent."),spent)
        // The held list keeps the reason and new time. Asking again for the same item replaces its line.
        b.ask("go","go/a/1",late+40_000L,zone)
        val held=b.held()
        assertEquals(1,held.size)
        assertEquals(HeldRequest("go","go/a/1","Today’s background budget is spent.",at(2027,1,6,0),late+40_000L),held.first())
        assertEquals(3,b.used(late,zone))
        // Midnight starts a new count.
        assertTrue(b.ask("first","",at(2027,1,6,0),zone).ok)
        assertEquals(1,b.used(at(2027,1,6,0,1),zone))
        assertEquals(0,b.used(late,zone))
        // With no limit nothing is held, and the plan survives a round trip through its stored form.
        val open=book()
        repeat(40){assertTrue(open.ask("post","",late,zone).ok)}
        assertEquals(40,open.used(late,zone))
        for(p in listOf(QuietPlan(),QuietPlan(on=true,start=21*60+30,end=7*60+15,limit=10),QuietPlan(limit=0)))
            assertEquals(p,QuietPlan.read(p.packed))
        for(bad in listOf(null,"","1|2|3","1|1440|480|","1|1320|-1|","1|1320|480|x","1|1320|480|5000"))
            assertEquals(QuietPlan(),QuietPlan.read(bad))
    }

    @Test fun spentBudgetWaitsOutQuietHoursAndNoneHoldsEverything(){
        val b=book()
        b.configure(night.copy(limit=1))
        assertTrue(b.ask("post","",at(2027,1,5,14),zone).ok)
        // Midnight is inside quiet hours, so the next request waits until they end.
        val next=b.ask("first","",at(2027,1,5,15),zone)
        assertFalse(next.ok)
        assertEquals(at(2027,1,6,8),next.at)
        assertEquals("Today’s background budget is spent.",next.why)
        // In quiet hours the quiet reason comes first.
        val quiet=b.ask("post","",at(2027,1,5,23),zone)
        assertEquals(at(2027,1,6,8),quiet.at)
        assertTrue(quiet.why.startsWith("Quiet hours until"))
        assertEquals(1,b.used(at(2027,1,5,23),zone))
        val none=book()
        none.configure(QuietPlan(limit=0))
        val held=none.ask("errand","",at(2027,1,5,9),zone)
        assertEquals(Allowance(false,at(2027,1,6,0),"The background budget is set to None."),held)
        assertEquals(0,none.used(at(2027,1,5,9),zone))
    }

    // A spent budget holds work to midnight, but a letter by post keeps its night rule and comes at 8 AM;
    // the held list then shows that time.
    @Test fun aLetterByPostHeldToMidnightComesInTheMorning(){
        val b=book()
        b.configure(QuietPlan(limit=1))
        assertTrue(b.ask("first","",at(2027,1,5,14),zone).ok)
        val held=b.ask("post","post/t1",at(2027,1,5,15),zone)
        assertEquals(at(2027,1,6,0),held.at)
        val morning=morningAfter(held.at,zone)
        assertEquals(at(2027,1,6,8),morning)
        b.retime("post/t1",morning)
        assertEquals(morning,b.held().single().at)
        // A time already outside the night stays as it is.
        assertEquals(at(2027,1,6,9),morningAfter(at(2027,1,6,9),zone))
    }

    @Test fun heldListKeepsTheLastSix(){
        val b=book()
        b.configure(QuietPlan(limit=0))
        for(i in 1..9)b.ask("post","post/$i",at(2027,1,5,9)+i,zone)
        // Without a reference, the same kind and new time share a line.
        b.ask("followup","",at(2027,1,5,10),zone)
        b.ask("followup","",at(2027,1,5,11),zone)
        val held=b.held()
        assertEquals(6,held.size)
        assertEquals("followup",held[0].kind)
        assertEquals(at(2027,1,5,11),held[0].held)
        assertEquals(listOf("post/9","post/8","post/7","post/6","post/5"),held.drop(1).map{it.ref})
    }

    @Test fun countingIsSafeAcrossWorkers(){
        // Each worker builds its own book over the same storage, as Unattended does. The lock is shared.
        val store=ConcurrentHashMap<String,String>()
        book(store).configure(QuietPlan(limit=25))
        val now=at(2027,3,2,14)
        val allowed=AtomicInteger()
        val pool=Executors.newFixedThreadPool(8)
        val jobs=(1..200).map{i->pool.submit{if(book(store).ask(if(i%2==0)"post" else "go","",now,zone).ok)allowed.incrementAndGet()}}
        jobs.forEach{it.get()}
        pool.shutdown()
        assertEquals(25,allowed.get())
        assertEquals(25,book(store).used(now,zone))
        // 175 held asks of two kinds with one new time make two lines.
        assertEquals(setOf("post","go"),book(store).held().map{it.kind}.toSet())
        assertEquals(2,book(store).held().size)
    }

    @Test fun aLostClaimGivesItsCountBack(){
        // Android runs a stopped plan worker again, or the sweep and a held letter's own worker wake together: both
        // ask and are allowed, one claims the work, and the other gives its count back. One piece of work, one count.
        val b=book()
        b.configure(QuietPlan(limit=3))
        val t=at(2027,1,5,9)
        assertTrue(b.ask("first","plan/a/7",t,zone).ok)
        assertTrue(b.ask("first","plan/a/7",t+5,zone).ok)
        b.giveBack(t+5,zone)
        assertEquals(1,b.used(t,zone))
        // The budget keeps the two requests the lost claim would have taken.
        assertTrue(b.ask("post","",t+10,zone).ok)
        assertTrue(b.ask("post","",t+20,zone).ok)
        assertFalse(b.ask("post","",t+30,zone).ok)
        assertEquals(3,b.used(t,zone))
        // Only the day it was counted on, and never below zero.
        b.giveBack(at(2027,1,6,9),zone)
        assertEquals(3,b.used(t,zone))
        assertEquals(0,b.used(at(2027,1,6,9),zone))
        repeat(5){b.giveBack(t,zone)}
        assertEquals(0,b.used(t,zone))
    }

    @Test fun aHeldPlanIsStillMadeWhenAndroidRunsItLate(){
        val letter=at(2027,1,5,23)
        // A plan made right after its reply has the hour, as before.
        assertEquals(letter+hour,planDeadline(letter,0L))
        // Held by quiet hours until 8 AM, a phone asleep on the nightstand runs it at 9:30: it is still made, up to
        // 36 hours after the letter. Before, it was dropped after 9 AM and Agenda kept saying Held.
        val held=at(2027,1,6,8)
        assertTrue(at(2027,1,6,9,30)<=planDeadline(letter,held))
        assertEquals(letter+36*hour,planDeadline(letter,held))
        // A hold that ends close to the 36 hours still gets its hour.
        assertEquals(letter+35*hour+30*60_000L+hour,planDeadline(letter,letter+35*hour+30*60_000L))
    }

    @Test fun aHeldLetterByPostStaysWithinItsStoredBounds(){
        val letter=at(2027,1,5,20)
        val p=Pause(Move.LATER,Basis.LETTER,letter,letter+4*hour)
        val moved=p.postponed(letter+12*hour)!!
        assertEquals(letter+12*hour,moved.due)
        assertEquals(p.at,moved.at)
        assertTrue(moved.live)
        assertEquals(moved,Pause.read(moved.packed))
        // A stored pause allows 36 hours from the letter; past that, or backwards, it can't move.
        assertNotNull(p.postponed(letter+36*hour))
        assertNull(p.postponed(letter+37*hour))
        assertNull(p.postponed(letter+3*hour))
        assertNull(p.copy(state=PauseState.HELD).postponed(letter+6*hour))
        assertNull(Pause(Move.WAIT,Basis.MORE,letter,letter+30_000L).postponed(letter+60_000L))
    }
}
