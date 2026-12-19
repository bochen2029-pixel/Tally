package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

// The wiring's pure parts (CheckinWork.kt, CheckinPage.kt): the facts read from the tape and the logs, the armed minute
// as stored, the log's words and Lately. Zone America/Chicago; December 18, 2026 is a Friday.
class CheckinWorkTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(d:Int,h:Int,min:Int=0,s:Int=0)=ZonedDateTime.of(2026,12,d,h,min,s,0,zone).toInstant().toEpochMilli()
    private val prompt="prompt"
    private val three=listOf(Exchange("e1","One.","A.",posted=at(14,21,4)),Exchange("e2","Two.","B.",posted=at(15,20,0)),
        Exchange("e3","Three.","C.",posted=at(16,20,6)))
    private val asks=listOf(at(14,21,3),at(15,19,59),at(16,20,5))
    private fun book(vararg more:Exchange,versions:List<String> = listOf(prompt))=LetterBook("b",prompt,three+more.toList(),0,versions)
    private fun hers(id:String,t:Long)=Exchange(id,"",answer="A letter of hers.",outgoing=true,posted=t)

    // A check-in handed over is a plan of hers due at its minute; its state is how it ended.
    private fun handed(id:String,t:Long,state:String)=Plan(id,"b","a letter of your own",t,"wake",state=state,origin="model")

    @Test fun factsFromTheTapeAndTheAgenda(){
        // Nothing yet: three answered exchanges, no letter of hers.
        val quiet=checkinFacts(at(18,15,0),book(),asks,emptyList(),zone)
        assertEquals(at(16,20,5),quiet.ownerLast)
        assertNull(quiet.herLast)
        assertEquals(0,quiet.unanswered)
        assertEquals(0,quiet.misses)
        assertEquals(3,quiet.answered)
        assertEquals(0,quiet.firstToday)
        // Friday 3:12 PM: her check-in was written and isn't answered. One unanswered letter is one miss.
        val friday=hers("checkin-a",at(18,15,12,40))
        val a=handed("checkin-a",at(18,15,12),"written")
        val written=checkinFacts(at(18,17,0),book(friday),asks,listOf(a),zone)
        assertEquals(1,written.unanswered)
        assertEquals(1,written.misses)
        assertEquals(friday.posted,written.herLast)
        assertEquals(1,written.firstToday)
        // Saturday 4:40 PM: her [PASS]. Still one letter unanswered, two misses, and the [PASS] is her last.
        fun b(state:String)=handed("checkin-b",at(19,16,40),state)
        val passed=checkinFacts(at(19,17,0),book(friday),asks,listOf(a,b("quiet")),zone)
        assertEquals(1,passed.unanswered)
        assertEquals(2,passed.misses)
        assertEquals(at(19,16,40),passed.herLast)
        assertEquals("a [PASS] is no letter",0,passed.firstToday)
        // A letter held back counts as a miss too, and one being written counts against today's cap.
        assertEquals(2,checkinFacts(at(19,17,0),book(friday),asks,listOf(a,b("held")),zone).misses)
        val open=checkinFacts(at(19,17,0),book(friday),asks,listOf(a,b("open")),zone)
        assertEquals(2,open.misses)
        assertEquals(1,open.firstToday)
        // A failed or superseded one wrote nothing she chose: no miss, and not her last.
        for(state in listOf("failed","superseded","expired")){
            val f=checkinFacts(at(19,17,0),book(friday),asks,listOf(a,b(state)),zone)
            assertEquals(state,1,f.misses)
            assertEquals(state,friday.posted,f.herLast)
        }
        // The owner wrote on Sunday and she answered: the misses reset; her last letter still sets the gap.
        val sunday=Exchange("e4","Back from the exam.","Glad.",posted=at(20,10,1))
        val reset=checkinFacts(at(20,12,0),book(friday,sunday),asks+at(20,10,0),listOf(a,b("quiet")),zone)
        assertEquals(0,reset.unanswered)
        assertEquals(0,reset.misses)
        assertEquals(at(19,16,40),reset.herLast)
        assertEquals(at(20,10,0),reset.ownerLast)
        assertEquals(4,reset.answered)
        // Every check-in counts, however long ago, not only the last twelve decisions.
        val many=(1..20).map{handed("checkin-$it",at(17,9,0)+it*60_000L,"quiet")}
        assertEquals(20,checkinFacts(at(18,9,0),book(),emptyList(),many,zone).misses)
    }

    @Test fun onlyHerFirstLettersCountTowardsTheCap(){
        // A letter that was asked for (no plan of hers) is unanswered but wasn't written first; a Write first letter was.
        val askedFor=hers("errand-1",at(18,10,0))
        val first=hers("p1",at(18,11,0))
        val plan=Plan("p1","b","the winter question",at(18,11,0),"wake",state="written",origin="model")
        val f=checkinFacts(at(18,15,0),book(askedFor,first),asks,listOf(plan),zone)
        assertEquals(2,f.unanswered)
        assertEquals(1,f.firstToday)
        // Yesterday's doesn't count today.
        assertEquals(0,checkinFacts(at(19,15,0),book(askedFor,first),asks,listOf(plan),zone).firstToday)
    }

    @Test fun answeredExchangesCountUnderTheCurrentPrompt(){
        val f=checkinFacts(at(18,15,0),book(versions=listOf("old",prompt)),asks,emptyList(),zone)
        assertEquals("the letters were written under the first prompt",0,f.answered)
        // A letter still waiting for its reply isn't an exchange.
        assertEquals(3,checkinFacts(at(18,15,0),book(Exchange("e4","Pending.")),asks,emptyList(),zone).answered)
    }

    @Test fun theArmedMinuteAsStored(){
        val s=CheckinSlot(at(18,15,12),at(18,13,0),at(18,17,0),"the writer played F3 | an hour ago")
        assertEquals(s.copy(event="the writer played F3 / an hour ago"),checkinSlot(checkinPacked(s)))
        val plain=CheckinSlot(at(18,15,12),at(18,13,0),at(18,17,0))
        assertEquals(plain,checkinSlot(checkinPacked(plain)))
        assertNull(checkinSlot(""))
        assertNull(checkinSlot(null))
        assertNull(checkinSlot("soon"))
    }

    @Test fun whatTheLogSays(){
        val go=CheckinVerdict(CheckinReason.GO,"Asked to write","a topic")
        assertEquals("checkin-1",checkinWhat(go,"checkin-1"))
        assertEquals("Write first couldn’t take it",checkinWhat(go,null))
        assertEquals("Passed: you wrote at 10:40 AM",checkinWhat(CheckinVerdict(CheckinReason.OWNER_WROTE,"You wrote at 10:40 AM"),null))
        assertEquals("Waiting for your letter",checkinWhat(CheckinVerdict(CheckinReason.WAITING,"Waiting for your letter"),null))
    }

    @Test fun latelyReadsEachLetterThroughItsOutcome(){
        val log=listOf(CheckinEntry(at(18,11,5),"Passed: you wrote at 10:40 AM"),CheckinEntry(at(18,15,12),"checkin-a"),
            CheckinEntry(at(19,16,40),"checkin-b"),CheckinEntry(at(20,14,15),"checkin-c"),CheckinEntry(at(20,18,2),"checkin-d"))
        val outcomes=mapOf("checkin-a" to "written","checkin-b" to "quiet","checkin-c" to "held","checkin-d" to "open")
        val drops=checkinDropsRead("""[{"at":1,"plan":"checkin-c","reason":"it read like a form letter","text":"Just checking in!"}]""")
        val lines=checkinLately(log,outcomes,drops,zone,Locale.US)
        assertEquals(listOf("Sun 6:02 PM · Asked to write","Sun 2:15 PM · Not sent: it read like a form letter",
            "Sat 4:40 PM · Tally chose not to write","Fri 3:12 PM · Written","Fri 11:05 AM · Passed: you wrote at 10:40 AM"),
            lines.map{it.label})
        assertEquals("Just checking in!",lines[1].text)
        assertTrue(lines.filterIndexed{i,_->i!=1}.all{it.text==null})
        // Six at most, newest first.
        val many=(1..9).map{CheckinEntry(at(18,9,it),"Passed: Tally was open")}
        assertEquals(6,checkinLately(many,emptyMap(),emptyMap(),zone,Locale.US).size)
        assertEquals("Fri 9:09 AM · Passed: Tally was open",checkinLately(many,emptyMap(),emptyMap(),zone,Locale.US).first().label)
        assertEquals(emptyMap<String,Pair<String,String>>(),checkinDropsRead("not json"))
    }

    @Test fun nextNamesTheWindowNotTheMinute(){
        val plan=CheckinPlan(CheckinRhythm.FEW)
        val f=CheckinFacts(now=at(18,10,0))
        fun slot(d:Int,h:Int)=CheckinSlot(at(d,h,7),at(d,h,0),at(d,h+1,0))
        assertEquals("Off",checkinNext(slot(18,15),f,CheckinPlan(),zone))
        assertEquals("Waiting for your letter.",checkinNext(null,f.copy(unanswered=3),plan,zone))
        assertEquals("After a few more letters between you.",checkinNext(null,f.copy(answered=2),plan,zone))
        assertEquals("Sometime this afternoon, if nothing else is going on.",checkinNext(slot(18,15),f,plan,zone))
        assertEquals("Sometime this evening, if nothing else is going on.",checkinNext(slot(18,19),f,plan,zone))
        assertEquals("Sometime tomorrow morning, if nothing else is going on.",checkinNext(slot(19,9),f,plan,zone))
        assertEquals("Sometime Monday afternoon, if nothing else is going on.",checkinNext(slot(21,13),f,plan,zone))
        assertEquals("Nothing planned yet.",checkinNext(null,f,plan,zone))
    }

    @Test fun theSettingsRow(){
        assertEquals("Off",checkinRow(CheckinPlan(),Locale.US))
        assertEquals("Now and then · 9 AM to 9 PM",checkinRow(CheckinPlan(CheckinRhythm.NOW_AND_THEN),Locale.US))
        assertEquals("A few times a day · 10:30 AM to 8 PM",checkinRow(CheckinPlan(CheckinRhythm.FEW,630,1200),Locale.US))
    }
}
