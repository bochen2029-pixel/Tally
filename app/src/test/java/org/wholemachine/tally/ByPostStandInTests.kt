package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test

// A letter by post rides along with a letter that isn't on the tape yet when its note is built: a hands-free letter, or
// the next letter that View context and the World page show. Placed among the profile's letters by World.kt (around), it
// is named in the note as it is for a typed letter (ByPostWorld.kt, LetterBook.carrier).
class ByPostStandInTests {
    private val came=1_766_000_000_000L
    private val waited=Exchange("b","A long letter, to think over.",generation=2,pause=Pause(Move.LATER,Basis.LETTER,came,came+5*3_600_000L))
    private val book=LetterBook("book","Second prompt.",listOf(Exchange("a","Earlier.","An answer.",generation=2),waited),1L,
        listOf("First prompt.","Second prompt."))

    @Test fun aLetterNotYetWrittenCarriesItsLetterByPost(){
        assertEquals(came,carriedByPost(book.around(Exchange("t","And one more thing.")),"t"))
        // Missing from the letters, or there as a letter of an older prompt, it carries nothing: the letter by post stays
        // unnamed although the request carries its words.
        assertNull(carriedByPost(book,"t"))
        assertNull(carriedByPost(book.copy(letters=book.letters+Exchange("t","And one more thing.")),"t"))
        // View context's next letter has no id yet. With a photo it carries nothing, as Send carries nothing with one.
        assertEquals(came,carriedByPost(book.around(Exchange("","And one more thing.")),""))
        assertNull(carriedByPost(book.around(Exchange("","Look at this.",photo="preview")),""))
    }
}
