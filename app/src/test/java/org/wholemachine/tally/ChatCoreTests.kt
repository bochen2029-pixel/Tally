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

    // HomeModel.refresh reads the whole book again after every change. Kept against the book shown, what didn't change is
    // the same instance, so comparing the two on the main thread (latest's equality, keys chat remembers by the book) never
    // walks every letter's words; and it equals the book read, so nothing on screen changes.
    @Test fun aBookReadAgainKeepsWhatDidNotChange(){
        // Each read makes its own strings, as the tape's cursor does.
        fun words(s:String)=String(s.toCharArray())
        fun read(vararg answers:String?)=LetterBook("b",words("You are Tally."),
            answers.mapIndexed{i,a->Exchange("t$i",words("Letter $i"),a?.let(::words))},0,listOf(words("You are Tally.")))
        val shown=read("One.","Two.",null)
        // Nothing changed: the book shown itself.
        assertSame(shown,read("One.","Two.",null).reusing(shown))
        // A reply came: the book read, with the letters before it the very ones shown.
        val fresh=read("One.","Two.","Three.")
        val kept=fresh.reusing(shown)
        assertEquals(fresh,kept)
        assertNotEquals(shown,kept)
        assertSame(shown.letters[0],kept.letters[0])
        assertSame(shown.letters[1],kept.letters[1])
        assertSame(fresh.letters[2],kept.letters[2])
        assertSame(shown.prompt,kept.prompt)
        assertSame(shown.versions,kept.versions)
        // A new letter, a letter set aside, another profile, nothing shown yet.
        val more=read("One.","Two.","Three.",null).reusing(kept)
        assertEquals(4,more.letters.size)
        assertSame(kept.letters[2],more.letters[2])
        val aside=fresh.copy(letters=fresh.letters.mapIndexed{i,e->if(i==1)e.copy(abandoned=true) else e}).reusing(kept)
        assertSame(kept.letters[0],aside.letters[0])
        assertTrue(aside.letters[1].abandoned)
        assertSame(kept.letters[2],aside.letters[2])
        val other=read("One.").copy(id="c")
        assertSame(other,other.reusing(shown))
        assertSame(fresh,fresh.reusing(null))
    }
}
