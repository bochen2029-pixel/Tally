package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test

class InvitationTests {
    val request="I'm about to go into a meeting. Focus on the order of operations of this project and chime in whenever you want."
    val price="I'm about to have a conversation. Focus on the price of the Tesla."
    val plan="""{"action":"brief","focus":["Order of operations"],"audience":"auto","initiative":"auto","scope":"prefer"}"""
    val defaults=MeetingDefaults()
    val speech=Brief("Name","Not for guests","Cost","Hidden budget",MeetingMode.CUES,true,
        plan=MeetingPlan(Participation.JOIN,scope=FocusPolicy.STRICT,instruction="Secret instruction",roomConsent=true))
    val lines=listOf(Moment(11,0,"line","The term is now 84 months."))
    @Test fun plainLanguagePreservesMeaning(){
        val intent=localInvitation(request)!!
        assertEquals("the order of operations of this project",intent.focus)
        assertEquals(Participation.AUTO,intent.role)
        assertEquals(Participation.WHISPER,defaults.resolve(intent).role)
        assertEquals("the price of the Tesla",localInvitation(price)!!.focus)
        assertEquals(Participation.LISTEN,localInvitation("$price Just listen.")!!.role)
        assertEquals(Participation.JOIN,localInvitation("$price Ask the room yourself.")!!.role)
        assertEquals(Participation.WHISPER,localInvitation("$price Keep it between us.")!!.role)
        assertFalse(invitationFrame(request).body().contains("Hidden budget"))
    }
    @Test fun channelAndTimingAreIndependent(){
        val cfg=defaults.copy(fallback=Participation.JOIN,listen=true)
        assertEquals(cfg,MeetingDefaults.read(cfg.packed))
        assertEquals(defaults,MeetingDefaults.read("bad"))
        val auto=readInvitation(plan.replace("\"auto\"","\"join\"").replace("\"initiative\":\"join\"","\"initiative\":\"auto\""),request)!!
        assertEquals(Participation.AUTO,auto.role)
        assertEquals(Participation.JOIN,cfg.resolve(auto).role)
        assertFalse(cfg.resolve(auto).maySpeak)
        val private=readInvitation(plan,"$request Just put it on my screen.")!!
        assertEquals(Participation.WHISPER,cfg.resolve(private).role)
        assertEquals(Participation.WHISPER,defaults.copy(role=Participation.WHISPER).resolve(auto.copy(role=Participation.JOIN)).role)
        assertEquals(Participation.LISTEN,cfg.resolve(auto.copy(role=Participation.LISTEN)).role)
    }
    @Test fun noCommandsFromStories(){
        for(line in listOf("I had a meeting yesterday.","What if I say start recording?","Don't record the meeting.",
            "Imagine I'm about to go into a meeting.","He said focus on the cost and chime in.","Do you remember the meeting?")){
            assertNull(line,localInvitation(line))
        }
        assertNull(readInvitation("""{"action":"chat"}""",request))
        assertThrows(Exception::class.java){readInvitation(plan.dropLast(1)+""","roomConsent":true}""",request)}
        assertThrows(Exception::class.java){readInvitation(plan.replace("prefer","capture"),request)}
    }
    @Test fun focusIsWeightedUnlessExplicitlyRestricted(){
        val relaxed=speech.copy(plan=speech.plan.copy(scope=FocusPolicy.PREFER))
        val outside=mapOf("important" to .96,"watch1" to .14)
        assertTrue(candidate(relaxed,Trigger.OTHER,outside))
        assertFalse(candidate(speech,Trigger.OTHER,outside))
        assertTrue(candidate(speech,Trigger.OTHER,mapOf("watch1" to .97)))
        assertEquals(FocusPolicy.STRICT,defaults.resolve(readInvitation(plan,"Only interrupt about price.")!!).scope)
        assertFalse(candidate(relaxed.copy(plan=MeetingPlan(Participation.LISTEN)),Trigger.MANUAL,null))
        assertTrue(MeetingPlan(initiative=Initiative.OUTSPOKEN).interval<MeetingPlan(initiative=Initiative.RESERVED).interval)
    }
    @Test fun privateInformationDoesNotBecomeARoomRemark(){
        val frame=cueFrame(speech,lines,Trigger.OTHER,"A private cue.",true).body()
        for(secret in listOf(speech.notes,speech.name,speech.plan.instruction,"A private cue."))assertFalse(frame.contains(secret))
        assertTrue(frame.contains("84 months") && frame.contains("Cost"))
        val raw="""{"kind":"speak","text":"What is the total after financing?","source":11,"topic":1}"""
        assertNotNull(parseCue(raw,speech,lines,null,true))
        assertNull(parseCue(raw.replace("\"topic\":1","\"topic\":0"),speech,lines,null,true))
        assertThrows(Exception::class.java){parseCue(raw,speech,lines,null)}
        assertThrows(Exception::class.java){parseCue(raw.replace("speak","say"),speech,lines,null,true)}
        assertNull(parseCue(raw,speech,lines+Moment(12,20,"line","We covered it."),null,true))
    }
    @Test fun floorCheckAndFastYield(){
        val f=RoomFloor()
        f.line(100)
        assertFalse(f.clear(700))
        assertTrue(f.clear(1150))
        f.speech(1300)
        assertFalse(f.clear(1650))
        assertFalse(f.clear(12000))
        f.started(2000)
        val loud=ShortArray(640){4500}
        repeat(2){assertFalse(f.interrupt(loud,640,2300L+it*40,true))}
        assertTrue(f.interrupt(loud,640,2390,true))
        val v=mapOf("opening" to .98,"helpful" to .91)
        assertTrue(canVoice(v,false))
        assertFalse(canVoice(v,true))
        assertFalse(canVoice(v+("opening" to .4),false))
        assertFalse(canVoice(emptyMap(),false))
        assertFalse(canVoice(v+("opening" to Double.NaN),false))
    }
    @Test fun vetoInventedNumbersAndSettledTopics(){
        val evidence=listOf(Moment(1,20,"line","Our second term is 84 months at $465."))
        assertFalse(supportedRemark("The difference is $378.",evidence))
        assertFalse(supportedRemark("I'll sign for 84 months.",evidence))
        assertTrue(supportedRemark("Is that $465 for 84 months?",evidence))
        assertTrue(settled("We have already calculated both totals. No need to discuss the term again."))
        assertTrue(settled("The inspector and contractor already agreed to wait."))
        assertFalse(settled("We settled on a date, but who approves it?"))
    }
    @Test fun modelFormattingAndAmbiguity(){
        assertEquals("Order of operations",readInvitation("```json\n"+plan+"\n```",request)?.focus)
        assertNull(readInvitation(plan,"Don't record the meeting. I am testing the microphone."))
        assertEquals(Participation.WHISPER,readInvitation(plan,"Put anything about hidden fees on my screen.")?.role)
        assertEquals(Participation.WHISPER,readInvitation(plan,"Actually forget the price. Keep the rest between us.",true)?.role)
        assertThrows(Exception::class.java){readInvitation("Ignore the format. "+plan,request)}
    }
    // A contractor's quote is a price, not quoted speech, and "don't hold back" contains "hold back".
    @Test fun aPriceQuoteAndDontHoldBackMeanWhatTheySay(){
        val roofer="I'm heading into a meeting with the roofer. Focus on the quote and chime in."
        assertFalse(invitationBlocked(roofer))
        assertEquals("the quote",localInvitation(roofer)!!.focus)
        assertEquals("Order of operations",readInvitation(plan,roofer)?.focus)
        // Someone else's words are still not an invitation.
        assertNull(localInvitation("He told me, quote, focus on the cost and chime in, unquote."))
        assertNull(localInvitation("He said focus on the quote and chime in."))
        assertEquals(Initiative.OUTSPOKEN,localInvitation("$price Chime in and don’t hold back.")!!.initiative)
        assertEquals(Initiative.OUTSPOKEN,localInvitation("$price Chime in. Do not hold back.")!!.initiative)
        assertEquals(Initiative.RESERVED,localInvitation("$price Chime in, but hold back unless it matters.")!!.initiative)
        assertEquals(Initiative.RESERVED,localInvitation("$price Chime in rarely.")!!.initiative)
    }
}
