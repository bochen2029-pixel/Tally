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

    // design-015 §3.3: a postscript and the letter it goes with, in one reply. The letter came on Thursday, December 17, 2026
    // at 10:47 PM, the writer added a postscript at 11:20 PM, and her reply goes by post at 8 AM on Friday.
    @Test fun aPostscriptAndItsLetterInOneReply(){
        val came=at(2026,12,17,22,47)
        val eight=at(2026,12,18,8)
        val ps=Pause(Move.LATER,Basis.POSTSCRIPT,at(2026,12,17,23,20),eight)
        assertEquals(listOf(WorldLine(Tier.LETTER,"You chose to take your time over the letter that came last night at 10:47 PM, "+
            "and the writer added this postscript at 11:20 PM. This is your reply by post to both.")),
            byPostLines(ps.copy(state=PauseState.AUTOMATIC),came,eight,0L,zone))
        // Answer now, that night.
        assertEquals("You chose to take your time over the letter that came today at 10:47 PM, and the writer added this "+
            "postscript at 11:20 PM. The writer asked for your reply to both now.",
            byPostLines(ps.copy(state=PauseState.CLAIMED),came,at(2026,12,17,23,30),0L,zone).single().text)
        // Added the next morning, it says when.
        assertEquals("You chose to take your time over the letter that came last night at 10:47 PM, and the writer added this "+
            "postscript today at 7:30 AM. This is your reply by post to both.",
            byPostLines(Pause(Move.LATER,Basis.POSTSCRIPT,at(2026,12,18,7,30),eight,state=PauseState.AUTOMATIC),came,eight,0L,zone).single().text)
        // Without the letter it went with (it can't be found), it still says what it is.
        assertEquals("It is a postscript to a letter you chose to take your time over, and this is your reply by post.",
            byPostLines(ps.copy(state=PauseState.AUTOMATIC),null,eight,0L,zone).single().text)
        // Still waiting, it isn't being answered yet.
        assertEquals(emptyList<WorldLine>(),byPostLines(ps,null,at(2026,12,17,23,30),0L,zone))
        // The letter it carries is the one it was added to, found as for any letter that carries one by post.
        val first=Exchange("a","A long letter about the winter.",pause=Pause(Move.LATER,Basis.LETTER,came,eight,state=PauseState.CONTINUED))
        val second=Exchange("b","P.S. The heron came back.",pause=ps.copy(state=PauseState.AUTOMATIC))
        assertEquals(came,carriedByPost(book(Exchange("x","Hello.","Hi."),first,second),"b"))
        assertNull(carriedByPost(book(Exchange("x","Hello.","Hi."),first,second.copy(pause=ps)),"b"))
    }

    // A hands-free letter's note is built from the book read before its turn went on the tape; World.kt places the letter
    // last among them (LetterBook.around), and its request carries the letter by post all the same (inSequence): it says so.
    @Test fun aHandsFreeLetterCarriesItToo(){
        val earlier=Exchange("a","A long letter about the winter.",answer="An answer.")
        val waited=Exchange("b","Another long letter, to think over.",pause=post(PauseState.OPEN))
        val spoken=Exchange("c","Another long letter, to think over.\n\nAnd one more thing.")
        assertEquals(came,carriedByPost(book(earlier,waited).around(spoken),"c"))
        assertEquals(listOf(WorldLine(Tier.LETTER,"It carries the letter that came today at 1:20 PM, which you chose to take your time over: "+
            "the writer wrote again before your reply by post.")),
            byPostLines(spoken.pause,carriedByPost(book(earlier,waited).around(spoken),"c"),sunday,0L,zone))
        // Written before the prompt changed, it doesn't go along (inSequence), and nothing rides with a letter on its own.
        val edited=LetterBook("book","You are Tally, now.",listOf(earlier,waited),1L,listOf("You are Tally.","You are Tally, now."))
        assertNull(carriedByPost(edited.around(spoken),"c"))
        assertNull(carriedByPost(book(earlier).around(spoken),"c"))
    }
}
