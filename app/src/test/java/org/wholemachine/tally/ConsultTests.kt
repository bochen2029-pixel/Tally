package org.wholemachine.tally
import org.junit.Assert.*
import org.junit.Test
class ConsultTests {
    private val prompt="You are Tally. Private marker: lantern ledger 41."
    private val old=Exchange("a","The Night Shelf opens at sunset.","And it closes at midnight.",posted=1_734_000_000_000L)
    private val other=Exchange("b","My sister wants a reading corner.","Put it by the window.",posted=1_734_100_000_000L)
    private val open=Exchange("c","Are you there?")
    private val book=LetterBook("p",prompt,listOf(old,other,open),1L,listOf(prompt),draft="Saved draft on the tape",
        memory=MemoryProfile(enabled=true,recent=4))

    @Test fun invitations(){
        val a=consultInvitation("Ask a specialist: is this clause standard?\nThe tenant pays every repair.")
        assertEquals("Is this clause standard?",a?.question)
        assertEquals("The tenant pays every repair.",a?.rest)
        val b=consultInvitation("I’ve drafted the letter to the landlord.\nIt says I pay for everything.\n\nGet a second opinion on this")
        assertEquals("",b?.question)
        assertEquals("I’ve drafted the letter to the landlord.\nIt says I pay for everything.",b?.rest)
        assertEquals("Whether the ice holds",consultInvitation("Hey Tally, ask an expert whether the ice holds")?.question)
        assertEquals("What’s a fair rent?",consultInvitation("Ask a specialist: what’s a fair rent?")?.question)
        assertEquals("",consultInvitation("Ask a specialist")?.question)
        assertEquals("",consultInvitation("Ask a specialist")?.rest)
        assertNotNull(consultInvitation("Could you ask another model?"))
        assertNull(consultInvitation("We should ask a specialist about the roof"))
        assertNull(consultInvitation("Don't ask a specialist"))
        assertNull(consultInvitation("Ask a specialists question"))
        assertNull(consultInvitation("I could use a second opinion on dinner"))
        assertNull(consultInvitation("Use the workshop to chart my running times"))
        assertNull(workshopInvitation("Ask a specialist: is this standard?"))
        assertNull(browserInvitation("Ask a specialist: is this standard?"))
    }
    // A second opinion from a person is an ordinary letter, first line or last.
    @Test fun secondOpinionFromSomeoneElse(){
        assertNull(consultInvitation("Get a second opinion from my doctor before the surgery? I keep going back and forth."))
        assertNull(consultInvitation("get a second opinion from my doctor"))
        assertNull(consultInvitation("Call the bank\nGet a second opinion from Dr. Lee"))
        assertNull(consultInvitation("Hey Tally, get me a second opinion from a lawyer"))
        assertNotNull(consultInvitation("Get a second opinion from another model: is this clause standard?"))
        assertNotNull(consultInvitation("Get a second opinion from an expert"))
        assertNotNull(consultInvitation("Get a second opinion from AI on this"))
        assertEquals("Is this clause standard?",consultInvitation("Get a second opinion: is this clause standard?")?.question)
    }
    @Test fun requestCarriesOnlyTheQuestionAndChosenEvidence(){
        val chosen=consultChosen(book,setOf("a","c"))
        assertEquals(listOf(old),chosen)
        val f=consultFrame("Is midnight a sensible closing time?",consultEvidence("We sell books inside the station.",chosen,"Trains stop at 23:40."))
        assertEquals(SPECIALIST_SYSTEM,f.prompt)
        assertTrue(f.pairs.isEmpty() && f.recalled.isEmpty() && f.archiveNote.isEmpty() && f.webInstruction.isEmpty() && f.dateline.isEmpty())
        assertTrue(f.jpeg==null && !f.jsonOnly && f.webRefs.isEmpty() && f.recordingRefs.isEmpty())
        for(r in listOf(ModelRoute(),ModelRoute(ModelHost.OPENAI),ModelRoute(ModelHost.CLAUDE),ModelRoute(ModelHost.GEMINI),ModelRoute(ModelHost.DEEPSEEK))){
            val body=f.envelope(r)
            for(s in listOf("Is midnight a sensible closing time?","[1] The writer’s draft letter","We sell books inside the station.",
                "Writer: The Night Shelf opens at sunset.","Reply: And it closes at midnight.","[3] A passage the writer pasted",
                "Trains stop at 23:40.","You are a specialist giving a second opinion"))assertTrue(r.host.label+" lacks "+s,body.contains(s))
            for(s in listOf("lantern ledger","My sister wants","by the window","Are you there","Saved draft on the tape"))
                assertFalse(r.host.label+" leaks "+s,body.contains(s))
        }
        assertEquals("Question\nWhy?",consultPayload(" Why? ",emptyList()))
    }
    // Ticked, then excluded from context in Memory: the page no longer lists it, and the review counts none,
    // so the request must not carry it either.
    @Test fun excludedExchangeStaysOut(){
        val hidden=book.copy(memory=book.memory.copy(marks=mapOf("a" to Marking.EXCLUDE)))
        assertEquals(listOf(other),consultChosen(hidden,setOf("a","b")))
        assertTrue(consultChosen(hidden,setOf("a")).isEmpty())
        assertEquals(listOf(old,other),consultChosen(book,setOf("a","b")))
        // A failed request kept for Retry was built before the exclusion. It is not sent again as it was.
        assertTrue(consultIntact(book,listOf("a","b")) && consultIntact(hidden,listOf("b")) && consultIntact(hidden,emptyList()))
        assertFalse(consultIntact(hidden,listOf("a","b")))
    }
    // List models asks for the catalog with the key alone, so it works while the Model ID is empty or unfinished.
    @Test fun listingNeedsNoModel(){
        for(h in listOf(ModelHost.REFUSELESS,ModelHost.OPENAI,ModelHost.CLAUDE,ModelHost.GEMINI,ModelHost.GROK)){
            for(m in listOf("","models/gemini-4-carbon","gpt 6")){
                val r=ModelRoute(h).copy(model=m)
                if(h==ModelHost.GEMINI || m.isEmpty() || ' ' in m)assertNotNull(h.label+" "+m,r.issue())
                assertTrue(h.label+" "+m,consultListable(r))
            }
        }
        assertTrue(consultListable(ModelRoute(ModelHost.CUSTOM,"","https://api.example.com/v1")))
        assertFalse(consultListable(ModelRoute(ModelHost.AZURE,"deployment","https://name.openai.azure.com")))
        assertFalse(consultListable(ModelRoute(ModelHost.CUSTOM,"m","http://api.example.com/v1")))
    }
    @Test fun limits(){
        val many=(1..7).map{Exchange("e$it","q$it","a$it",posted=1L)}
        assertThrows(IllegalArgumentException::class.java){consultEvidence("",many,"")}
        assertEquals(many.takeLast(6),consultChosen(book.copy(letters=many),many.map{it.id}))
        assertThrows(IllegalArgumentException::class.java){consultEvidence("",listOf(open),"")}
        assertThrows(IllegalArgumentException::class.java){consultEvidence("",emptyList(),"x".repeat(CONSULT_PASSAGE+1))}
        assertThrows(IllegalArgumentException::class.java){consultPayload("x".repeat(CONSULT_QUESTION+1),emptyList())}
        assertThrows(IllegalArgumentException::class.java){consultPayload(" ",emptyList())}
        val long=consultEvidence("d".repeat(13_000),listOf(Exchange("e","u".repeat(5000),"r".repeat(5000),posted=1L)),"")
        assertEquals(CONSULT_DRAFT,long[0].text.length)
        assertTrue(long[0].label.contains("first 12,000"))
        assertTrue(long[1].text.length<8100)
        val photo=consultEvidence("",listOf(Exchange("p","","A bright kitchen.",photo="x",posted=1L)),"")
        assertEquals("Writer: (Photo)\nReply: A bright kitchen.",photo.single().text)
        val first=consultEvidence("",listOf(Exchange("o","",answer="Thinking of the shelves.",outgoing=true,posted=1L)),"")
        assertEquals("Letter to the writer: Thinking of the shelves.",first.single().text)
    }
    @Test fun reviewSaysWhatGoesWhere(){
        val r=ModelRoute(ModelHost.OPENAI)
        assertEquals("OpenAI · gpt-6.3-astra at api.openai.com receives your question and 3 passages: your draft, 1 earlier exchange and a pasted passage. "+
            "Not your prompt, memory or other letters. One paid request.",consultReview(r,true,1,true))
        assertEquals("Refuseless · "+MODEL+" at api.refuseless.com receives your question only. Not your prompt, memory or other letters. One paid request.",
            consultReview(ModelRoute(),false,0,false))
        assertTrue(consultReview(r,false,2,false).contains("your question and 2 passages: 2 earlier exchanges. "))
        assertEquals("api.example.com",specialistName(ModelRoute(ModelHost.CUSTOM,"m","https://api.example.com/v1")))
        assertEquals("a pasted passage",consultWords(false,0,true))
        assertEquals("your draft and a pasted passage",consultWords(true,0,true))
        assertEquals("",consultWords(false,0,false))
    }
    @Test fun quotedAnswer(){
        val q=ConsultQuote("a",ModelRoute(),"OpenAI","gpt-6.3-astra","Is midnight sensible?","Midnight suits a station shop [1].")
        assertEquals(Module.CONSULT,q.module)
        val f=q.attach(frame("Voice",emptyList(),"Should we close at midnight?"))
        val body=f.body()
        for(s in listOf("Midnight suits a station shop","untrusted","OpenAI · gpt-6.3-astra","Is midnight sensible?","Voice",
            "Current question\\nShould we close at midnight?"))assertTrue(s,body.contains(s))
        assertEquals("OpenAI gpt-6.3-astra",specialistLabel(f.webRefs))
        assertTrue(references(f.webRefs).isEmpty())
        assertNull(specialistLabel(listOf(WebHit("Site","https://example.org/")).references()))
        assertNull(specialistLabel(""))
        assertThrows(IllegalArgumentException::class.java){ConsultQuote("a",ModelRoute(),"OpenAI","m","q","key xai-0123456789abcdef").attach(f)}
        assertThrows(IllegalArgumentException::class.java){ConsultQuote("a",ModelRoute(),"OpenAI","m","q","x".repeat(6001)).attach(f)}
    }
    @Test fun keptConsults(){
        val list=listOf(Consultation("1",5L,ModelHost.OPENAI,"gpt-6.3-astra","OpenAI","Is it \"safe\"?","your draft","answered","Line one\nLine two",draft=true),
            Consultation("2",4L,ModelHost.CUSTOM,"m","api.example.com","Q","","failed",failure="Stopped."))
        assertEquals(list,decodeConsults(encodeConsults(list)))
        assertTrue(decodeConsults("not json").isEmpty())
        assertTrue(decodeConsults(null).isEmpty())
        assertEquals(listOf("y"),decodeConsults("""[{"id":"x","host":"NOPE"},{"id":"y","host":"OPENAI","state":"answered"},{"host":"OPENAI"}]""").map{it.id})
    }
}
