package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*
import java.util.Locale

class LaterTests {
    private val zone=ZoneId.of("America/Chicago")
    private val hour=3_600_000L
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val profile=LetterBook("a","Remember the river.",emptyList(),0,listOf("Remember the river."),
        replies=ReplySettings(chooseTurn=true,later=true))

    @Test fun laterIsStrictAndOnlyWhenOffered(){
        val now=at(2027,1,5,13)
        val p=parsePause("""{"action":"later","hours":4}""",now,later=true,zone=zone)!!
        assertEquals(Pause(Move.LATER,Basis.LETTER,now,now+4*hour),p)
        assertTrue(p.live)
        assertEquals(p,Pause.read(p.packed))
        // Providers without a JSON mode may fence it. The contract still holds inside.
        assertEquals(p,parsePause("```json\n{\"action\":\"later\",\"hours\":4}\n```",now,later=true,zone=zone))
        assertNull(parsePause("```json\n{\"action\":\"later\",\"hours\":40}\n```",now,later=true,zone=zone))
        // Not offered: the decision falls back to a normal reply.
        assertNull(parsePause("""{"action":"later","hours":4}""",now))
        for(s in listOf("""{"action":"later","hours":0}""","""{"action":"later","hours":13}""",
            """{"action":"later","hours":"4"}""","""{"action":"later","hours":2.5}""","""{"action":"later","hours":-1}""",
            """{"action":"later"}""","""{"action":"later","hours":4,"reason":"more"}""",
            """{"action":"later","hours":true}""","""{"action":"later","hours":null}""","""{"action":"LATER","hours":4}"""))
            assertNull(s,parsePause(s,now,later=true,zone=zone))
        // The other choices are unchanged when later is offered.
        assertEquals(Move.WAIT,parsePause("""{"action":"wait","reason":"more","seconds":15}""",now,later=true,zone=zone)?.move)
        assertEquals(Move.QUIET,parsePause("""{"action":"quiet","reason":"closing"}""",now,later=true,zone=zone)?.move)
        assertNull(parsePause("""{"action":"reply"}""",now,later=true,zone=zone))
    }

    @Test fun storedLaterPausesAreBounded(){
        val now=at(2027,1,5,13)
        val ok=Pause(Move.LATER,Basis.LETTER,now,now+5*hour)
        assertEquals(ok,Pause.read(ok.packed))
        assertEquals(ok.copy(state=PauseState.AUTOMATIC),Pause.read(ok.copy(state=PauseState.AUTOMATIC).packed))
        assertNull(Pause.read(ok.copy(due=now+30*60_000L).packed))
        assertNull(Pause.read(ok.copy(due=now+37*hour).packed))
        assertNull(Pause.read(ok.copy(due=0L).packed))
        // A wait keeps its old bounds and its 15 minutes of grace. A letter by post gets 12 hours.
        assertNull(Pause.read(Pause(Move.WAIT,Basis.MORE,now,now+hour).packed))
        assertEquals(12*hour,ok.grace)
        assertEquals(15*60_000L,Pause(Move.WAIT,Basis.MORE,now,now+15000).grace)
        assertFalse(ok.copy(state=PauseState.HELD).live)
        assertFalse(ok.copy(state=PauseState.CONTINUED).live)
    }

    @Test fun nightMovesToEightInTheMorning(){
        assertEquals(at(2027,1,5,19),laterDue(at(2027,1,5,15),4,zone=zone))
        assertEquals(at(2027,1,5,21,59),laterDue(at(2027,1,5,20,59),1,zone=zone))
        // From 22:00 until 08:00 the reply waits for the morning.
        assertEquals(at(2027,1,6,8),laterDue(at(2027,1,5,21),1,zone=zone))
        assertEquals(at(2027,1,6,8),laterDue(at(2027,1,5,20),3,zone=zone))
        assertEquals(at(2027,1,6,8),laterDue(at(2027,1,5,23,30),1,zone=zone))
        assertEquals(at(2027,1,6,8),laterDue(at(2027,1,5,19),12,zone=zone))
        assertEquals(at(2027,1,6,8),laterDue(at(2027,1,6,5),2,zone=zone))
        assertEquals(at(2027,1,6,8),laterDue(at(2027,1,6,7),1,zone=zone))
        assertEquals(at(2027,1,6,8,30),laterDue(at(2027,1,6,7,30),1,zone=zone))
        // Unless the writer asked for tonight.
        assertEquals(at(2027,1,5,23),laterDue(at(2027,1,5,20),3,tonight=true,zone=zone))
        val evening=at(2027,1,5,20)
        assertEquals(at(2027,1,6,8),parsePause("""{"action":"later","hours":3}""",evening,later=true,zone=zone)!!.due)
        val asked=parsePause("""{"action":"later","hours":3}""",evening,later=true,tonight=true,zone=zone)!!
        assertEquals(at(2027,1,5,23),asked.due)
        assertEquals(asked,Pause.read(asked.packed))
        // The longest shift still reads back from the tape.
        val longest=parsePause("""{"action":"later","hours":12}""",at(2027,1,5,10,1),later=true,zone=zone)!!
        assertEquals(at(2027,1,6,8),longest.due)
        assertEquals(longest,Pause.read(longest.packed))
        assertTrue(asksTonight("Think it over and write back tonight if you can."))
        assertTrue(asksTonight("Tonight is fine."))
        assertFalse(asksTonight("I couldn’t sleep tonight."))
        assertFalse(asksTonight("Take your time with this one."))
    }

    @Test fun settingIsTheTwelfthField(){
        val on=ReplySettings(LengthMode.AUTO,chooseTurn=true,dateline=true,later=true)
        val fields=on.packed.split('|')
        assertEquals(12,fields.size)
        assertEquals("true",fields.last())
        assertEquals(on,ReplySettings.read(on.packed))
        assertEquals(on.copy(later=false),ReplySettings.read(fields.take(11).joinToString("|")))
        assertFalse(ReplySettings.read("DETAILED|OBSERVE|95|750|false|false|MANUAL").later)
        assertEquals(ReplySettings(),ReplySettings.read(on.packed+"|true"))
    }

    @Test fun aLongLetterOrAnInvitationToTakeTimeReachesTheDecision(){
        val long="I walked the old towpath again this morning. "+
            "The water was high and slow, and I kept thinking about my father’s boat. ".repeat(8)+"What would you have done?"
        assertTrue(long.length>=LONG_LETTER)
        assertEquals(TurnPath.ASK,turnPath(profile,long,later=true))
        assertEquals(TurnPath.NORMAL,turnPath(profile,long))
        assertEquals(TurnPath.NORMAL,turnPath(profile.copy(replies=ReplySettings(chooseTurn=true)),long,later=true))
        val invited="What do you make of it? Take your time."
        assertEquals(TurnPath.ASK,turnPath(profile,invited,later=true))
        assertEquals(TurnPath.NORMAL,turnPath(profile,invited))
        // Pressing, private or plain questions still go straight to an answer.
        for(text in listOf("Urgent: what time is the train? Take your time otherwise.","Here is my password, think it over.",
            "What's the time?","Please answer now. Take your time.","It's an emergency, no rush otherwise?"))
            assertEquals(text,TurnPath.NORMAL,turnPath(profile,text,later=true))
        assertEquals(TurnPath.REQUESTED_QUIET,turnPath(profile,"No reply needed.",later=true))
        // Two unanswered letters still force an answer.
        val quiet=Pause(Move.QUIET,Basis.CLOSING,10000)
        val held=profile.copy(letters=listOf(Exchange("1","a",pause=quiet),Exchange("2","b",pause=quiet)))
        assertEquals(TurnPath.NORMAL,turnPath(held,invited,later=true))
    }

    @Test fun aShortOrUrgentLetterIsNeverOfferedLater(){
        // These reach the timing decision by the ordinary rules (no question, no request), but the local gate turns
        // them away, so TurnTaking.choose doesn't offer a later reply and a "later" answer falls back to a reply.
        val evening=at(2027,1,5,21)
        for(text in listOf("Not urgent at all, but I finished the quilt for my sister’s baby. Forty squares, every one a different blue.",
            "Right now the snow is coming down over the harbor, and I wanted you to know.",
            "I keep thinking about the lake.")){
            assertEquals(text,TurnPath.ASK,turnPath(profile,text,later=true))
            val offered=profile.considered(text)
            assertFalse(text,offered)
            assertFalse(timingFrame(profile,timingEvidence(profile,text),later=offered).prompt.contains("\"later\""))
            assertNull(parsePause("""{"action":"later","hours":3}""",evening,later=offered,zone=zone))
        }
        assertTrue(profile.considered("What do you make of it? Take your time."))
    }

    @Test fun theTimingRequestOffersLaterOnlyWhenOn(){
        val state=timingEvidence(profile,"A long letter.")
        val plain=timingFrame(profile,state)
        assertFalse(plain.prompt.contains("\"later\""))
        assertFalse(plain.fresh.contains("local_time"))
        val offered=timingFrame(profile,state,later=true,now=at(2027,1,5,15,12))
        assertTrue(offered.prompt.startsWith(plain.prompt))
        assertTrue(offered.prompt.contains("{\"action\":\"later\",\"hours\":4}"))
        assertTrue(offered.fresh.contains("local_time"))
        assertTrue(offered.jsonOnly && offered.limit<=128 && offered.jpeg==null)
    }

    @Test fun aSupersededLetterShowsWhereItWent(){
        val post=Pause(Move.LATER,Basis.LETTER,10000,10000+4*hour,state=PauseState.CONTINUED)
        val a=Exchange("a","A long letter.",pause=post)
        val next=Exchange("b","One more thing.","Both read.")
        val b=profile.copy(letters=listOf(Exchange("x","Hello","Hi"),a,next))
        assertTrue(a.unanswered)
        assertEquals("b",b.carrier("a")?.id)
        // The request really carried it, in the writer's own words.
        assertEquals("A long letter.\n\nOne more thing.",conversation(b,"Next",true).pairs.last().user)
        // A photo or a letter from Tally does not carry it.
        assertNull(b.copy(letters=listOf(a,next.copy(photo="p"))).carrier("a"))
        assertNull(b.copy(letters=listOf(a,Exchange("o","",answer="Thinking of you.",outgoing=true))).carrier("a"))
        // A follow-up still being written carries it in its own request.
        val pending=b.copy(letters=listOf(a,Exchange("c","And another.")))
        assertEquals("c",pending.carrier("a")?.id)
        assertEquals("A long letter.\n\nAnd another.",conversation(pending,"And another.",true).fresh)
        // Only the last two unanswered letters ride along.
        val quiet=Pause(Move.QUIET,Basis.CLOSING,1)
        val crowd=b.copy(letters=listOf(a,Exchange("q1","one",pause=quiet),Exchange("q2","two",pause=quiet),next))
        assertNull(crowd.carrier("a"))
        assertTrue(a.copy(pause=post.copy(state=PauseState.OPEN)).modelResponded())
    }

    @Test fun theReceiptNamesALocalTime(){
        val now=at(2027,1,5,15,12)
        assertEquals("7 PM",aroundTime(at(2027,1,5,19,5),now,zone,Locale.US))
        assertEquals("7:15 PM",aroundTime(at(2027,1,5,19,12),now,zone,Locale.US))
        assertEquals("8 AM tomorrow",aroundTime(at(2027,1,6,8),now,zone,Locale.US))
    }
}
