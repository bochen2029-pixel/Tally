package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Year in letters as Tally's world tells it (LookbackWorld.kt): the anniversary the chat line shows, and a year-end
// letter that arrived. Zone America/Chicago, the design's Sunday moved back a day (December 20, 2026).
class LookbackWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone)
    private fun ms(y:Int,m:Int,d:Int,h:Int,min:Int=0)=at(y,m,d,h,min).toInstant().toEpochMilli()
    private val sunday=ms(2026,12,20,19,5)
    private val told=ms(2026,12,19,7,31)
    private fun pair(id:String,t:ZonedDateTime,user:String,answer:String="A reply.",photo:String?=null)=
        Exchange(id,user,answer,photo=photo,posted=t.toInstant().toEpochMilli(),offset=t.offset.id)
    private fun book(vararg letters:Exchange,marks:Map<String,Marking> = emptyMap())=
        LetterBook("b","You are Tally.",letters.toList(),0,listOf("You are Tally."),memory=MemoryProfile(marks=marks))
    // What the chat line finds today, then the line it becomes.
    private fun ambient(b:LetterBook,now:Long=sunday):List<WorldLine>{
        val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return lookbackLines(onThisDay(lookLetters(b,zone=zone),today).firstOrNull(),null,now,told,zone)
    }

    @Test fun theSituationInTheDesignsWords(){
        val snow=pair("s",at(2025,12,20,21,40),"The first snow is on the dock, and the kettle won't stop singing…\nThe rest of the letter.")
        val l=ambient(book(pair("x",at(2025,6,1,9),"June."),snow,pair("y",at(2026,12,19,9),"Yesterday."))).single()
        assertEquals("On this day in 2025 the writer wrote: \"The first snow is on the dock, and the kettle won't stop singing…\"",l.text)
        assertEquals(Tier.AMBIENT,l.tier)
        assertEquals("On this day in 2025 the writer wrote: "+worldQuote("The first snow is on the dock, and the kettle won't stop singing…",48),l.short)
    }

    @Test fun herOwnLettersPhotosAndFebruary29(){
        val hers=Exchange("o","",answer="The ice sang all night.",outgoing=true,posted=ms(2024,12,20,8),offset=at(2024,12,20,8).offset.id)
        assertEquals("On this day in 2024 you wrote: \"The ice sang all night.\"",ambient(book(hers)).single().text)
        assertEquals("On this day in 2025 the writer sent you a photo.",ambient(book(pair("p",at(2025,12,20,10),"",photo="abc"))).single().text)
        val leap=pair("l",at(2024,2,29,10),"An extra day, and it snowed.")
        assertEquals("On February 29, 2024 the writer wrote: \"An extra day, and it snowed.\"",
            ambient(book(leap),ms(2025,2,28,9)).single().text)
        // Excluded in Memory: never quoted, as the chat line never shows it.
        assertEquals(emptyList<WorldLine>(),ambient(book(pair("s",at(2025,12,20,21),"Snow."),marks=mapOf("s" to Marking.EXCLUDE))))
        // A long first line has a short form.
        val long="The first snow is on the dock, and the kettle won't stop singing, and the heron has gone south for the winter at last"
        val l=ambient(book(pair("k",at(2025,12,20,9),long))).single()
        assertEquals("On this day in 2025 the writer wrote: "+worldQuote(long),l.text)
        assertEquals("On this day in 2025 the writer wrote: "+worldQuote(long,48),l.short)
    }

    @Test fun aYearEndLetterIsNewsOnce(){
        val arrived=LookRecord(LOOKBACK_ID+"1",2026,ms(2026,12,19,9),"done",sent="the year’s numbers")
        val l=lookbackLines(null,arrived,sunday,told,zone).single()
        assertEquals("Your letter looking back at 2026 reached the writer yesterday at 9 AM. It's among your letters above.",l.text)
        assertEquals(Tier.NEWS,l.tier)
        assertEquals(arrived.at,l.at)
        assertEquals(emptyList<WorldLine>(),lookbackLines(null,arrived,sunday,ms(2026,12,19,10),zone))
        for(state in listOf("asking","ready","failed"))
            assertEquals(emptyList<WorldLine>(),lookbackLines(null,arrived.copy(state=state),sunday,told,zone))
    }

    // design-015 D27: chat's line and every note ask, and the letters are read once per profile and day, again only when
    // a letter comes or goes, a mark in Memory or the reply settings change. Nothing found is kept as well.
    @Test fun anAnniversaryIsFoundOnceADay(){
        val days=LookDays()
        var looked=0
        val b=book(pair("s",at(2025,12,20,21,40),"Snow on the dock."),pair("y",at(2026,12,19,9),"Yesterday."))
        val today=LocalDate.of(2026,12,20)
        fun find(b:LetterBook,day:LocalDate=today)=days.find(b,day,zone){looked++;onThisDay(lookLetters(b,zone=zone),day).firstOrNull()}
        val first=find(b)
        assertEquals("s",first?.id)
        assertEquals(first,find(b))
        assertEquals(first,find(b.copy(letters=b.letters.toList())))
        assertEquals(1,looked)
        find(b.copy(letters=b.letters+pair("n",at(2026,12,20,9),"Good morning.")))
        assertEquals(2,looked)
        assertNull(find(b.copy(memory=MemoryProfile(marks=mapOf("s" to Marking.EXCLUDE)))))
        assertEquals(3,looked)
        assertNull(find(b,today.plusDays(1)))
        assertNull(find(b,today.plusDays(1)))
        assertEquals(4,looked)
        find(b.copy(replies=ReplySettings(removeEmDashes=true)))
        find(b.copy(id="another"))
        assertEquals(6,looked)
        // The day before is still known.
        assertEquals(first,find(b))
        assertEquals(6,looked)
    }

    @Test fun nothingToLookBackOnNoLines(){
        assertEquals(emptyList<WorldLine>(),lookbackLines(null,null,sunday,told,zone))
        // Only letters of other days.
        assertEquals(emptyList<WorldLine>(),ambient(book(pair("x",at(2025,12,19,9),"The day before."))))
    }
}
