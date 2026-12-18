package org.wholemachine.tally
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
class TrialTests {
    private val saved="You are Tally. Private marker: lantern ledger 41."
    private val draft="You are June. Answer in one plain line."
    private val a=Exchange("a","The lantern garden needs a winter plan.","We said we’d wait for the first frost.",posted=1_734_000_000_000L)
    private val b=Exchange("b","My sister wants a reading corner.","Put it by the window.",posted=1_734_100_000_000L)
    private val c=Exchange("c","What should the nurse read?","Something short enough to finish on the way home.",posted=1_734_200_000_000L)
    private val book=LetterBook("p",saved,listOf(a,b,c),1L,listOf(saved),draft="An unsent draft in chat",
        memory=MemoryProfile(enabled=true,recent=4))
    private val test="Should the shop keep a cat?"
    private fun sent(f:Frame)=f.messages().map{it.jsonObject.getValue("role").jsonPrimitive.content to it.jsonObject.getValue("content").jsonPrimitive.content}
    private fun bare(f:Frame)=f.recalled.isEmpty() && f.archiveNote.isEmpty() && f.webInstruction.isEmpty() && f.dateline.isEmpty() &&
        f.jpeg==null && !f.jsonOnly && f.webRefs.isEmpty() && f.recordingRefs.isEmpty()

    @Test fun onlyTheDraftAndTheOneLetter(){
        val f=trialFrame(book,draft,"b","",false)!!
        assertEquals(listOf("system" to draft,"user" to b.user),sent(f))
        assertTrue(f.pairs.isEmpty() && bare(f))
        for(r in listOf(ModelRoute(),ModelRoute(ModelHost.OPENAI),ModelRoute(ModelHost.CLAUDE),ModelRoute(ModelHost.GEMINI),ModelRoute(ModelHost.DEEPSEEK))){
            val body=f.envelope(r)
            for(s in listOf(draft,b.user))assertTrue(r.host.label+" lacks "+s,body.contains(s))
            for(s in listOf("lantern ledger","lantern garden","first frost","by the window","nurse","way home","An unsent draft"))
                assertFalse(r.host.label+" leaks "+s,body.contains(s))
        }
        // A test letter typed on the page, with nothing from the book.
        val typed=trialFrame(book,draft,null,test,false)!!
        assertEquals(listOf("system" to draft,"user" to test),sent(typed))
        assertTrue(typed.pairs.isEmpty() && bare(typed))
    }

    @Test fun withTheLettersBeforeIt(){
        // A past letter: what preceded it, never its own reply or anything later.
        val f=trialFrame(book,draft,"c","",true)!!
        assertEquals(listOf("system" to draft,"user" to a.user,"assistant" to a.answer,"user" to b.user,"assistant" to b.answer,"user" to c.user),sent(f))
        assertTrue(bare(f))
        assertFalse(f.body().contains("way home") || f.body().contains("lantern ledger"))
        assertEquals(listOf("system" to draft,"user" to a.user),sent(trialFrame(book,draft,"a","",true)!!))
        // A test letter stands after everything in the book.
        val typed=trialFrame(book,draft,null,test,true)!!
        assertEquals(listOf(a,b,c),typed.pairs)
        assertEquals("user" to test,sent(typed).last())
        // With the saved prompt as the draft it is the request a real send builds, less recall.
        assertEquals(conversation(book,test,false),trialFrame(book,saved,null,test,true))
        // Tally's own letters ride along as they do in chat. Excluded and set-aside exchanges stay out.
        val first=Exchange("o","",answer="Thinking of the shelves.",outgoing=true,posted=5L)
        val mixed=book.copy(letters=listOf(a,first,b,Exchange("x","A hidden orchard.","Kept between us."),
            Exchange("y","A set-aside comet.",abandoned=true),c),memory=MemoryProfile(marks=mapOf("x" to Marking.EXCLUDE)))
        val g=trialPlan(mixed,draft,"c","",true)!!
        assertEquals(listOf("system" to draft,"user" to a.user,"assistant" to a.answer+"\n\nThinking of the shelves.","user" to b.user,
            "assistant" to b.answer,"user" to c.user),sent(g.frame))
        assertEquals(2,g.before)
        assertEquals(c,g.source)
        assertEquals(c.user,g.letter)
    }

    @Test fun noRecallAndOnlyTheLastFew(){
        val many=(1..12).map{Exchange("e$it","ask $it about lantern garden winter","reply $it about lantern garden winter",posted=it.toLong())}
        val long=book.copy(letters=many)
        val letter="How should the lantern garden handle winter?"
        // The real builder would bring back older letters here.
        assertTrue(conversation(long.copy(prompt=draft),letter,true).recalled.isNotEmpty())
        val f=trialFrame(long,draft,null,letter,true)!!
        assertEquals(many.takeLast(TRIAL_BEFORE),f.pairs)
        assertEquals(12-TRIAL_BEFORE,f.omitted)
        assertTrue(bare(f))
        assertEquals(2+2*TRIAL_BEFORE,sent(f).size)
        // Before the ninth letter: the six that preceded it.
        assertEquals(many.subList(2,8),trialFrame(long,draft,"e9","",true)!!.pairs)
        assertEquals(TRIAL_BEFORE,trialPlan(long,draft,"e9","",true)!!.before)
        assertTrue(trialFrame(long,draft,"e9","",false)!!.pairs.isEmpty())
    }

    @Test fun lettersOffered(){
        val quiet=Exchange("q","Good night, then.",pause=Pause(Move.QUIET,Basis.CLOSING,1))
        val list=listOf(a,Exchange("x","A hidden orchard.","Kept between us."),Exchange("xo","",answer="About that orchard.",outgoing=true),
            Exchange("y","A set-aside comet.",abandoned=true),Exchange("ph","The dock.","Lovely light.",photo="abc"),
            Exchange("po","","A bright kitchen.",photo="abc"),Exchange("o","",answer="Thinking of the shelves.",outgoing=true),b,quiet,Exchange("w","Are you there?"))
        val some=book.copy(letters=list,memory=MemoryProfile(marks=mapOf("x" to Marking.EXCLUDE)))
        assertEquals(listOf("w","q","b","a"),trialLetters(some).map{it.id})
        for(id in listOf("x","xo","y","ph","po","o","nope"))assertNull(id,trialFrame(some,draft,id,"",false))
        // An unanswered letter can be tried. It has no reply to compare.
        val p=trialPlan(some,draft,"q","",false)!!
        assertEquals(listOf("system" to draft,"user" to "Good night, then."),sent(p.frame))
        assertNull(p.source?.answer)
        val many=(1..40).map{Exchange("e$it","letter $it","reply $it",posted=it.toLong())}
        val shown=trialLetters(book.copy(letters=many))
        assertEquals(TRIAL_LIST,shown.size)
        assertEquals("e40",shown.first().id)
        assertEquals("e11",shown.last().id)
        assertNull(trialFrame(book.copy(letters=many),draft,"e10","",false))
        // Nothing to send without a prompt and a letter of ordinary size.
        assertNull(trialFrame(book,draft,null," ",false))
        assertNull(trialFrame(book," ","b","",false))
        assertNull(trialFrame(book,"p".repeat(MAX_PROMPT+1),"b","",false))
        assertNull(trialFrame(book,draft,null,"x".repeat(MAX_LETTER+1),true))
        assertNotNull(trialFrame(book,draft,null,"x".repeat(MAX_LETTER),false))
        assertTrue(trialLetters(book.copy(letters=emptyList())).isEmpty())
    }

    // Reply length and dates on letters change real requests, never a trial: the letter goes as written.
    @Test fun noLengthCueOrDateLine(){
        val letters=listOf(b.user,"thanks","Walk me through the trade-offs of a reading corner. What does it cost? Who would use it?")
        for(mode in LengthMode.entries){
            val styled=book.copy(replies=ReplySettings(mode,dateline=true))
            for(letter in letters)for(context in listOf(false,true)){
                val p=trialPlan(styled,draft,null,letter,context)!!
                assertEquals(mode.name,"user" to letter,sent(p.frame).last())
                assertTrue(mode.name,bare(p.frame) && !p.carried)
            }
            assertEquals(listOf("system" to draft,"user" to b.user),sent(trialPlan(styled,draft,"b","",false)!!.frame))
        }
        // An earlier "keep your answers short" goes as an ordinary letter among those before it, with no cue on the new one.
        val asked=Exchange("s","From now on, keep your answers short.","Understood.",posted=2L)
        val brief=book.copy(letters=listOf(asked,a,b,c),replies=ReplySettings(LengthMode.BRIEF))
        val p=trialPlan(brief,saved,"c","",true)!!
        assertEquals(listOf(asked,a,b),p.frame.pairs)
        assertEquals("user" to c.user,sent(p.frame).last())
        assertEquals(listOf("system" to saved,"user" to c.user),sent(trialPlan(brief,saved,"c","",false)!!.frame))
    }

    // The same prompt, letter and switch make the same request, so Try again goes without a second confirmation.
    // Anything that changes what is sent asks again.
    @Test fun sameRequestSameFrame(){
        val f=trialFrame(book,draft,"b","",true)!!
        assertEquals(f,trialFrame(book.copy(draft="Another chat draft"),draft,"b","",true))
        assertEquals(f,trialFrame(book.copy(replies=ReplySettings(LengthMode.DETAILED,removeEmDashes=true)),draft,"b","",true))
        assertNotEquals(f,trialFrame(book,draft+" Be brief.","b","",true))
        assertNotEquals(f,trialFrame(book,draft,"c","",true))
        assertNotEquals(f,trialFrame(book,draft,"b","",false))
        assertNotEquals(trialFrame(book,draft,null,test,false),trialFrame(book,draft,null,test+"?",false))
    }

    // An unanswered letter goes with the next one in chat. A trial with the letters before it does the same
    // under the saved prompt, says so, and never does it otherwise.
    @Test fun anUnansweredLetterBeforeIt(){
        val quiet=Exchange("q","One thought before I sleep.",pause=Pause(Move.QUIET,Basis.CLOSING,1))
        val waiting=book.copy(letters=listOf(a,quiet))
        val p=trialPlan(waiting,saved,null,test,true)!!
        assertTrue(p.carried)
        assertEquals(1,p.before)
        assertEquals(listOf("system" to saved,"user" to a.user,"assistant" to a.answer,"user" to quiet.user+"\n\n"+test),sent(p.frame))
        assertTrue(trialReview(ModelRoute(),p).contains("An unanswered letter of yours goes with it"))
        assertTrue(trialSent(p).endsWith("An unanswered letter of yours went with it."))
        assertFalse(trialPlan(waiting,saved,null,test,false)!!.carried)
        val changed=trialPlan(waiting,draft,null,test,true)!!
        assertFalse(changed.carried)
        assertEquals("user" to test,sent(changed.frame).last())
    }

    // The page's lines before Try it say what goes as the dialog does. A letter left quiet, or one waiting for a
    // letter by post, rides along with the unchanged voice: the page names it and never says "nothing else".
    @Test fun thePageNamesAnUnansweredLetter(){
        val quiet=Exchange("q","One thought before I sleep.",pause=Pause(Move.QUIET,Basis.CLOSING,1))
        val alone=trialPlan(book.copy(letters=listOf(quiet)),saved,null,test,true)!!
        assertTrue(alone.carried && alone.before==0)
        assertEquals("user" to quiet.user+"\n\n"+test,sent(alone.frame).last())
        assertEquals("The draft prompt, this letter and an unanswered letter of yours that goes with it will be sent.",trialAbout(alone))
        assertEquals("On: nothing comes before this letter, but an unanswered letter of yours goes with it, as it would in chat.",trialSwitch(alone))
        assertEquals("Sent with the draft prompt. An unanswered letter of yours went with it.",trialSent(alone))
        val post=Exchange("l","Take your time with this one.",pause=Pause(Move.LATER,Basis.LETTER,1,due=2))
        val one=trialPlan(book.copy(letters=listOf(a,post)),saved,null,test,true)!!
        assertTrue(one.carried && one.before==1)
        assertEquals("The draft prompt, this letter and the exchange before it will be sent. An unanswered letter of yours goes with it.",trialAbout(one))
        assertEquals("On: the exchange before this letter goes too, built as for a real reply. No recalled letters, web results, records or date line. "+
            "An unanswered letter of yours goes with it.",trialSwitch(one))
        for(p in listOf(alone,one))assertFalse(trialAbout(p).contains("nothing else") || trialSwitch(p).contains("Only the draft prompt and the letter"))
        // Nothing rides along: the lines are as they were.
        val bare=trialPlan(book,draft,"b","",false)!!
        assertEquals("The draft prompt and this letter will be sent, and nothing else.",trialAbout(bare))
        val first=trialPlan(book,draft,"a","",true)!!
        assertEquals("On, but nothing comes before this letter. Only the draft prompt and the letter are sent.",trialSwitch(first))
        assertEquals("The draft prompt and this letter will be sent, and nothing else.",trialAbout(first))
        val two=trialPlan(book,draft,"c","",true)!!
        assertEquals("The draft prompt, this letter and the 2 exchanges before it will be sent.",trialAbout(two))
        assertEquals("On: the 2 exchanges before this letter go too, built as for a real reply. No recalled letters, web results, records or date line.",trialSwitch(two))
        // A changed draft is a new revision: the letter left quiet under the saved one stays behind, and the page says so.
        assertEquals("The draft prompt and this letter will be sent, and nothing else.",trialAbout(trialPlan(book.copy(letters=listOf(quiet)),draft,null,test,true)!!))
    }

    @Test fun whatThePageSays(){
        val one=trialPlan(book,draft,"b","",false)!!
        assertEquals("Refuseless · "+MODEL+" receives the draft prompt and this letter. One paid request. The reply isn’t saved.",trialReview(ModelRoute(),one))
        assertEquals("Sent with the draft prompt alone.",trialSent(one))
        val two=trialPlan(book,draft,"b","",true)!!
        assertEquals("OpenAI · gpt-6.3-astra receives the draft prompt and this letter and the letter before it with its reply. One paid request. The reply isn’t saved.",
            trialReview(ModelRoute(ModelHost.OPENAI),two))
        assertEquals("Sent with the draft prompt and the exchange before it.",trialSent(two))
        val three=trialPlan(book,draft,"c","",true)!!
        assertEquals("Refuseless · "+MODEL+" receives the draft prompt and this letter and the 2 letters before it with their replies. One paid request. The reply isn’t saved.",
            trialReview(ModelRoute(),three))
        assertEquals("Sent with the draft prompt and the 2 exchanges before it.",trialSent(three))
        assertEquals("api.example.com · m receives the draft prompt and this letter. One paid request. The reply isn’t saved.",
            trialReview(ModelRoute(ModelHost.CUSTOM,"m","https://api.example.com/v1"),one))
        // A trial saves nothing, so the wire's "your message is saved" comes off.
        assertEquals("The provider timed out.",trialFailure(rejection(504,"Refuseless"),false,"Refuseless"))
        assertEquals("The request stopped (HTTP 418).",trialFailure(rejection(418),false,"Refuseless"))
        assertEquals("Refuseless rejected the key. Replace it in settings, then retry.",trialFailure(rejection(401,"Refuseless"),false,"Refuseless"))
        assertEquals("The connection timed out. Try again.",trialFailure(java.net.SocketTimeoutException(),false,"Refuseless"))
        assertEquals("Couldn’t reach Refuseless. Check the network and try again.",trialFailure(java.net.UnknownHostException("api"),false,"Refuseless"))
        assertEquals("The trial didn’t finish. Try again.",trialFailure(IllegalStateException(),false,"Refuseless"))
        assertEquals("Stopped. A request that was already sent may still be billed.",trialFailure(RequestIssue("Reply stopped."),true,"Refuseless"))
    }

    // Whatever is on the tape, a trial is the draft, then user and assistant in strict turn, ending on the chosen
    // letter, with at most TRIAL_BEFORE exchanges and none from that letter on.
    @Test fun trialsAlwaysAlternate(){
        for(seed in 1..200){
            val rng=kotlin.random.Random(seed)
            val letters=mutableListOf<Exchange>()
            repeat(rng.nextInt(0,24)){i->
                val id="t$i"
                letters+=when(rng.nextInt(10)){
                    0->Exchange(id,"",answer="unprompted $i",outgoing=true)
                    1->Exchange(id,"set aside $i",abandoned=true)
                    2->Exchange(id,"quiet $i",pause=Pause(Move.QUIET,Basis.CLOSING,1))
                    3->Exchange(id,"no reply $i",pause=Pause(Move.QUIET,Basis.REQUEST,1))
                    4->Exchange(id,"pictured $i","seen $i",photo="abc")
                    else->Exchange(id,"ask $i about lantern garden winter",answer="reply $i about lantern garden winter")
                }
            }
            if(rng.nextBoolean())letters+=Exchange("pending","hello")
            val marks=letters.filter{it.answer!=null && rng.nextInt(8)==0}.associate{it.id to Marking.EXCLUDE}
            val some=LetterBook("b",saved,letters,0,listOf(saved),memory=MemoryProfile(enabled=rng.nextBoolean(),recent=4,marks=marks),
                replies=ReplySettings(LengthMode.entries[rng.nextInt(LengthMode.entries.size)],dateline=rng.nextBoolean()))
            val offered=trialLetters(some)
            assertTrue("seed $seed",offered.none{it.abandoned || it.outgoing || it.photo!=null || marks[it.id]==Marking.EXCLUDE})
            for(prompt in listOf(saved,draft))for(context in listOf(false,true))for(past in offered.map{it.id}+listOf(null)){
                val p=trialPlan(some,prompt,past,"hello lantern garden winter",context)!!
                val all=sent(p.frame)
                val label="seed $seed $past $context"
                assertEquals(label,"system" to prompt,all.first())
                val turns=all.drop(1)
                assertTrue(label,turns.size%2==1 && bare(p.frame))
                turns.forEachIndexed{i,(role,words)->
                    assertEquals(label+" turn $i",if(i%2==0)"user" else "assistant",role)
                    assertTrue(label+" turn $i is empty",words.isNotBlank())
                }
                assertTrue(label,turns.last().second.endsWith(p.letter))
                // A letter left unanswered at the owner's request can be the one tried. It never rides along with another.
                assertTrue(label,turns.none{"set aside" in it.second} && turns.dropLast(1).none{"no reply" in it.second})
                assertEquals(label,"no reply" in p.letter,"no reply" in turns.last().second)
                assertTrue(label,p.before<=TRIAL_BEFORE && p.before==p.frame.pairs.count{!it.outgoing})
                if(!context)assertEquals(label,listOf(p.letter),turns.map{it.second})
                val at=if(past==null)letters.size else letters.indexOfFirst{it.id==past}
                assertTrue(label,p.frame.pairs.all{e->letters.indexOfFirst{it.id==e.id}<at && marks[e.id]!=Marking.EXCLUDE})
            }
        }
    }
}
