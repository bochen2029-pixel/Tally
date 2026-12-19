package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test

// Postmarks (Notices.kt): what the shade shows of her letters, the conversation kept since the chat was last opened,
// and the address the Reply box answers to. Pure: no Android here.
class NoticesTests {
    private val exam="Nine-twenty. You'll be walking in soon, with more of those arrows in your head than you think. Good luck at ten."

    @Test fun theOpeningIsCutAtAWordWithAnEllipsis(){
        val long=List(80){"word$it"}.joinToString(" ")
        val cut=opening(long)
        assertTrue(cut,cut.length<=POSTMARK_OPENING)
        assertTrue(cut.endsWith("…"))
        // At a word: what comes before the ellipsis is whole words of the letter, in order.
        val kept=cut.removeSuffix("…")
        assertTrue(long.startsWith(kept))
        assertEquals(' ',long[kept.length])
        // A comma before the cut doesn't hang before the ellipsis.
        val commas=List(60){"one, two"}.joinToString(" ")
        assertFalse(opening(commas).removeSuffix("…").endsWith(","))
        // One endless word is cut where it must be, still under the limit.
        val word="a".repeat(400)
        assertEquals("a".repeat(POSTMARK_OPENING-1)+"…",opening(word))
        // An emoji is never cut in two.
        val emoji="a".repeat(POSTMARK_OPENING-2)+"😀 and more after it"
        assertFalse(opening(emoji).removeSuffix("…").last().isHighSurrogate())
    }

    @Test fun aOneLineLetterIsShownWhole(){
        assertEquals(exam,opening(exam))
        assertEquals(exam,opening("\n\n  $exam  \n"))
        assertEquals(exam,postmarkLine(exam))
        assertEquals("Good luck at ten.",opening("Good luck at ten."))
    }

    @Test fun paragraphsBecomeLineBreaks(){
        val letter="Soup is the only thing that gets better by being ignored.\r\n\r\n\r\nWhat are you reading?\n\n  P.S. The tap.  "
        assertEquals("Soup is the only thing that gets better by being ignored.\nWhat are you reading?\nP.S. The tap.",opening(letter))
    }

    @Test fun aLetterStartingWithAQuote(){
        val quoted="“The arrows still point the same way,” you wrote. They do, and so does the tap."
        assertEquals(quoted,opening(quoted))
        assertEquals(quoted,postmarkLine(quoted))
        val plain="\"Solid or timid?\" Solid, I think."
        assertEquals(plain,opening(plain))
        // A quoted line of a letter stays its first line.
        assertEquals("> Long week.",postmarkLine("> Long week.\nIt was, and the tap kept time."))
    }

    @Test fun postmarkLineIsTheFirstLineOnly(){
        assertEquals("Dear you,",postmarkLine("\n  Dear you,\nThe board is waiting.\n\nMore later."))
        assertEquals("",postmarkLine("   \n  "))
        val long=List(40){"stone$it"}.joinToString(" ")
        val line=postmarkLine(long)
        assertTrue(line.length<=POSTMARK_LINE)
        assertTrue(line.endsWith("…"))
        assertTrue(long.startsWith(line.removeSuffix("…")))
    }

    @Test fun theThreadKeepsFiveNewestLast(){
        var thread=emptyList<NoticeLine>()
        for(i in 1..7)thread=thread.plusLine(NoticeLine("t$i","Letter $i",1000L*i))
        assertEquals(listOf("t3","t4","t5","t6","t7"),thread.map{it.turn})
        // The owner's answer from the reply box is a line of its own, after the letter it answers.
        thread=thread.plusLine(NoticeLine("t7","Yes, ten o’clock.",8000L,mine=true))
        assertEquals(listOf("t4","t5","t6","t7","t7"),thread.map{it.turn})
        assertEquals(listOf(false,false,false,false,true),thread.map{it.mine})
        // A letter postmarked again moves to the end rather than showing twice; an answer never replaces a letter.
        thread=thread.plusLine(NoticeLine("t5","Letter 5",9000L))
        assertEquals(listOf("t4","t6","t7","t7","t5"),thread.map{it.turn})
        assertEquals(1,thread.count{it.turn=="t7" && !it.mine})
    }

    @Test fun theThreadIsKeptAsItReads(){
        val thread=listOf(NoticeLine("t1","Good luck at ten. 😀",1L),NoticeLine("t1","Thank you",2L,mine=true))
        assertEquals(thread,decodeThread(encodeThread(thread)))
        assertEquals(emptyList<NoticeLine>(),decodeThread(null))
        assertEquals(emptyList<NoticeLine>(),decodeThread("not a list"))
        assertEquals(listOf(NoticeLine("t2","Kept",3L)),decodeThread("""[{"turn":"t1","text":" ","at":1},{"turn":"t2","text":"Kept","at":3},7]"""))
    }

    @Test fun theReplyIntentNamesBookAndTurn(){
        val book="5f0c8c2e-0d6a-4a8e-9b51-3c2f2b7f9e10"
        val turn="checkin-1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed"
        val address=replyAddress(book,turn)
        assertTrue(address,address.startsWith("tally-notice://reply/"))
        assertTrue(address.contains(book) && address.contains(turn))
        assertEquals(book to turn,replyTarget(address))
        // Two profiles never share one Reply, and odd characters travel intact.
        assertNotEquals(replyAddress("a",turn),replyAddress("b",turn))
        assertEquals("a/b c" to "x?y#z",replyTarget(replyAddress("a/b c","x?y#z")))
        assertNull(replyTarget(null))
        assertNull(replyTarget("https://example.com/reply/a/b"))
        assertNull(replyTarget("tally-notice://reply/onlyone"))
        // One conversation per profile.
        assertEquals(postmarkId(book),postmarkId(book))
        assertNotEquals(postmarkId(book),postmarkId("another"))
    }
}
