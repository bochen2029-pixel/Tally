package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class DatelineTests {
    private val zone=ZoneId.of("America/Chicago")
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
        val photo=frame("prompt",history,"",jpeg="abc")
        assertEquals("",photo.dated(book,true,at(2027,1,5,21,4)).dateline)
        // Other wires carry the same text.
        for(r in listOf(ModelRoute(ModelHost.CLAUDE),ModelRoute(ModelHost.OPENAI),ModelRoute(ModelHost.GEMINI)))
            assertTrue(r.host.name,f.envelope(r).contains("[Tuesday, January 5, 2027"))
    }

    @Test fun settingsKeepOlderFormats(){
        val now=ReplySettings(LengthMode.AUTO,dateline=true)
        assertEquals(now,ReplySettings.read(now.packed))
        assertEquals(12,now.packed.split('|').size)
        val older=ReplySettings(LengthMode.AUTO,removeEmDashes=true).packed.split('|').take(10).joinToString("|")
        assertEquals(ReplySettings(LengthMode.AUTO,removeEmDashes=true),ReplySettings.read(older))
        assertFalse(ReplySettings.read(older).dateline)
    }
}
