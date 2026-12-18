package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test

class ChatTextTests {
    private val clean=ReplySettings(removeEmDashes=true)
    @Test fun singleAndGroupedReceiptsDependOnEvidence(){
        val single=Exchange("1","hi")
        for(e in listOf(single,single.copy(parts=listOf("hi","there")))){
            assertFalse(e.modelResponded())
            assertFalse(e.copy(failure="Rejected").modelResponded())
            assertFalse(e.copy(abandoned=true).modelResponded())
            assertTrue(e.modelResponded(streaming=true))
            assertTrue(e.copy(answer="Hello").modelResponded())
            assertFalse(e.copy(outgoing=true,answer="Letter").modelResponded())
        }
    }
    @Test fun aLocalPauseHasNoModelReceipt(){
        val e=Exchange("2","No reply needed.")
        val local=Pause(Move.QUIET,Basis.REQUEST,123)
        assertFalse(e.copy(pause=local).modelResponded())
        assertFalse(e.copy(pause=local.copy(state=PauseState.CLAIMED)).modelResponded())
        assertTrue(e.copy(pause=local,answer="On request").modelResponded())
        assertTrue(e.copy(pause=local.copy(basis=Basis.CLOSING)).modelResponded())
        assertTrue(e.copy(pause=Pause(Move.WAIT,Basis.MORE,123,15123)).modelResponded())
    }
    // A postscript joins a waiting letter by post on the phone, with no timing request: Read only once its reply comes.
    @Test fun aPostscriptIsNotReadUntilItsReply(){
        val p=Exchange("3","One more thing.",pause=Pause(Move.LATER,Basis.POSTSCRIPT,123,4_000_123))
        assertFalse(p.modelResponded())
        assertFalse(p.copy(pause=p.pause!!.copy(state=PauseState.CLAIMED)).modelResponded())
        assertTrue(p.copy(answer="Here it is.").modelResponded())
        assertTrue(p.copy(pause=Pause(Move.LATER,Basis.LETTER,123,4_000_123)).modelResponded())
    }
    @Test fun previousProfileAndNewSettingRoundTrip(){
        val before=ReplySettings.read("AUTO|OBSERVE|95|1500|false|false|PAUSE|true|true")
        assertFalse(before.removeEmDashes)
        assertEquals(LengthMode.AUTO,before.length)
        assertEquals(MessageTiming.PAUSE,before.timing)
        assertTrue(before.chooseTurn && before.checkTurn)
        val after=before.copy(removeEmDashes=true)
        assertEquals(after,ReplySettings.read(after.packed))
        assertEquals(before,after.copy(removeEmDashes=false))
    }
    @Test fun dashFilterIsLocalAndReversible(){
        val words="Hi. You've got my attention — and a story."
        assertEquals(words,ReplySettings().forReader(words))
        assertEquals("Hi. You've got my attention, and a story.",clean.forReader(words))
        assertEquals("One, two, three.",clean.forReader("One—two——three."))
        assertEquals("Well, yes! Next.",clean.forReader("Well, — yes! — Next."))
        assertEquals("A\n  B\nC.",clean.forReader("A —\n  — B\nC—."))
        assertEquals("A-B 9–11 ---",clean.forReader("A-B 9–11 ---"))
        assertEquals("…",clean.forReader("—"))
        val f=frame("Voice — unchanged",listOf(Exchange("a","mine — too",words)),"and — this")
        assertEquals(words,f.pairs.single().answer)
        assertTrue(f.body().contains(words))
        assertEquals("and — this",f.fresh)
    }
    // A dash against a quotation mark used to leave a comma inside an opening quote (“, and) or close up a
    // straight quote that opens the next words (phrase"home).
    @Test fun aDashBesideAQuoteKeepsTheQuoteReadable(){
        assertEquals("“and that was that,” she said.",clean.forReader("“—and that was that,” she said."))
        assertEquals("He said \"and that was that.\"",clean.forReader("He said \"—and that was that.\""))
        assertEquals("That old phrase, \"home is where\", came back.",clean.forReader("That old phrase—\"home is where\"—came back."))
        // A closing quote still stays against its word, and curly quotes read as before.
        assertEquals("“I thought” she said.",clean.forReader("“I thought—” she said."))
        assertEquals("\"I thought\" she said.",clean.forReader("\"I thought—\" she said."))
        assertEquals("\"I thought\", and then nothing.",clean.forReader("\"I thought\"—and then nothing."))
        assertEquals("He paused, “not yet.”",clean.forReader("He paused—“not yet.”"))
        assertEquals("One word (enough) and no more.",clean.forReader("One word (—enough) and no more."))
    }
    @Test fun emphasisIsLocalAndCodeRemainsLiteral(){
        val r=ReplySettings()
        val source="*done*. **Very** good. ***Yes!***"
        val view=r.displayReply(source)
        assertEquals("done. Very good. Yes!",view.text)
        assertEquals(3,view.spanStyles.size)
        assertEquals("• First\n• Second",r.forReader("* First\n* **Second**"))
        assertEquals("2 * 3, 4*5, *.kt and `*x*`",r.forReader("2 * 3, 4*5, *.kt and `*x*`"))
        assertEquals("An *asterisk*",r.forReader("An \\*asterisk\\*"))
        assertEquals("2 times 3",speechText("2 * 3"))
        assertEquals("done.",speechText("*done*."))
        assertEquals(source,frame("Voice",listOf(Exchange("1","Go",source)),"next").pairs.single().answer)
    }
    @Test fun emphasisAcrossStreamingBoundaries(){
        val r=ReplySettings()
        var raw=""
        for(delta in listOf("*","do","ne","*","."," **","N","ext.","*","*")){
            raw+=delta
            assertFalse(r.displayReply(raw,true).text.contains("*"))
        }
        val phrases=mutableListOf<String>()
        val p=Phraser{speechText(r.forReader(it)).takeIf{it.isNotEmpty()}?.let{v->phrases+=v}}
        "**Done.** *And done again*.".forEachIndexed{i,c->p.push(c.toString(),i.toLong())}
        p.finish()
        assertEquals(listOf("Done.","And done again."),phrases)
    }
    @Test fun autoLeavesSimpleGreetingsAlone(){
        val b=LetterBook("a","Own voice",emptyList(),0,listOf("Own voice"))
        for(hello in listOf("hi","Hi, Tally!","hey","HELLO.","Good morning","Good night, Tally.")){
            val f=conversation(b,hello,false)
            val p=chooseStyle(b,f,LengthMode.AUTO)
            assertEquals(Pace.FREE,p.pace)
            assertEquals(hello,f.withCue(p.pace.cue).fresh)
        }
    }
}
