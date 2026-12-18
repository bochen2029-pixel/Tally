package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Correspondence Go in the bound volume (GoVolume.kt): when a game ended, the letter its plate follows, and its caption.
// Zone America/Chicago.
class GoVolumeTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(d:Int,h:Int,m:Int=0)=ZonedDateTime.of(2026,12,d,h,m,0,0,zone).toInstant().toEpochMilli()
    private val stones=listOf(StoneMove(40,at=at(3,9)),StoneMove(PASS,at=at(3,21)),StoneMove(PASS,at=at(4,8)))
    private fun game(result:String,human:Char='B',n:Int=9,moves:List<StoneMove> = stones)=
        GoGame("b",n,human,created=at(1,9),moves=moves,phase=GoPhase.FINISHED,since=at(4,8),result=result)

    @Test fun aGameEndsWithItsLastStoneOrItsClock(){
        assertEquals(at(4,8),goEnded(game("B+R")))
        assertEquals(at(4,8),goEnded(game("W+3.5")))
        // Out of time: the 72 hours of the last move ran out.
        assertEquals(at(4,8)+GO_WINDOW,goEnded(game("B+T")))
        assertEquals(at(1,9),goEnded(game("W+R",moves=emptyList()).copy(since=0L)))
    }

    @Test fun captionsSayWhoWonAndWhen(){
        assertEquals("Correspondence Go · 9 × 9 · You won by resignation · December 4, 2026",goPlateCaption(game("B+R"),"Juniper",zone))
        assertEquals("Correspondence Go · 9 × 9 · Juniper won by 3.5 points · December 4, 2026",goPlateCaption(game("W+3.5"),"Juniper",zone))
        assertEquals("Correspondence Go · 13 × 13 · You won by 0.5 points · December 4, 2026",
            goPlateCaption(game("W+0.5",human='W',n=13),"Juniper",zone))
        assertEquals("Correspondence Go · 9 × 9 · You won on time · December 7, 2026",goPlateCaption(game("B+T"),"Juniper",zone))
        assertEquals("Correspondence Go · 9 × 9 · Juniper won by resignation · December 4, 2026",
            goPlateCaption(game("B+R",human='W'),"Juniper",zone))
    }

    @Test fun aPlateFollowsTheFirstLetterAfterTheGameEnded(){
        val all=listOf(Exchange("e1","Before the game ended.","Yes.",posted=at(3,10)),
            Exchange("e2","Still the night before.","Mm.",posted=at(4,7)),
            Exchange("aside","Never mind.",abandoned=true,posted=at(4,8,30)),
            Exchange("e3","The morning after.","Good game.",posted=at(4,9)),
            Exchange("out","",answer="I keep replaying the corner.",outgoing=true,posted=at(5,9)),
            Exchange("wait","Still waiting."))
        val printed=all.mapTo(hashSetOf()){it.id}
        assertEquals("e3",goPlateAfter(all,printed,at(4,8)))
        assertEquals("e2",goPlateAfter(all,printed,at(4,7)))
        assertEquals("out",goPlateAfter(all,printed,at(4,10)))
        // That letter is outside the book (another range, excluded): the plate waits for the book that has it.
        assertNull(goPlateAfter(all,printed-"e3",at(4,8)))
        // Ended after the last letter: a later book.
        assertNull(goPlateAfter(all,printed,at(6,9)))
    }
}
