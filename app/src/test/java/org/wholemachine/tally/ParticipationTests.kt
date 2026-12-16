package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ParticipationTests {
    private val profile=LetterBook("a","Remember the river.",emptyList(),0,listOf("Remember the river."),
        replies=ReplySettings(chooseTurn=true))
    private val quiet=Pause(Move.QUIET,Basis.CLOSING,10000)
    private val waiting=Pause(Move.WAIT,Basis.MORE,10000,25000,true)
    private fun unanswered(id:String,p:Pause=quiet)=Exchange(id,"part $id",pause=p)
    @Test fun upgradesAndSwitches(){
        val legacy=ReplySettings.read("DETAILED|OBSERVE|95|750|false|false|MANUAL")
        assertFalse(legacy.chooseTurn)
        assertFalse(legacy.checkTurn)
        assertEquals(MessageTiming.MANUAL,legacy.timing)
        assertEquals(ReviewMode.OBSERVE,legacy.review)
        val opt=legacy.copy(chooseTurn=true,checkTurn=true)
        assertEquals(opt,ReplySettings.read(opt.packed))
        assertEquals(TurnPath.NORMAL,turnPath(profile.copy(replies=legacy),"That's settled."))
        assertEquals(TurnPath.NORMAL,turnPath(profile,"More coming.",enabled=false))
        assertEquals(TurnPath.NORMAL,turnPath(profile,"Part two.",photo=true))
    }
    @Test fun clearRequestsAvoidAnExtraDecision(){
        for(text in listOf("What's the time?","Is there any room","Please answer now","Show me the clock.",
            "A password is private","Tell me more","How does it work","I meant 3. Why?")) {
            assertEquals(text,TurnPath.NORMAL,turnPath(profile,text))
        }
        assertEquals(TurnPath.ASK,turnPath(profile,"That’s plenty. Good night."))
        assertEquals(TurnPath.ASK,turnPath(profile,"Hang on, the other part is coming."))
        assertEquals(TurnPath.REQUESTED_QUIET,turnPath(profile,"No reply needed."))
        assertEquals(TurnPath.REQUESTED_QUIET,turnPath(profile,"No response required."))
        assertEquals(TurnPath.ASK,turnPath(profile,"No response"))
        assertEquals(TurnPath.REQUESTED_QUIET,turnPath(profile,"Please don’t reply yet!"))
        assertNotEquals(TurnPath.REQUESTED_QUIET,turnPath(profile,"The title is “No reply needed.”"))
        assertNotEquals(TurnPath.REQUESTED_QUIET,turnPath(profile,"No reply needed. Should I leave?"))
    }
    @Test fun boundedAndStrictDecisions(){
        assertEquals(quiet,parsePause("""{"action":"quiet","reason":"closing"}""",10000))
        assertEquals(waiting.copy(checked=false),parsePause("""{"action":"wait","reason":"more","seconds":15}""",10000))
        for(s in listOf("""{"action":"wait","reason":"more","seconds":700}""",
            """{"action":"wait","reason":"more","seconds":"30"}""",
            """{"action":"quiet","reason":"anger"}""","""{"action":"end"}""",
            """{"action":"quiet","reason":"space","command":"lock"}""",
            """{"action":"reply"}""","a regular message","{}"))assertNull(parsePause(s,10000))
        assertEquals(waiting,Pause.read(waiting.packed))
        assertNull(Pause.read("broken"))
        assertNull(Pause.read(waiting.copy(due=1).packed))
    }
    @Test fun twoHoldsForceAnAnswerButRespectASpecificRequest(){
        val b=profile.copy(letters=listOf(unanswered("1"),unanswered("2"),Exchange("3","another")))
        assertEquals(TurnPath.NORMAL,turnPath(b,"There's more."))
        assertEquals(TurnPath.REQUESTED_QUIET,turnPath(b,"No need to reply"))
        assertEquals("3",b.pending!!.id)
        assertNull(profile.copy(letters=listOf(unanswered("q"))).pending)
    }
    @Test fun aHeldTurnDoesNotInventSpeechOrMetadata(){
        val b=profile.copy(letters=listOf(Exchange("x","One","Two"),unanswered("a"),unanswered("b",waiting),Exchange("c","final")))
        val next=conversation(b,"final",true)
        assertEquals("part a\n\npart b\n\nfinal",next.fresh)
        val words=Json.parseToJsonElement(next.body()).jsonObject.getValue("messages").jsonArray
        assertEquals(4,words.size)
        assertEquals(profile.prompt,words.first().jsonObject.getValue("content").jsonPrimitive.content)
        assertFalse(next.body().contains("WAIT"))
        val after=b.copy(letters=b.letters.dropLast(1)+Exchange("c","final","Got it."))
        assertEquals(next.fresh,conversation(after,"Next.",true).pairs.last().user)
        assertEquals("final",after.letters.last().user)
        assertEquals("Next.",conversation(after,"Next.",true).fresh)
    }
    @Test fun neverReplaysLocalOptOutOrEarlierPromptGeneration(){
        val local=unanswered("private",quiet.copy(basis=Basis.REQUEST))
        val b=profile.copy(letters=listOf(local))
        assertEquals("Go on",conversation(b,"Go on",true).fresh)
        assertFalse(timingEvidence(b,"Next").values.contains(local.user))
        val c=profile.copy(letters=listOf(unanswered("different").copy(generation=0)))
        assertEquals("Go on",conversation(c,"Go on",true).fresh)
        assertEquals("Go on",conversation(b,"Go on",true,jpeg="pic").fresh)
        val huge="z".repeat(MAX_LETTER)
        assertEquals(huge,conversation(c,huge,true).fresh)
    }
    @Test fun timingPassIsDistinctAndBounded(){
        val b=profile.copy(letters=(1..6).map{Exchange("p"+it,"question "+it,"answer "+it)}+
            listOf(Exchange("ph","image","sun",photo="x"),Exchange("secret","password","no"),Exchange("pending","new")))
        val state=timingEvidence(b,"new")
        assertEquals(5,state.size)
        assertTrue("question 6" in state.values)
        assertFalse("question 1" in state.values)
        val f=timingFrame(b,state)
        assertTrue(f.jsonOnly && f.limit<=128)
        assertNull(f.jpeg)
        assertTrue(f.body().contains("Remember the river."))
        assertFalse(f.body().contains("password"))
        assertFalse(f.body().contains("image_url"))
        assertFalse(conversation(b,"new",true).body().contains("Choose the next conversational action"))
    }
}
