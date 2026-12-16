package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*
import kotlin.random.Random
import kotlinx.serialization.json.*

class FocusTests {
    @Test fun completeCommandsOnly(){
        for(line in listOf("Hey Tally, take a picture of the lamp.","Take a pic of a lamp!","Take a photo of the lamp.",
            "Can you take a photograph of a lamp, please?", "Hi Tally, snap a picture of the lamp.")){
            assertEquals(line,"lamp",photoOrder(line)?.subject)
        }
        assertEquals("red table lamp",photoOrder("Please take a photo of the red table lamp.")?.subject)
        assertEquals("",photoOrder("Take a photo.")?.subject)
        for(line in listOf("Don't take a photo.","Take a picture of the lamp or the chair","Take a pic of the lamp and share it.",
            "Take a photo of", "Take a photo of the", "If I say take a picture","Take a photo of the lamp. Actually, cancel.")){
            assertNull(line,photoOrder(line))
        }
    }
    @Test fun lampAndVerySmallMatch(){
        val lamp=Region(102/562f,224/750f,208/562f,396/750f)
        val crop=closeUp(lamp,3000,4000,1080,1850)
        assertTrue(crop.zoom in 3f..4.1f)
        assertTrue(crop.left<=lamp.x*3000 && crop.left+crop.width>=lamp.right*3000)
        val small=closeUp(Region(.4f,.5f,.407f,.504f),3000,4000,1080,1820)
        assertTrue(small.zoom in 1.6f..1.8f)
        assertTrue(small.width>crop.width)
        assertEquals(1f,closeUp(Region(0f,0f,1f,1f),1080,1920,700,900).zoom,.002f)
    }
    @Test fun boxesStayInsideIncludingEdges(){
        val rng=Random(42)
        repeat(500){
            val a=rng.nextInt(990);val b=rng.nextInt(990)
            val r=Region(a/1000f,b/1000f,rng.nextInt(a+1,1001)/1000f,rng.nextInt(b+1,1001)/1000f)
            val w=rng.nextInt(500,4097);val h=rng.nextInt(500,4097)
            val rect=closeUp(r,w,h,rng.nextInt(300,1800),rng.nextInt(300,2100))
            assertTrue(rect.left>=0 && rect.top>=0 && rect.left+rect.width<=w && rect.top+rect.height<=h)
            assertTrue(rect.left<=r.x*w+.51 && rect.top<=r.y*h+.51 && rect.left+rect.width>=r.right*w-.51 && rect.top+rect.height>=r.bottom*h-.51)
        }
        assertFalse(Region(.4f,.4f,.8f,.8f,.55f).valid())
        assertFalse(Region(.2f,.1f,.1f,.6f).valid())
    }
    @Test fun dateRangesAndOrdinaryConversation(){
        val now=ZonedDateTime.of(2026,12,16,10,0,0,0,ZoneId.of("America/Chicago"))
        val q=archiveQuery("Do you remember the offer from Dec 1 to Dec 15?",now)
        assertEquals(listOf("offer"),q.terms)
        assertTrue(q.explicit)
        assertEquals(15L*86400000,q.until-q.from)
        val hours=archiveQuery("offer 2026-12-01 09:00 to 2026-12-01 12:30",now)
        assertEquals(211*60000L,hours.until-hours.from)
        assertEquals(86400000L,archiveQuery("yesterday",now).let{it.until-it.from})
        assertEquals(7L*86400000,archiveQuery("last week",now).let{it.until-it.from})
        assertFalse(archiveQuery("Hi there!").explicit)
        assertTrue(archiveQuery("How are you?").terms.isEmpty())
        assertThrows(Exception::class.java){archiveQuery("Feb 31",now)}
    }
}
