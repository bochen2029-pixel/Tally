package org.wholemachine.tally

import org.junit.Test
import org.junit.Assert.*
import kotlinx.serialization.json.*

class TimingTests {
    @Test fun oldPreferencesKeepExistingReviewAndSendImmediately() {
        val old=ReplySettings.read("DETAILED|FIRST|98|1500|true|true")
        assertEquals(LengthMode.DETAILED,old.length)
        assertEquals(ReviewMode.FIRST,old.review)
        assertEquals(MessageTiming.INSTANT,old.timing)
        assertEquals(98,old.threshold)
        assertTrue(old.speech && old.weak)
        for(t in MessageTiming.entries){
            val value=old.copy(timing=t)
            assertEquals(value,ReplySettings.read(value.packed))
        }
    }
    @Test fun shortPauseWaitsForAnUnfinishedThought(){
        assertEquals(0L,waitMillis(MessageTiming.INSTANT,"I have an idea..."))
        assertEquals(null,waitMillis(MessageTiming.MANUAL,"Done."))
        assertEquals(4000L,waitMillis(MessageTiming.PAUSE,"Shall we go?"))
        assertEquals(4000L,waitMillis(MessageTiming.PAUSE,"The cellar door"))
        for(text in listOf("Wait…","One more thing","There’s more","This is the problem:","First we try it and","Like this—")){
            assertEquals(text,8000L,waitMillis(MessageTiming.PAUSE,text))
        }
    }
    @Test fun localAndDisplayRoundtrip(){
        val parts=listOf("A note\n\nwith two paragraphs.","🎈   ","日本語 \"quote\"")
        val text=parts.asLetter()
        assertEquals(parts,loadParts(storeParts(parts)))
        assertEquals(parts,splitLetter(text,parts.joinToString(","){it.length.toString()}))
        assertTrue(splitLetter(text,"2,30").isEmpty())
        assertTrue(splitLetter("abcdef","2,2").isEmpty())
        assertTrue(splitLetter(text,null).isEmpty())
        assertTrue(loadParts(null).isEmpty())
        assertEquals(parts,parts.withDraft(" "))
        assertEquals(parts+"final",parts.withDraft("final"))
    }
    @Test fun neverTrimOrSendAnOversizeDraft(){
        val almost=listOf("a".repeat(99997))
        assertTrue(almost.fits("x"))
        assertFalse(almost.fits("xx"))
        assertThrows(IllegalArgumentException::class.java){storeParts(almost+"xx")}
        assertThrows(IllegalArgumentException::class.java){storeParts(listOf(" "))}
        assertThrows(IllegalArgumentException::class.java){storeParts(List(MAX_PARTS+1){"x"})}
    }
    // Answer now keeps the draft in the box. When that answer failed or was stopped, Edit message used to
    // replace the kept draft with the old letter.
    @Test fun editMessageKeepsADraftLeftInTheBox(){
        val letter="Hang on, I have one more detail…"
        assertEquals(letter,setAsideDraft(letter,""))
        assertEquals(letter,setAsideDraft(letter," \n"))
        assertEquals("$letter\n\nnew words",setAsideDraft(letter,"new words"))
        // The same words, in the same order, as if the draft had been sent with the letter going along.
        val book=LetterBook("a","Voice.",listOf(Exchange("w",letter,pause=Pause(Move.WAIT,Basis.MORE,1000,16000,state=PauseState.HELD))),
            0,listOf("Voice."),replies=ReplySettings(chooseTurn=true))
        assertEquals(conversation(book,"new words",false).fresh,setAsideDraft(letter,"new words"))
        // A photo sent without words leaves the draft as it is, and the box never holds more than one letter.
        assertEquals("new words",setAsideDraft("","new words"))
        assertEquals(MAX_LETTER,setAsideDraft("a".repeat(MAX_LETTER-11),"new words").length)
        val full="a".repeat(MAX_LETTER-10)
        assertEquals(full,setAsideDraft(full,"new words"))
    }
    @Test fun exactlyOneUserRoleNoReceiptOrPauseMetadata(){
        val p=listOf("A bookshop.","Only at night.","What would you call it?")
        val e=Exchange("x",p.asLetter(),"The Night Shelf.",parts=p)
        val raw=frame("My voice.",listOf(e),"And one more?").body()
        val plain=frame("My voice.",listOf(e.copy(parts=emptyList())),"And one more?").body()
        assertEquals(plain,raw)
        val messages=Json.parseToJsonElement(raw).jsonObject["messages"]!!.jsonArray
        assertEquals(4,messages.size)
        assertEquals(p.asLetter(),messages[1].jsonObject.getValue("content").jsonPrimitive.content)
    }
}
