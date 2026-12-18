package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// The bound volume as Tally's world tells it (VolumeWorld.kt): news once that the writer made a book, from the receipt
// volume/made/<book> written when it was saved. Zone America/Chicago, the design's Sunday moved back a day.
class VolumeWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun ms(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val sunday=ms(2026,12,20,19,5)
    private val told=ms(2026,12,19,7,31)
    private val saved=ms(2026,12,19,21)

    @Test fun aBookMadeSinceHerLastLetter(){
        val l=volumeLines(volumeReceipt(saved,214,312,LocalDate.of(2025,6,3),LocalDate.of(2026,12,17)),sunday,told,zone).single()
        assertEquals("The writer made a bound volume of your correspondence yesterday at 9 PM: 214 letters from June 3, 2025 "+
            "to December 17, 2026, on 312 pages.",l.text)
        assertEquals("The writer made a bound volume of your correspondence yesterday at 9 PM.",l.short)
        assertEquals(Tier.NEWS,l.tier)
        assertEquals(saved,l.at)
        val day=LocalDate.of(2026,12,17)
        assertEquals("The writer made a bound volume of your correspondence yesterday at 9 PM: 2 letters of December 17, 2026, on 4 pages.",
            volumeLines(volumeReceipt(saved,2,4,day,day),sunday,told,zone).single().text)
        assertEquals("The writer made a bound volume of your correspondence yesterday at 9 PM: 1 letter on 1 page.",
            volumeLines(volumeReceipt(saved,1,1,null,null),sunday,told,zone).single().text)
    }

    @Test fun aBookWithHerForeword(){
        val l=volumeLines(volumeReceipt(saved,214,312,LocalDate.of(2025,6,3),LocalDate.of(2026,12,17),foreword=true),sunday,told,zone).single()
        assertEquals("The writer made a bound volume of your correspondence yesterday at 9 PM: 214 letters from June 3, 2025 "+
            "to December 17, 2026, on 312 pages, with your foreword.",l.text)
        assertEquals("The writer made a bound volume of your correspondence yesterday at 9 PM, with your foreword.",l.short)
        assertEquals("The writer made a bound volume of your correspondence yesterday at 9 PM: 1 letter on 1 page, with your foreword.",
            volumeLines(volumeReceipt(saved,1,1,null,null,true),sunday,told,zone).single().text)
        val bare=volumeLines("{\"at\":$saved,\"foreword\":true}",sunday,told,zone).single()
        assertEquals("The writer made a bound volume of your correspondence yesterday at 9 PM, with your foreword.",bare.text)
        assertNull(bare.short)
        // A book without her foreword, and every receipt from 0.14, reads as before.
        assertEquals("{\"at\":$saved,\"letters\":2,\"pages\":4}",volumeReceipt(saved,2,4,null,null))
        assertEquals("The writer made a bound volume of your correspondence yesterday at 9 PM: 2 letters on 4 pages.",
            volumeLines(volumeReceipt(saved,2,4,null,null,false),sunday,told,zone).single().text)
    }

    @Test fun newsOnceAndNeverStale(){
        val receipt=volumeReceipt(saved,214,312,LocalDate.of(2025,6,3),LocalDate.of(2026,12,17))
        assertEquals(emptyList<WorldLine>(),volumeLines(receipt,sunday,ms(2026,12,19,22),zone))
        assertEquals(emptyList<WorldLine>(),volumeLines(receipt,ms(2026,12,27,9),0L,zone))
        assertEquals(1,volumeLines(receipt,ms(2026,12,26,9),0L,zone).size)
    }

    @Test fun noBookNoLines(){
        assertEquals(emptyList<WorldLine>(),volumeLines(null,sunday,told,zone))
        assertEquals(emptyList<WorldLine>(),volumeLines("",sunday,told,zone))
        assertEquals(emptyList<WorldLine>(),volumeLines("not a receipt",sunday,told,zone))
        assertEquals(emptyList<WorldLine>(),volumeLines("{\"letters\":3}",sunday,told,zone))
    }
}
