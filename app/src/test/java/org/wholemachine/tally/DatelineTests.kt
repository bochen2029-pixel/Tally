package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class DatelineTests {
    private val zone=ZoneId.of("America/Chicago")
    // Some letters below were written by an errand (their ids start errand-). The date line names them so while this
    // build has errands, which mark them (Features.mark); in a build without them (the removal drill) nothing marks them,
    // so they read as letters she wrote first.
    private val unmarked=Features.all.none{it.id=="errands"}
    private fun lookedInto(day:String)=if(unmarked)"letter of $day, which you wrote first" else "errand letter of $day"
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()

    @Test fun onlyAfterAPauseOrANewDay(){
        val now=at(2027,1,5,21,4)
        assertNull(datelineFor(at(2027,1,5,20,30),now,zone))
        assertNull(datelineFor(at(2027,1,5,19,5),now,zone))
        assertEquals("[Tuesday, January 5, 2027, 9:04 PM · your last reply was 2 hours ago]",datelineFor(at(2027,1,5,19,0),now,zone))
        // Just past midnight is a new day even after a short gap.
        assertEquals("[Wednesday, January 6, 2027, 12:10 AM · your last reply was yesterday]",
            datelineFor(at(2027,1,5,23,50),at(2027,1,6,0,10),zone))
        assertEquals("[Tuesday, January 5, 2027, 9:04 PM · your last reply was 2 weeks ago, on Wednesday, December 16]",
            datelineFor(at(2026,12,16,9,3),now,zone))
        assertEquals("[Tuesday, January 5, 2027, 9:04 PM]",datelineFor(null,now,zone))
    }

    @Test fun readableGaps(){
        val now=ZonedDateTime.of(2027,6,1,12,0,0,0,zone)
        assertEquals("within the hour",since(now.minusMinutes(20),now))
        assertEquals("an hour ago",since(now.minusMinutes(100),now))
        assertEquals("3 hours ago",since(now.minusHours(3),now))
        assertEquals("yesterday",since(now.minusDays(1),now))
        assertEquals("6 days ago",since(now.minusDays(6),now))
        assertEquals("3 weeks ago",since(now.minusDays(23),now))
        assertEquals("2 months ago",since(now.minusDays(75),now))
        assertEquals("over a year ago",since(now.minusDays(400),now))
        assertEquals("3 years ago",since(now.minusYears(3),now))
    }

    @Test fun onTheWireOnly(){
        val history=listOf(Exchange("a","Hello.","Hi.",posted=at(2026,12,16,9,3)))
        val book=LetterBook("b","prompt",history,0,listOf("prompt"))
        val base=frame("prompt",history,"Still there?")
        val f=base.dated(book,true,at(2027,1,5,21,4))
        val last=f.messages().last().jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(last.startsWith("[Tuesday, January 5, 2027"))
        assertTrue(last.endsWith("\n\nStill there?"))
        // Nothing else moves: the saved words, the cue path and review see the undated text.
        assertEquals("Still there?",f.fresh)
        val cued=f.withCue(Pace.SHORT.cue)
        assertTrue(cued.messages().last().jsonObject.getValue("content").jsonPrimitive.content.contains("]\n\nLet's talk in short replies.\n\nStill there?"))
        assertSame(base,base.dated(book,false,at(2027,1,5,21,4)))
        assertSame(base.copy(jsonOnly=true).let{it.dated(book,true)==it},true)
        // A photo letter is dated too: the date line goes into the image turn's words (WireTests, every wire).
        val photo=frame("prompt",history,"",jpeg="abc").dated(book,true,at(2027,1,5,21,4),zone)
        assertEquals("[Tuesday, January 5, 2027, 9:04 PM · your last reply was 2 weeks ago, on Wednesday, December 16]",photo.dateline)
        val picture=photo.messages().last().jsonObject.getValue("content").jsonArray
        assertEquals(photo.dateline,picture.first().jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals("image_url",picture.last().jsonObject.getValue("type").jsonPrimitive.content)
        // Other wires carry the same text.
        for(r in listOf(ModelRoute(ModelHost.CLAUDE),ModelRoute(ModelHost.OPENAI),ModelRoute(ModelHost.GEMINI)))
            assertTrue(r.host.name,f.envelope(r).contains("[Tuesday, January 5, 2027"))
    }

    // A week of letters (design-015, lane time): an exchange from March, a Write first letter, an errand letter and a letter
    // by post. Zone America/Chicago; December 18, 2026 is a Friday.
    private fun week()=listOf(
        Exchange("m1","The heron stood on the frozen lake by the boathouse.","I can see it, one leg up, as if the ice were a stage.",posted=at(2026,3,3,19,41)),
        Exchange("d1","Back from the market with oranges.","Oranges in December feel like a small rebellion.",posted=at(2026,12,14,20,0)),
        Exchange("w1","The first snow came tonight.","Then the lake will be quiet tomorrow.",posted=at(2026,12,15,21,12)),
        Exchange("w2","Should I walk out to see it?","Go at first light, when the snow is untouched.",posted=at(2026,12,15,21,40)),
        Exchange("plan-1","",answer="Did you go out at first light?",outgoing=true,posted=at(2026,12,17,9,4)),
        Exchange("w3","I did, and the snow squeaked.","That squeak is the coldest sound I know.",posted=at(2026,12,17,9,30)),
        Exchange("errand-ferry","",answer="The ferry runs at 7 and 9 tomorrow. [1]",outgoing=true,posted=at(2026,12,18,18,0)),
        // By post: written at 10:47 PM, answered at 8 in the morning.
        Exchange("w4","A long letter about the winter crossing.","Take the 9. The early boat is all wind.",posted=at(2026,12,19,8,0),
            pause=Pause(Move.LATER,Basis.LETTER,at(2026,12,18,22,47),at(2026,12,19,8,0),state=PauseState.CLAIMED)),
        Exchange("plan-2","",answer="How was the crossing?",outgoing=true,posted=at(2026,12,20,9,0)))
    private fun book(letters:List<Exchange>,memory:MemoryProfile=MemoryProfile())=
        LetterBook("b","My original voice.",letters,0,listOf("My original voice."),memory=memory)
    private fun Frame.turns()=messages().map{it.jsonObject.getValue("role").jsonPrimitive.content to it.jsonObject.getValue("content").jsonPrimitive.content}

    // Five days after the last letter, long memory brings back the March exchange: without the note, the request shows
    // which letters are old and which she wrote by herself.
    @Test fun aWeekOfLettersKeepsItsDates(){
        val now="Is the heron back at the boathouse?"
        val b=book(week()+Exchange("now",now),MemoryProfile(enabled=true,recent=4))
        val f=conversation(b,now,true).dated(b,true,at(2026,12,24,21,12),zone)
        assertEquals(listOf(Recall("m1",RecallReason.SHARED)),f.recalled)
        assertEquals(listOf(
            "system" to "My original voice.",
            "user" to "[From Tuesday, March 3, 2026 · brought back from earlier letters]\n\nThe heron stood on the frozen lake by the boathouse.",
            "assistant" to "I can see it, one leg up, as if the ice were a stage.",
            "user" to "[Tuesday, December 15, 2026, 9:12 PM]\n\nThe first snow came tonight.",
            "assistant" to "Then the lake will be quiet tomorrow.",
            "user" to "Should I walk out to see it?",
            "assistant" to "Go at first light, when the snow is untouched.\n\nDid you go out at first light?",
            "user" to "[Thursday, December 17, 2026, 9:30 AM · after your letter of Thursday 9:04 AM, which you wrote first]\n\nI did, and the snow squeaked.",
            "assistant" to "That squeak is the coldest sound I know.\n\nThe ferry runs at 7 and 9 tomorrow. [1]",
            "user" to "[Friday, December 18, 2026, 10:47 PM · after your ${lookedInto("Friday 6:00 PM")}]\n\nA long letter about the winter crossing.",
            "assistant" to "Take the 9. The early boat is all wind.\n\nHow was the crossing?",
            "user" to "[Thursday, December 24, 2026, 9:12 PM · after your letter of Sunday 9:00 AM, which you wrote first]\n\n$now",
        ),f.turns())
        // On the wire only: the letters themselves (review, recall, the tape) keep their words.
        assertEquals(listOf("m1","w1","w2","plan-1","w3","errand-ferry","w4","plan-2"),f.pairs.map{it.id})
        assertTrue(f.pairs.none{it.user.startsWith("[")})
        // A marker of Tally's world follows the letter's words, after its stamp.
        val marked=f.copy(world=WorldView("",markers=mapOf("w3" to "(Board shown at move 12)"))).lowered()
        assertEquals("[Thursday, December 17, 2026, 9:30 AM · after your letter of Thursday 9:04 AM, which you wrote first]\n\n"+
            "I did, and the snow squeaked.\n\n(Board shown at move 12)",marked.wireText(marked.pairs.first{it.id=="w3"}))
    }

    @Test fun twoRequestsADayApartStampTheirLettersAlike(){
        val one=book(week()+Exchange("now1","Is the heron back?"))
        val first=conversation(one,"Is the heron back?",true).dated(one,true,at(2026,12,22,21,12),zone)
        val two=book(week()+Exchange("now1","Is the heron back?","Not yet. The ice is thin.",posted=at(2026,12,22,21,12))+
            Exchange("now2","And today?"))
        val second=conversation(two,"And today?",true).dated(two,true,at(2026,12,23,21,30),zone)
        assertEquals("[Tuesday, March 3, 2026, 7:41 PM]",first.stamps["m1"])
        assertEquals("[Monday, December 14, 2026, 8:00 PM]",first.stamps["d1"])
        for(e in first.pairs)assertEquals(e.id,first.stamps[e.id],second.stamps[e.id])
        // Everything before the letter is the start of the next request, word for word: a cached prefix holds.
        val a=first.messages()
        val c=second.messages()
        assertEquals(a.take(a.size-1),c.take(a.size-1))
        assertEquals("[Tuesday, December 22, 2026, 9:12 PM · after your letter of Sunday 9:00 AM, which you wrote first]",first.dateline)
        assertEquals(first.dateline,second.stamps["now1"])
        assertEquals("[Wednesday, December 23, 2026, 9:30 PM · your last reply was yesterday]",second.dateline)
    }

    @Test fun herOwnLettersAreNamedByWhatWroteThem(){
        val letters=listOf(
            Exchange("a","Happy almost new year.","And to you, with the lamps lit.",posted=at(2026,12,30,20,0)),
            Exchange("lookback-2026","",answer="What a year of letters it was.",outgoing=true,posted=at(2026,12,31,9,0)),
            Exchange("plan-3","",answer="Did the frost hold?",outgoing=true,posted=at(2027,1,2,9,0)),
            Exchange("b","Thank you for the year.","It was yours as much as mine.",posted=at(2027,1,12,10,0)),
            Exchange("c","And the frost held.","Then the pond is safe to cross.",posted=at(2027,1,12,10,30)),
            Exchange("errand-pond","",answer="The pond ice is 14 cm thick. [1]",outgoing=true,posted=at(2027,1,12,11,0)))
        val b=book(letters+Exchange("now","Thank you for checking."))
        val f=conversation(b,"Thank you for checking.",true).dated(b,true,at(2027,1,12,11,20),zone)
        // A week or more before, the date; another year, the year too. Two in a row, both named.
        assertEquals(mapOf(
            "a" to "[Wednesday, December 30, 2026, 8:00 PM]",
            "b" to "[Tuesday, January 12, 2027, 10:00 AM · after your letter of Thursday, December 31, 2026, 9:00 AM looking back at "+
                "the year, and your letter of Saturday, January 2, 9:00 AM, which you wrote first]"),f.stamps)
        // Twenty minutes after her errand letter there is no gap, and the date line still names it.
        assertEquals("[Tuesday, January 12, 2027, 11:20 AM · after your ${lookedInto("Tuesday 11:00 AM")}]",f.dateline)
        assertNull(datelineFor(at(2027,1,12,11,0),at(2027,1,12,11,20),zone))
    }

    @Test fun writeFirstCarriesStampsAndDatesOffChangeNothing(){
        val b=book(week())
        // Write first's request (Wakes.kt): its earlier letters keep their dates, and its cue says when it is written.
        val w=conversation(b,"This is a private scheduled check.",false,budget=24_000).stamped(true,zone)
        assertEquals("",w.dateline)
        assertEquals("[Thursday, December 17, 2026, 9:30 AM · after your letter of Thursday 9:04 AM, which you wrote first]",w.stamps["w3"])
        assertEquals("[Friday, December 18, 2026, 10:47 PM · after your ${lookedInto("Friday 6:00 PM")}]",w.stamps["w4"])
        // Dates on letters off, by the breaker or the profile's switch: the request is 0.14.1's.
        val plain=conversation(b,"Still there?",false)
        assertSame(plain,plain.stamped(false))
        assertSame(plain,plain.dated(b,false,at(2026,12,24,21,12),zone))
        assertTrue(plain.stamps.isEmpty())
        assertTrue(plain.messages().drop(1).none{it.jsonObject.getValue("content").jsonPrimitive.content.startsWith("[")})
        // Decisions are never dated.
        val decision=plain.copy(jsonOnly=true)
        assertSame(decision,decision.dated(b,true,at(2026,12,24,21,12),zone))
    }

    // Stamps count toward PAST_BYTES: in a full window the oldest exchanges give way to them.
    @Test fun stampsCountTowardThePastBytes(){
        val start=at(2026,10,1,8,0)
        val history=(0 until 130).map{i->Exchange("e$i","Letter $i. "+"x".repeat(990),"Reply $i. "+"y".repeat(990),posted=start+i*3*3_600_000L)}
        val b=book(history)
        val base=frame(b.prompt,history,"Still there?")
        assertTrue(base.omitted>0)
        val f=base.dated(b,true,start+400*3_600_000L,zone)
        assertTrue(f.pairs.size<base.pairs.size)
        assertTrue(f.pairs.sumOf{it.sizeInContext()}+f.stamps.values.sumOf{it.toByteArray().size+2}<=PAST_BYTES)
        assertEquals(base.omitted+base.pairs.size-f.pairs.size,f.omitted)
        assertEquals(base.pairs.last(),f.pairs.last())
        // Three hours apart, every letter carries its date, the first one left too.
        assertEquals(f.pairs.map{it.id}.toSet(),f.stamps.keys)
        assertSame(base,base.dated(b,false,start+400*3_600_000L,zone))
    }

    @Test fun settingsKeepOlderFormats(){
        val now=ReplySettings(LengthMode.AUTO,dateline=true)
        assertEquals(now,ReplySettings.read(now.packed))
        assertEquals(12,now.packed.split('|').size)
        val older=ReplySettings(LengthMode.AUTO,removeEmDashes=true).packed.split('|').take(10).joinToString("|")
        assertEquals(ReplySettings(LengthMode.AUTO,removeEmDashes=true),ReplySettings.read(older))
        assertFalse(ReplySettings.read(older).dateline)
    }

    // The second reader's Restore brings back an old letter after the request was dated: it says when it's from, as a
    // recalled letter does, and with Dates on letters off nothing differs.
    @Test fun restoredLetterKeepsItsDate(){
        val origin=Exchange("past","When I was little, my father would give me one screw to hold.","He wanted you nearby.",
            posted=at(2026,3,3,20,15),offset="-06:00")
        val tail=(1..4).map{Exchange("t$it","A card for the station $it","Saved.",posted=at(2026,12,13+it,21,0),offset="-06:00")}
        val book=LetterBook("a","My original voice",listOf(origin)+tail,0,listOf("My original voice"),memory=MemoryProfile(true,4),
            replies=ReplySettings(LengthMode.AUTO,ReviewMode.FIRST,weak=true,dateline=true))
        val current="I found the old toolbox today. There's an envelope of little screws from when I was eight."
        val style=StyleDecision(Pace.FREE,"")
        val dated=conversation(book,current,true).dated(book,true,at(2026,12,18,7,0),zone)
        val input=reviewInput(book,dated,style,true)
        assertEquals(origin,input.clue)
        val revised=input.repaired(Repair.RESTORE)!!
        assertEquals(origin,revised.pairs.first())
        assertEquals("[From Tuesday, March 3, 2026 · brought back from earlier letters]",revised.stamps["past"])
        val first=revised.messages()[1].jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(first.startsWith("[From Tuesday, March 3, 2026 · brought back from earlier letters]\n\nWhen I was little"))
        assertEquals(dated.stamps["t1"],revised.stamps["t1"])
        assertEquals(dated.dateline,revised.dateline)
        val plain=reviewInput(book,conversation(book,current,true),style,true).repaired(Repair.RESTORE)!!
        assertEquals(origin,plain.pairs.first())
        assertTrue(plain.stamps.isEmpty())
    }
}
