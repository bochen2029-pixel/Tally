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

    @Test fun fileNamesAndColophon(){
        assertEquals("Tally-2026-12-17",volumeFileName("Tally",now,zone))
        assertEquals("Tally-2026-12-17",volumeFileName("",now,zone))
        assertEquals("Tally-Night-Shelf-2026-12-17",volumeFileName("Night Shelf",now,zone))
        assertEquals("Tally-June-2026-12-17",volumeFileName("June/..:",now,zone))
        assertEquals("Made on this phone with Tally on December 17, 2026. 1 letter, 3 pages.",
            volumeColophon("",now,listOf(Exchange("x","",answer="Hi",outgoing=true)),zone,3))
    }
}
