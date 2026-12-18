package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class VolumeTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(d:Int,h:Int,m:Int=0)=ZonedDateTime.of(2026,12,d,h,m,0,0,zone).toInstant().toEpochMilli()
    private val book=LetterBook("b","prompt",listOf(
        Exchange("1","First letter.","First *reply* — here.",posted=at(14,21,4),offset="-06:00"),
        Exchange("2","Second.\r\n\r\n\r\nWith a gap.","Second reply.",posted=at(14,22,0),offset="-06:00"),
        Exchange("3","The hidden orchard.","Kept between us.",posted=at(15,9,30),offset="-06:00"),
        Exchange("4","A set-aside comet.",abandoned=true),
        Exchange("5","Still waiting."),
        Exchange("6","",answer="A letter out of the blue.",outgoing=true,posted=at(16,10,0),offset="-06:00"),
        Exchange("7","The dock.","Lovely light.",photo="abc",posted=at(16,11,0),offset="-06:00"),
    ),0,listOf("prompt"),name="Juniper",memory=MemoryProfile(marks=mapOf("3" to Marking.EXCLUDE)),
        replies=ReplySettings(removeEmDashes=true))
    private val now=at(17,12)

    @Test fun completedLettersOnlyAndExclusionsByChoice(){
        fun ids(o:VolumeOptions)=book.volumeLetters(o,now,zone).map{it.id}
        assertEquals(listOf("1","2","6","7"),ids(VolumeOptions()))
        assertEquals(listOf("1","2","3","6","7"),ids(VolumeOptions(excluded=true)))
        assertEquals(listOf("6","7"),ids(VolumeOptions(VolumeRange.SINCE,LocalDate.of(2026,12,16).toEpochDay())))
        assertEquals(listOf("1","2","6","7"),ids(VolumeOptions(VolumeRange.YEAR)))
        assertEquals(listOf("1","2","6","7"),ids(VolumeOptions(VolumeRange.RECENT)))
        assertTrue(book.volumeLetters(VolumeOptions(VolumeRange.RECENT),at(17,12)+40L*86_400_000L,zone).isEmpty())
        val chosen=book.volumeLetters(VolumeOptions(),now,zone)
        assertEquals(7,volumeCount(chosen))
        assertEquals("December 14–16, 2026",volumeSpan(chosen,zone))
        assertEquals("1 letter",volumeLettersLabel(1))
        assertEquals("9:04 PM",chosen[0].volumeTime(zone)!!.format(volumeClock))
    }

    @Test fun markdownKeepsTheDaysAndTheReadingPreference(){
        val md=StringBuilder().also{writeVolumeMarkdown(book,VolumeOptions(),"0.11.0",now,it,zone)}.toString()
        assertTrue(md.startsWith("# Juniper\n\n*A correspondence*\n\nDecember 14–16, 2026 · 7 letters\n"))
        assertTrue(md.contains("\n## Monday, December 14, 2026\n"))
        assertTrue(md.contains("\n## Wednesday, December 16, 2026\n"))
        assertFalse(md.contains("Tuesday, December 15"))
        assertTrue(md.contains("> First letter.\n\n**Juniper** · 9:04 PM\n\nFirst reply, here.\n"))
        assertTrue(md.contains("> Second.\n>\n> With a gap.\n"))
        assertTrue(md.contains("**Juniper** · 10:00 AM · Revisited\n\nA letter out of the blue."))
        assertTrue(md.contains("> (Photo)\n>\n> The dock.\n"))
        assertFalse(md.contains("orchard"))
        assertFalse(md.contains("comet"))
        assertFalse(md.contains("Still waiting"))
        assertTrue(md.endsWith("*Made on this phone with Tally 0.11.0 on December 17, 2026. 7 letters.*\n"))
        val all=StringBuilder().also{writeVolumeMarkdown(book,VolumeOptions(excluded=true),"0.11.0",now,it,zone)}.toString()
        assertTrue(all.contains("> The hidden orchard."))
        assertTrue(all.contains("\n## Tuesday, December 15, 2026\n"))
    }

    @Test fun dayRangesGoByTheDayEachLetterIsDated(){
        // Home is Chicago. Tokyo at 8 AM on the 10th is 5 PM on the 9th there; Honolulu at 10 PM on the 9th is 2 AM on the 10th.
        fun away(id:String,t:ZonedDateTime)=Exchange(id,"From the road.","Safe travels.",posted=t.toInstant().toEpochMilli(),offset=t.offset.id)
        val tokyo=ZoneId.of("Asia/Tokyo")
        val honolulu=ZoneId.of("Pacific/Honolulu")
        val trip=book.copy(letters=listOf(away("tokyo",ZonedDateTime.of(2026,12,10,8,0,0,0,tokyo)),
            away("honolulu",ZonedDateTime.of(2026,12,9,22,0,0,0,honolulu))))
        val since=trip.volumeLetters(VolumeOptions(VolumeRange.SINCE,LocalDate.of(2026,12,10).toEpochDay()),now,zone)
        assertEquals(listOf("tokyo"),since.map{it.id})
        assertEquals("December 10, 2026",volumeSpan(since,zone))
        val turn=book.copy(letters=listOf(away("tokyo",ZonedDateTime.of(2027,1,1,8,0,0,0,tokyo)),
            away("honolulu",ZonedDateTime.of(2026,12,31,22,0,0,0,honolulu))))
        val year=turn.volumeLetters(VolumeOptions(VolumeRange.YEAR),ZonedDateTime.of(2027,1,5,12,0,0,0,zone).toInstant().toEpochMilli(),zone)
        assertEquals(listOf("tokyo"),year.map{it.id})
        assertEquals("January 1, 2027",volumeSpan(year,zone))
    }

    @Test fun markdownKeepsEachLineAndLetterMarksStayText(){
        val marked=book.copy(letters=listOf(Exchange("m","# Not a heading\n> Quoting you\nLine one\nLine two",
            "## Notes from the dock\n> You said the lake froze.\nIt did.\n---\n* First\n* Second\n```",posted=at(14,21,4),offset="-06:00")))
        val md=StringBuilder().also{writeVolumeMarkdown(marked,VolumeOptions(),"",now,it,zone)}.toString()
        assertTrue(md.contains("\n> \\# Not a heading  \n> \\> Quoting you  \n> Line one  \n> Line two\n\n**Juniper** · 9:04 PM\n\n"))
        assertTrue(md.contains("· 9:04 PM\n\n\\## Notes from the dock  \n\\> You said the lake froze.  \nIt did.  \n\\---  \n• First  \n• Second  \n\\`\\`\\`\n"))
        assertFalse(md.lines().any{it.startsWith("## Notes") || it.startsWith("> You said") || it.startsWith("```")})
        assertTrue(md.endsWith("\n\n---\n\n*Made on this phone with Tally on December 17, 2026. 2 letters.*\n"))
        assertEquals(listOf("#hashtag  ","- a list stays a list"),volumeMarkdownLines("#hashtag\n- a list stays a list"))
        assertEquals(listOf("Dear Tally,","","Yours,  ","B"),volumeMarkdownLines("Dear Tally,\n\nYours,\nB"))
    }

    @Test fun markdownCarriesTheDedicationAndHerForewordBeforeTheLetters(){
        val plain=StringBuilder().also{writeVolumeMarkdown(book,VolumeOptions(),"0.15.0",now,it,zone)}.toString()
        val f=VolumeForeword("Dear reader,\n\n\n## These are *our* letters — all of them.\n> Kept on a phone.",at(18,9),"Refuseless · "+MODEL,7,
            LocalDate.of(2026,12,14),LocalDate.of(2026,12,16))
        val md=StringBuilder().also{writeVolumeMarkdown(book,VolumeOptions(foreword=f,dedication="  For Ruth,\n who kept *every* letter. "),
            "0.15.0",now,it,zone)}.toString()
        // After the title and before the first day: the dedication, then the foreword as her replies read, signed and dated.
        val front="\n*For Ruth, who kept \\*every\\* letter.*\n\n---\n"+
            "\n## Foreword\n\nDear reader,\n\n\\## These are our letters, all of them.  \n\\> Kept on a phone.\n\n*Juniper · December 18, 2026*\n\n---\n"
        assertTrue(md.startsWith("# Juniper\n\n*A correspondence*\n\nDecember 14–16, 2026 · 7 letters\n\n---\n"+front+"\n## Monday, December 14, 2026\n"))
        assertEquals(plain,md.replaceFirst(front,""))
        // Either alone.
        val signed=StringBuilder().also{writeVolumeMarkdown(book,VolumeOptions(foreword=f.copy(at=0L)),"0.15.0",now,it,zone)}.toString()
        assertTrue(signed.contains("\n\n*Juniper*\n\n---\n\n## Monday, December 14, 2026\n"))
        assertFalse(signed.contains("For Ruth"))
        val dedicated=StringBuilder().also{writeVolumeMarkdown(book,VolumeOptions(dedication="For the ferry keeper."),"0.15.0",now,it,zone)}.toString()
        assertEquals(plain,dedicated.replaceFirst("\n*For the ferry keeper.*\n\n---\n",""))
        assertEquals(plain,StringBuilder().also{writeVolumeMarkdown(book,VolumeOptions(dedication=" \n "),"0.15.0",now,it,zone)}.toString())
    }

    @Test fun fileNamesAndColophon(){
        assertEquals("Tally-2026-12-17",volumeFileName("Tally",now,zone))
        assertEquals("Tally-2026-12-17",volumeFileName("",now,zone))
        assertEquals("Tally-Night-Shelf-2026-12-17",volumeFileName("Night Shelf",now,zone))
        assertEquals("Tally-June-2026-12-17",volumeFileName("June/..:",now,zone))
        assertEquals("Made on this phone with Tally on December 17, 2026. 1 letter, 3 pages.",
            volumeColophon("",now,listOf(Exchange("x","",answer="Hi",outgoing=true)),zone,3))
    }
}
