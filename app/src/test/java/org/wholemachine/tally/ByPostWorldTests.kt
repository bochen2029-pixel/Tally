package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Letters by post in Tally's world (ByPostWorld.kt). The design's words (design-014 §3.6), its dates a day back as
// WorldTests explains: a letter came on Sunday, December 20, 2026 at 1:20 PM and her reply goes by post at 7:05 PM.
class ByPostWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private val hour=3_600_000L
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val came=at(2026,12,20,13,20)
    private val sunday=at(2026,12,20,19,5)
    private fun post(state:PauseState,at:Long=came)=Pause(Move.LATER,Basis.LETTER,at,at+5*hour,state=state)
    private fun book(vararg letters:Exchange)=LetterBook("book","You are Tally.",letters.toList(),1L,listOf("You are Tally."))

    @Test fun herReplyByPostInTheDesignsWords(){
        assertEquals(listOf(WorldLine(Tier.LETTER,"You chose to take your time over it. It came today at 1:20 PM, and this is your reply by post.")),
            byPostLines(post(PauseState.AUTOMATIC),null,sunday,0L,zone))
        // Answer now: the writer didn't wait for it.
        assertEquals("You chose to take your time over it. It came today at 1:20 PM, and the writer asked for your reply now.",
            byPostLines(post(PauseState.CLAIMED),null,sunday,0L,zone).single().text)
        // A letter that came late at night is answered in the morning.
        assertEquals("You chose to take your time over it. It came last night at 11:42 PM, and this is your reply by post.",
            byPostLines(post(PauseState.AUTOMATIC,at(2026,12,19,23,42)),null,at(2026,12,20,8),0L,zone).single().text)
    }

    @Test fun onlyALetterByPostThatIsBeingAnswered(){
        // Still resting, paused or gone along with a later letter: this isn't its reply.
        for(state in listOf(PauseState.OPEN,PauseState.HELD,PauseState.CONTINUED))
            assertEquals(emptyList<WorldLine>(),byPostLines(post(state),null,sunday,0L,zone))
        // A short wait or a quiet choice isn't by post.
        assertEquals(emptyList<WorldLine>(),byPostLines(Pause(Move.WAIT,Basis.MORE,came,came+30_000L,state=PauseState.AUTOMATIC),null,sunday,0L,zone))
        assertEquals(emptyList<WorldLine>(),byPostLines(Pause(Move.QUIET,Basis.SPACE,came,state=PauseState.CLAIMED),null,sunday,0L,zone))
        assertEquals(emptyList<WorldLine>(),byPostLines(null,null,sunday,0L,zone))
    }

    @Test fun aLetterByPostThatRidesAlong(){
        assertEquals(listOf(WorldLine(Tier.LETTER,"It carries the letter that came today at 1:20 PM, which you chose to take your time over: "+
            "the writer wrote again before your reply by post.")),byPostLines(null,came,sunday,0L,zone))
        // Both at once: her reply by post to a letter that carries an earlier one.
        assertEquals(2,byPostLines(post(PauseState.AUTOMATIC,at(2026,12,20,15)),came,sunday,0L,zone).size)
    }

    // The letter a new one carries, as the chat line "Went with your next letter" finds it (LetterBook.carrier).
    @Test fun whichLetterRidesAlong(){
        val earlier=Exchange("a","A long letter about the winter.",answer="An answer.")
        val waited=Exchange("b","Another long letter, to think over.",pause=post(PauseState.CONTINUED))
        val next=Exchange("c","And one more thing.")
        assertEquals(came,carriedByPost(book(earlier,waited,next),"c"))
        assertNull(carriedByPost(book(earlier,waited,next),"b"))
        // Answered after all, a short wait instead, a photo letter (which carries nothing) or no later letter: none.
        assertNull(carriedByPost(book(earlier,waited.copy(pause=post(PauseState.CLAIMED),answer="By post."),next),"c"))
        assertNull(carriedByPost(book(earlier,waited.copy(pause=Pause(Move.WAIT,Basis.MORE,came,came+30_000L,state=PauseState.CONTINUED)),next),"c"))
        assertNull(carriedByPost(book(earlier,waited,next.copy(photo="photo.jpg")),"c"))
        assertNull(carriedByPost(book(earlier,next),"c"))
    }
}
