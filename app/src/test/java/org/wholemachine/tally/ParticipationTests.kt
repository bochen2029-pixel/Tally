package org.wholemachine.tally

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executor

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
    // A failed try the writer set aside between two unanswered letters used to reset the count, so a third
    // could be left unanswered and the first never went along with anything.
    @Test fun aLetterSetAsideBetweenTwoUnansweredOnesStillForcesAnAnswer(){
        val aside=Exchange("x","a failed try",failure="Offline.",abandoned=true)
        val b=profile.copy(letters=listOf(unanswered("1"),aside,unanswered("2"),Exchange("3","another")))
        assertEquals(TurnPath.NORMAL,turnPath(b,"There's more."))
        assertEquals("part 1\n\npart 2\n\nanother",conversation(b,"another",true).fresh)
        // One unanswered letter still reaches the decision, with or without a letter set aside beside it.
        assertEquals(TurnPath.ASK,turnPath(profile.copy(letters=listOf(unanswered("1"),aside,Exchange("3","another"))),"There's more."))
        assertEquals(TurnPath.ASK,turnPath(profile.copy(letters=listOf(Exchange("0","Hello","Hi"),aside,unanswered("2"),Exchange("3","another"))),"There's more."))
    }
    // With hands-free photos or meeting invitations armed, the open chat listens for "Hey Tally" all the time.
    // That used to count as a busy microphone, so a wait never came back by itself while the chat was open.
    // VoiceState.busy (PhotoCommand.kt) is the one rule for it. The listener's own start, which it goes through after
    // every exchange, is idle too: it was "Starting…" (the photos review) and is now "Hey Tally · starting…" (voice).
    @Test fun theOpenChatListenerDoesNotHoldAReturn(){
        assertFalse(VoiceState().busy())
        for(idle in listOf("Hey Tally · starting…","Hey Tally · photos only","Hey Tally · photos and recall","Hey Tally · meeting invitations and photos"))
            assertFalse(idle,VoiceState(VoiceService.PHOTOS,idle).busy())
        // Once it hears the phrase a turn is being heard or answered, and a return still waits or pauses.
        for(heard in listOf("Listening to you…","Finishing the transcript…","Checking the turn…","Waiting for a reply…"))
            assertTrue(heard,VoiceState(VoiceService.PHOTOS,heard).busy())
        assertTrue(VoiceState(VoiceService.HOT,"Listening for Hey Tally or Hi Tally").busy())
        assertTrue(VoiceState(VoiceService.ONCE,"Dictating · tap to finish").busy())
    }
    // A delayed reply, a letter by post and Answer now claim a waiting letter before answering it. The memory index
    // built while the letter waited no longer fit it once claimed, and a return written by a process Android started
    // for it had no index at all. Chat's fallback to recent letters then meant the reply recalled nothing older.
    @Test fun aLetterAnsweredAfterWaitingStillRecalls(){
        val old=Exchange("seed","I love the lantern garden in winter.","Let's revisit the lantern garden when the creek freezes.")
        val since=(1..40).map{Exchange("p$it","Shop window no. $it","That one opens at noon.")}
        val b=LetterBook("a","Remember the river.",listOf(old)+since,0,listOf("Remember the river."),memory=MemoryProfile(true,4))
        val letter="Is the lantern garden still interesting?"
        val wait=Pause(Move.WAIT,Basis.MORE,10000,40000)
        val resting=b.copy(letters=b.letters+Exchange("r",letter,pause=wait))
        val claimed=b.copy(letters=b.letters+Exchange("r",letter,pause=wait.copy(state=PauseState.AUTOMATIC)))
        assertEquals("r",claimed.pending?.id)
        // In the open app the index was prepared while the letter waited, and it still serves once the letter is claimed.
        val warm=HistoryLane(Executor{it.run()})
        warm.prepare(resting)
        warm.prepare(claimed)
        assertNotNull(warm.read(claimed))
        val answered=conversation(claimed,letter,true,lane=warm)
        assertEquals(listOf("seed"),answered.recalled.map{it.source})
        assertEquals(conversation(claimed,letter,true).body(),answered.body())
        // A process started for the return never built one. The return reads the letters directly.
        val cold=HistoryLane(Executor{})
        assertNull(cold.read(claimed))
        // The memory review's fix reads the letters when no index was asked for, so the plain path recalls too.
        assertEquals(listOf("seed"),conversation(claimed,letter,true,lane=cold).recalled.map{it.source})
        assertEquals(answered.body(),returnFrame(claimed,letter,true,cold).body())
        assertEquals(answered.body(),returnFrame(claimed,letter,true,warm).body())
        // Long memory that is off stays off.
        assertTrue(returnFrame(claimed,letter,false,cold).recalled.isEmpty())
        assertTrue(returnFrame(claimed.copy(memory=MemoryProfile(false,4)),letter,true,cold).recalled.isEmpty())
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
