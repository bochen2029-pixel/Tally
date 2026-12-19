package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*
import java.util.Locale
import kotlin.math.sqrt

// Check-ins' pure core (Checkin.kt, design-checkin §1.2, §2.3, §2.4, §3; research-timing option E).
// Zone America/Chicago; December 18, 2026 is a Friday; the DST day is March 14, 2027.
class CheckinTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(m:Int,d:Int,h:Int,min:Int=0,y:Int=2026)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private fun local(t:Long)=Instant.ofEpochMilli(t).atZone(zone)
    private val hour=3_600_000L
    private val minute=60_000L
    private val now=CheckinPlan(CheckinRhythm.NOW_AND_THEN)
    private val few=CheckinPlan(CheckinRhythm.FEW)
    // Quiet hours from start to end (minutes after midnight), as QuietPlan.until answers: the end, or null outside.
    private fun quiet(start:Int,end:Int):(Long)->Long? = {t->
        val z=local(t)
        val m=z.hour*60+z.minute
        val inside=if(start<end)m in start until end else m>=start || m<end
        if(!inside)null else {
            val day=if(start>end && m>=start)z.toLocalDate().plusDays(1) else z.toLocalDate()
            day.atTime(end/60,end%60).atZone(zone).toInstant().toEpochMilli()
        }
    }
    // Every slot keeps the rules: inside the hours and 10 minutes before their end, not round, on a whole minute,
    // ahead of now, past the idle threshold and past the doubled gap.
    private fun assertKept(s:CheckinSlot,plan:CheckinPlan,f:CheckinFacts){
        val t=local(s.at)
        val m=t.hour*60+t.minute
        assertTrue("inside the hours: $t",m>=plan.start && m<=plan.end-10)
        assertNotEquals("not round: $t",0,t.minute%15)
        assertEquals(0,t.second)
        assertTrue("ahead: $t",s.at>=f.now+10*minute)
        f.ownerLast?.let{assertTrue("idle: $t",s.at>=it+plan.rhythm.idle)}
        f.herLast?.let{assertTrue("gap: $t",s.at>=it+checkinGap(plan.rhythm,f.misses))}
        assertTrue(s.at>=s.windowStart && s.at<s.windowEnd)
    }

    @Test fun thePlanPacksAndReads(){
        val p=CheckinPlan(CheckinRhythm.FEW,600,1200)
        assertEquals("few|600|1200",p.packed)
        assertEquals(p,CheckinPlan.read(p.packed))
        assertEquals(CheckinPlan(),CheckinPlan.read(null))
        assertFalse(CheckinPlan.read(null).on)
        assertEquals(CheckinPlan(),CheckinPlan.read("sometimes"))
        assertEquals(CheckinPlan(CheckinRhythm.NOW_AND_THEN,540,1260),CheckinPlan.read("now|300|1400"))
        assertEquals(CheckinPlan(CheckinRhythm.FEW,1200,1260),CheckinPlan.read("few|1200|1000"))
        // Off keeps the hours the owner chose.
        assertEquals(CheckinPlan(CheckinRhythm.OFF,600,1140),CheckinPlan.read("off|600|1140"))
        assertEquals(listOf(540 to 1260),now.windows())
        assertEquals(listOf(540 to 780,780 to 1020,1020 to 1260),few.windows())
        assertEquals(emptyList<Pair<Int,Int>>(),CheckinPlan().windows())
        assertEquals("checkin/b1",checkinKey("b1"))
        assertEquals("checkin/next/b1",checkinNextKey("b1"))
        assertEquals("checkin/log/b1",checkinLogKey("b1"))
        assertTrue(isCheckin("checkin-0d6e"))
        assertFalse(isCheckin("errand-1"))
    }

    @Test fun theGapDoublesPerMissUpTo48Hours(){
        assertEquals(listOf(12L,24,48,48,48,48),(0..5).map{checkinGap(CheckinRhythm.NOW_AND_THEN,it)/hour})
        assertEquals(listOf(3L,6,12,24,48,48),(0..5).map{checkinGap(CheckinRhythm.FEW,it)/hour})
        assertEquals(0L,checkinGap(CheckinRhythm.OFF,2))
    }

    // §3 (a): a quiet Friday afternoon, the owner last wrote Wednesday at 8:06 PM, nothing of hers since.
    @Test fun dryRunA(){
        val f=CheckinFacts(at(12,18,15,12),ownerLast=at(12,16,20,6),answered=12)
        val v=checkinVerdict(now,f,zone)
        assertEquals(CheckinReason.GO,v.reason)
        assertEquals("a Friday-afternoon letter of your own, only if one specific thing from your recent letters or from what is "+
            "going on around them is worth a few lines to you now: at most one question, and nothing about how long it has been "+
            "since they wrote",v.topic)
    }

    // §3 (b): A few times a day, the morning after the owner mentioned an exam at ten.
    @Test fun dryRunB(){
        val f=CheckinFacts(at(12,18,9,20),ownerLast=at(12,17,22,36),answered=8)
        val v=checkinVerdict(few,f,zone)
        assertEquals(CheckinReason.GO,v.reason)
        assertEquals("a Friday-morning letter of your own, only if one specific thing from your recent letters or from what is "+
            "going on around them is worth a few lines to you now: at most one question, and nothing about how long it has been "+
            "since they wrote",v.topic)
        // Write first's own plan for 2 PM wins (R7): the morning window passes.
        assertEquals(CheckinReason.PLANNED,checkinVerdict(few,f.copy(planned=true),zone).reason)
    }

    // §3 (c): Saturday 4:40 PM, her Friday 3:12 PM letter unanswered. The gap doubled to 24 h, the topic is lighter.
    @Test fun dryRunC(){
        val f=CheckinFacts(at(12,19,16,40),ownerLast=at(12,16,20,6),herLast=at(12,18,15,12),unanswered=1,misses=1,answered=12)
        val v=checkinVerdict(now,f,zone)
        assertEquals(CheckinReason.GO,v.reason)
        assertEquals("a Saturday-afternoon letter of your own; your last one hasn't been answered, so only something small and "+
            "specific that needs no reply, or nothing. Don't repeat a question or mention the silence",v.topic)
        // Before Friday 3:12 PM + 24 h the window is passed over.
        assertEquals(CheckinReason.GAP,checkinVerdict(now,f.copy(now=at(12,19,15,0)),zone).reason)
        // Her [PASS] makes misses 2: the gap is 48 h, so the next slot is Monday after 4:40 PM at the soonest.
        val s=nextCheckin(now,"b1",f.copy(now=at(12,19,16,41),herLast=at(12,19,16,40),misses=2),zone)!!
        assertTrue(local(s.at).toString(),s.at>=at(12,21,16,40))
        // Three unanswered: nothing is armed ("Waiting for your letter").
        assertNull(nextCheckin(now,"b1",f.copy(unanswered=3),zone))
        assertEquals("Waiting for your letter",checkinVerdict(now,f.copy(unanswered=3),zone).why)
    }

    // Every reason, in order: with the gates from i on all failing, reason i wins.
    @Test fun everyVerdictReasonInOrder(){
        val t=at(12,18,15,12)
        val go=now to CheckinFacts(t,ownerLast=at(12,16,20,6))
        val breaks:List<Pair<CheckinReason,(Pair<CheckinPlan,CheckinFacts>)->Pair<CheckinPlan,CheckinFacts>>> = listOf(
            CheckinReason.BREAKER to {(p,f)->p to f.copy(breaker=false)},
            CheckinReason.OFF to {(p,f)->p.copy(rhythm=CheckinRhythm.OFF) to f},
            CheckinReason.FIRST_OFF to {(p,f)->p to f.copy(writeFirst=false)},
            CheckinReason.NO_KEY to {(p,f)->p to f.copy(key=false)},
            CheckinReason.NOT_OPEN to {(p,f)->p to f.copy(openProfile=false)},
            CheckinReason.ON_SCREEN to {(p,f)->p to f.copy(onScreen=true)},
            CheckinReason.WAITING to {(p,f)->p to f.copy(unanswered=3)},
            CheckinReason.TOO_NEW to {(p,f)->p to f.copy(answered=2)},
            CheckinReason.OWNER_WROTE to {(p,f)->p to f.copy(ownerLast=t-hour)},
            CheckinReason.GAP to {(p,f)->p to f.copy(herLast=t-hour)},
            CheckinReason.CAP to {(p,f)->p to f.copy(firstToday=1)},
            CheckinReason.PLANNED to {(p,f)->p to f.copy(planned=true)},
            CheckinReason.BUSY to {(p,f)->p to f.copy(openToALetter=false)},
            CheckinReason.OUTSIDE to {(p,f)->p.copy(start=16*60) to f},
            CheckinReason.QUIET to {(p,f)->p to f.copy(quiet=true)},
            CheckinReason.BUDGET to {(p,f)->p to f.copy(budget=false)},
        )
        assertEquals(CheckinReason.values().toList(),breaks.map{it.first}+CheckinReason.GO)
        for(i in breaks.indices){
            val (p,f)=breaks.drop(i).fold(go){s,b->b.second(s)}
            val v=checkinVerdict(p,f,zone,locale=Locale.US)
            assertEquals(breaks[i].first,v.reason)
            assertNull(v.topic)
        }
        val v=checkinVerdict(go.first,go.second,zone)
        assertEquals(CheckinOutcome.GO,v.outcome)
        assertNotNull(v.topic)
        // The kinds: STOP arms nothing, PASS lets the window go.
        assertEquals(setOf(CheckinReason.BREAKER,CheckinReason.OFF,CheckinReason.FIRST_OFF,CheckinReason.NO_KEY,
            CheckinReason.WAITING,CheckinReason.TOO_NEW),CheckinReason.values().filter{it.outcome==CheckinOutcome.STOP}.toSet())
        assertEquals("You wrote at 2:12 PM",checkinVerdict(go.first,go.second.copy(ownerLast=t-hour),zone,locale=Locale.US).why)
    }

    @Test fun theIdleThresholdAndTheCapPerRhythm(){
        val t=at(12,18,15,12)
        // Now and then waits 6 h after the owner's letter, A few times a day 3 h.
        assertEquals(CheckinReason.OWNER_WROTE,checkinVerdict(now,CheckinFacts(t,ownerLast=t-5*hour),zone).reason)
        assertEquals(CheckinReason.GO,checkinVerdict(now,CheckinFacts(t,ownerLast=t-6*hour),zone).reason)
        assertEquals(CheckinReason.OWNER_WROTE,checkinVerdict(few,CheckinFacts(t,ownerLast=t-2*hour),zone).reason)
        assertEquals(CheckinReason.GO,checkinVerdict(few,CheckinFacts(t,ownerLast=t-3*hour),zone).reason)
        // The cap counts every letter she wrote first today: one, or three.
        assertEquals(CheckinReason.CAP,checkinVerdict(now,CheckinFacts(t,firstToday=1),zone).reason)
        assertEquals(CheckinReason.GO,checkinVerdict(few,CheckinFacts(t,firstToday=2),zone).reason)
        assertEquals(CheckinReason.CAP,checkinVerdict(few,CheckinFacts(t,firstToday=3),zone).reason)
        // A [PASS] or a drop counts as a miss: the gap after it doubles like a letter's.
        val f=CheckinFacts(t,herLast=t-20*hour,misses=1)
        assertEquals(CheckinReason.GAP,checkinVerdict(now,f,zone).reason)
        // The owner's letter resets the misses: only the base gap is left.
        assertEquals(CheckinReason.GO,checkinVerdict(now,f.copy(misses=0,ownerLast=t-7*hour),zone).reason)
    }

    @Test fun theTopicsNameTheWeekdayAndPartOfDay(){
        assertTrue(checkinTopic(at(12,18,10,7),0,zone).startsWith("a Friday-morning letter of your own, only if"))
        assertTrue(checkinTopic(at(12,19,13,7),0,zone).startsWith("a Saturday-afternoon letter of your own"))
        assertTrue(checkinTopic(at(12,20,18,7),0,zone).startsWith("a Sunday-evening letter of your own"))
        assertEquals("a Monday-evening letter of your own; your last two haven't been answered, so only something they would "+
            "be glad to find later, asking nothing, or nothing at all",checkinTopic(at(12,21,19,3),2,zone))
        // The event path names its reason (§2.3b).
        assertEquals("a Friday-afternoon letter of your own, because the writer played F3 on the board an hour ago without a "+
            "word, only if it's worth a few lines to you now: at most one question, and nothing about how long it has been since "+
            "they wrote",checkinTopic(at(12,18,15,12),0,zone,"the writer played F3 on the board an hour ago without a word."))
        assertTrue(checkinTopic(at(12,19,16,40),1,zone,"a bet is due today").startsWith(
            "a Saturday-afternoon letter of your own, because a bet is due today; your last one hasn't been answered"))
        val v=checkinVerdict(now,CheckinFacts(at(12,18,15,12)),zone,"a bet is due today")
        assertTrue(v.topic!!.contains("because a bet is due today"))
        // She is never asked to "check in".
        for(u in 0..3)for(h in listOf(9,13,18))assertFalse(checkinTopic(at(12,18,h,7),u,zone).contains("check",true))
    }

    // A few times a day: the three windows, one after another, and the same minute on a recompute.
    @Test fun theThreeWindows(){
        val book="b1"
        var f=CheckinFacts(at(12,18,7,0),ownerLast=at(12,17,22,36))
        val starts=mutableListOf<Int>()
        repeat(3){
            val s=nextCheckin(few,book,f,zone)!!
            assertKept(s,few,f)
            starts+=local(s.windowStart).hour
            assertEquals(18,local(s.at).dayOfMonth)
            // The same window gives the same minute while it lies ahead.
            assertEquals(s,nextCheckin(few,book,f.copy(now=f.now+7*minute),zone))
            f=f.copy(now=s.at+minute,herLast=s.at,unanswered=0,misses=0,ownerLast=s.at-3*hour,firstToday=f.firstToday+1)
        }
        assertEquals(listOf(9,13,17),starts)
        // The cap is reached: the next one is tomorrow.
        val s=nextCheckin(few,book,f,zone)!!
        assertEquals(19,local(s.at).dayOfMonth)
    }

    @Test fun theSamplerKeepsTheRules(){
        val books=(1..60).map{"book$it"}
        for(plan in listOf(now,few,CheckinPlan(CheckinRhythm.FEW,600,1140),CheckinPlan(CheckinRhythm.NOW_AND_THEN,780,900))){
            for(b in books)for(h in listOf(6,11,16)){
                val f=CheckinFacts(at(12,18,h,4),ownerLast=at(12,18,h,4)-(b.length+3)*hour,herLast=at(12,17,15,12),misses=b.length%3)
                val s=nextCheckin(plan,b,f,zone)!!
                assertKept(s,plan,f)
                if(plan.rhythm==CheckinRhythm.NOW_AND_THEN)assertFalse(checkinDayOff(b,local(s.at).toLocalDate()))
            }
        }
        assertNull(nextCheckin(CheckinPlan(),"b1",CheckinFacts(at(12,18,8)),zone))
        assertNull(nextCheckin(few,"b1",CheckinFacts(at(12,18,8),answered=2),zone))
    }

    @Test fun neverInQuietHours(){
        val night=quiet(22*60,8*60)
        val noon=quiet(12*60,14*60)
        for(i in 1..80){
            val f=CheckinFacts(at(12,18,7,i%50))
            for(plan in listOf(now,few)){
                val s=nextCheckin(plan,"q$i",f,zone,night)!!
                assertNull(night(s.at))
                val t=nextCheckin(plan,"q$i",f,zone,noon)!!
                assertNull(local(t.at).toString(),noon(t.at))
                assertKept(t,plan,f)
            }
        }
        // Quiet hours over the whole window: that window is passed over.
        val all=quiet(9*60,13*60)
        val s=nextCheckin(few,"b1",CheckinFacts(at(12,18,7)),zone,all)!!
        assertTrue(local(s.at).hour>=13)
    }

    @Test fun theDayOffIsStable(){
        val book="b1"
        val days=(0L..359L).map{LocalDate.of(2026,1,1).plusDays(it)}
        val off=days.count{checkinDayOff(book,it)}
        assertTrue("$off days off in 360",off in 90..150)
        for(d in days.take(30))assertEquals(checkinDayOff(book,d),checkinDayOff(book,d))
        // A restart within the day rolls the same: the slot is the same, and never on a day off.
        val f=CheckinFacts(at(12,18,6))
        val s=nextCheckin(now,book,f,zone)!!
        assertEquals(s,nextCheckin(now,book,f.copy(now=at(12,18,6,40)),zone))
        assertFalse(checkinDayOff(book,local(s.at).toLocalDate()))
    }

    @Test fun theDstDay(){
        // March 14, 2027: clocks spring forward at 2 AM. The hours are still 9 AM to 9 PM by the wall clock.
        for(i in 1..40){
            val f=CheckinFacts(at(3,14,1,0,2027))
            val s=nextCheckin(few,"d$i",f,zone)!!
            assertEquals(LocalDate.of(2027,3,14),local(s.at).toLocalDate())
            assertEquals(9,local(s.windowStart).hour)
            assertEquals(13,local(s.windowEnd).hour)
            assertKept(s,few,f)
        }
    }

    // "Too regular": never within half an hour of the clock time of her last letter, on another day.
    @Test fun neverAtTheSameClockTime(){
        for(i in 1..120){
            val her=at(12,17,15,12)
            val f=CheckinFacts(at(12,18,6),herLast=her)
            val s=nextCheckin(now,"r$i",f,zone)!!
            val m=local(s.at).let{it.hour*60+it.minute}
            assertTrue(local(s.at).toString(),m !in (15*60+12-30)..(15*60+12+30))
        }
    }

    // The owner's hours shape the minute: an evening writer is written to later in the day than a morning one.
    @Test fun theOwnersHoursWeighTheMinute(){
        fun mean(h:Int):Double{
            val letters=(1..17).map{at(12,it,h,20)}
            return (1..200).map{
                val s=nextCheckin(now,"w$it",CheckinFacts(at(12,18,6),ownerLast=letters.last(),ownerLetters=letters),zone)!!
                local(s.at).let{t->t.hour+t.minute/60.0}
            }.average()
        }
        val morning=mean(9)
        val evening=mean(19)
        assertTrue("morning $morning, evening $evening",evening-morning>=2.0)
        // The floor keeps every hour possible: even for a morning writer some letters come after 3 PM.
        val letters=(1..17).map{at(12,it,9,20)}
        val late=(1..200).count{
            nextCheckin(now,"w$it",CheckinFacts(at(12,18,6),ownerLast=letters.last(),ownerLetters=letters),zone)!!.at.let{t->local(t).hour>=15}
        }
        assertTrue("$late after 3 PM",late>=10)
        // The hours: scaled to the busiest, floored at a fifth.
        val w=checkinHours(letters,at(12,18,6),zone)
        assertEquals(1.0,w[9],1e-9)
        assertEquals(0.2,w[3],1e-9)
        assertTrue(checkinHours(emptyList(),at(12,18,6),zone).all{it==1.0})
        // The gaps: a daily writer's log-gaps centre on a day.
        val g=checkinGaps(letters,at(12,18,6))
        assertEquals(Math.log(24.0*60),g.mu,1e-6)
        assertTrue(g.hazard(24.0*60)>g.hazard(6.0*60))
        assertEquals(CheckinGaps(),checkinGaps(letters.take(3),at(12,18,6)))
        assertEquals(1.0,checkinErfc(0.0),1e-7)
        assertEquals(0.157299207,checkinErfc(1.0),1e-6)
        assertEquals(1.842700793,checkinErfc(-1.0),1e-6)
    }

    // A living correspondence over four weeks: she writes, the owner answers two hours later. No two of her letters
    // come within the gap or the idle threshold, no day passes its cap, and the timing isn't a clock.
    @Test fun noTwoWithinTheGapAndNotAClock(){
        for(plan in listOf(now,few)){
            var f=CheckinFacts(at(12,1,7),ownerLast=at(11,30,20,10))
            val slots=mutableListOf<Long>()
            while(f.now<at(12,29,0)){
                val s=nextCheckin(plan,"sim",f,zone)!!
                assertKept(s,plan,f)
                slots+=s.at
                val owner=s.at+2*hour
                val sameDay=slots.count{local(it).toLocalDate()==local(owner+minute).toLocalDate()}
                f=f.copy(now=owner+minute,herLast=s.at,ownerLast=owner,firstToday=sameDay)
            }
            val gaps=slots.zipWithNext{a,b->b-a}
            val floor=maxOf(plan.rhythm.base,2*hour+plan.rhythm.idle)
            assertTrue(gaps.all{it>=floor})
            assertTrue(slots.groupBy{local(it).toLocalDate()}.values.all{it.size<=plan.rhythm.cap})
            assertTrue(slots.none{checkinRound(it,zone)})
            val mean=gaps.average()
            val cv=sqrt(gaps.sumOf{(it-mean)*(it-mean)}/(gaps.size-1))/mean
            // Measured at 0.65 (Now and then) and 0.49 (A few times a day: three fixed windows bound it).
            assertTrue("${plan.rhythm} cv $cv",cv>=if(plan.rhythm==CheckinRhythm.FEW)0.4 else 0.55)
            // Not a 3:00 PM ritual: the clock times spread over the hours.
            assertTrue(slots.map{local(it).hour}.toSet().size>=6)
        }
    }

    // The event path may pull a window's slot EARLIER, never later, and never adds one.
    @Test fun anEventOnlyPullsEarlier(){
        val f=CheckinFacts(at(12,18,7),ownerLast=at(12,17,22,36))
        var pulled=0
        for(i in 1..120){
            val book="e$i"
            val s=nextCheckin(few,book,f,zone)!!
            for(e in listOf(at(12,18,7,30),at(12,18,9,3),at(12,18,11,0),at(12,18,14,0),at(12,17,20,0))){
                val t=nextCheckin(few,book,f,zone,event=CheckinEvent(e,"the writer played F3 without a word"))!!
                assertTrue(t.at<=s.at)
                assertEquals(s.windowStart,t.windowStart)
                assertKept(t,few,f)
                if(t.at<s.at){
                    pulled++
                    assertEquals("the writer played F3 without a word",t.event)
                    assertTrue(t.at>=e+20*minute)
                } else assertNull(t.event)
            }
        }
        assertTrue("$pulled pulled",pulled>=60)
        // No slot without the event: none with it.
        val stopped=f.copy(unanswered=3)
        assertNull(nextCheckin(few,"e1",stopped,zone,event=CheckinEvent(at(12,18,9),"a bet is due today")))
        // Today is spent: an event today adds nothing, tomorrow's slot stands.
        val spent=f.copy(firstToday=3)
        assertEquals(nextCheckin(few,"e1",spent,zone),nextCheckin(few,"e1",spent,zone,event=CheckinEvent(at(12,18,9),"a bet")))
    }

    @Test fun theLogKeepsTheLastTwelve(){
        var log:String?=null
        for(i in 1..15)log=checkinLogged(log,CheckinEntry(i.toLong(),"Passed: you wrote at 10:4$i AM",if(i%2==0)"event" else "window",i*10L))
        val e=checkinLog(log)
        assertEquals(12,e.size)
        assertEquals((4L..15L).toList(),e.map{it.at})
        assertEquals(CheckinEntry(15,"Passed: you wrote at 10:415 AM","window",150),e.last())
        assertEquals("event",e[0].path)
        // A bar or a line break in the words stays one entry.
        val one=checkinLog(checkinLogged(null,CheckinEntry(1,"a|b\nc")))
        assertEquals(listOf(CheckinEntry(1,"a/b c")),one)
        assertEquals(emptyList<CheckinEntry>(),checkinLog(null))
    }
}
