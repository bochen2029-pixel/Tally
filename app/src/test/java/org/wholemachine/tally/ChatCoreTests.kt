package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test

// Regression tests for the core review of the chat send path and the tape.
class ChatCoreTests {
    // SQLite takes Android's text as UTF-16: it drops a byte-order mark at the start and joins half of a surrogate
    // pair to the next character. A tape line holding either was stored differently from the words its hash covers.
    @Test fun tapeWordsAreWhatSqliteKeeps(){
        val mark=Char(0xFEFF).toString()
        val high=Char(0xD83D).toString()
        val low=Char(0xDE00).toString()
        val face=high+low
        val gap=Char(0xFFFD).toString()
        // Ordinary words are untouched, emoji and all.
        for(s in listOf("","Hi","A note\n\nwith two paragraphs.","日本語 "+face+" “quote”",face,gap))assertEquals(s,tapeText(s))
        // A mark at the start is what SQLite drops. One inside the words stays.
        assertEquals("Dear Tally",tapeText(mark+"Dear Tally"))
        assertEquals("Dear Tally",tapeText(mark+mark+"Dear Tally"))
        assertEquals("AB",tapeText(Char(0xFFFE).toString()+"AB"))
        assertEquals("Dear"+mark+"Tally",tapeText("Dear"+mark+"Tally"))
        assertEquals("",tapeText(mark))
        // Half an emoji, as a cut at a length limit leaves it, becomes the replacement character.
        assertEquals("the lamp "+gap+"…",tapeText("the lamp "+high+"…"))
        assertEquals(gap+"B",tapeText(low+"B"))
        assertEquals("A"+gap,tapeText("A"+high))
        assertEquals(face+gap+face,tapeText(face+high+face))
        assertEquals(gap+gap,tapeText(low+high))
        // What is kept reads back from its own bytes as the same words, so the hash over it still holds.
        for(s in listOf(mark+"Dear "+high+"Tally",face+low,"x"+high,mark+low)){
            val kept=tapeText(s)
            assertEquals(kept,String(kept.toByteArray(),Charsets.UTF_8))
            assertEquals(kept,tapeText(kept))
            assertFalse(kept.startsWith(mark))
            assertEquals(s.length-s.takeWhile{it==mark[0]}.length,kept.length)
        }
        // Unkept, half a pair doesn't survive as text. Its bytes read back as other words.
        val torn="A"+high+"B"
        assertNotEquals(torn,String(torn.toByteArray(),Charsets.UTF_8))
    }

    // An errand's plan line shows the first 199 characters of a long first line. An emoji there is cut in two, and
    // the half is followed by the ellipsis, which SQLite would swallow into one other character.
    @Test fun anErrandLineCutInsideAnEmojiStillHashes(){
        val face=Char(0xD83D).toString()+Char(0xDE82).toString()
        val shown=("a".repeat(198)+face+" that still runs on Sundays, and whether the sleeper car is open").errandShown()
        assertTrue(shown[198].isHighSurrogate() && shown[199]=='…')
        val line=tapeText("Look into it · "+shown+"\nDue 2026-12-18T20:00\nSources Web")
        assertEquals(line,String(line.toByteArray(),Charsets.UTF_8))
        assertTrue(line.contains(Char(0xFFFD).toString()+"…\nDue"))
    }
}
