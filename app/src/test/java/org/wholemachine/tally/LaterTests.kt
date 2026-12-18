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

    // design-015 §3.3, the morning letter comes. A letter by post came on Thursday, December 17, 2026 at 10:47 PM and is
    // due at 8 AM on Friday.
    private val came=at(2026,12,17,22,47)
    private val eight=at(2026,12,18,8)
    private val byPost=Pause(Move.LATER,Basis.LETTER,came,eight)
    private val long="I walked the old towpath again tonight. "+"The water was high and slow. ".repeat(20)+"Take your time with this one."
    private val hello=Exchange("x","Hello","Hi")
    private fun waiting(p:Pause=byPost)=profile.copy(letters=listOf(hello,Exchange("lbp",long,pause=p)))
    private val ps="P.S. The heron came back. Did you ever see one fish in the snow?"
    private val added=at(2026,12,17,23,20)

    @Test fun typingADraftPartsAndAnotherProfileSpareALetterByPost(){
        val wait=Pause(Move.WAIT,Basis.MORE,came,came+30_000L)
        // A keystroke, a saved draft, a part, a photo or another profile stop a short wait only (HomeModel, Tape).
        assertTrue(wait.givesWay)
        assertFalse(byPost.givesWay)
        assertFalse(wait.copy(state=PauseState.HELD).givesWay)
        // At its time the worker writes a letter by post with a draft saved, in another profile, or with words left in a
        // chat that isn't on screen. A short wait pauses for each, as before.
        val due=eight+60_000L
        for(scene in listOf(ReturnScene(),ReturnScene(draft=true),ReturnScene(current=false),ReturnScene(writing=true),
            ReturnScene(onScreen=true),ReturnScene(writing=true,current=false,draft=true)))
            assertEquals(scene.toString(),ReturnStep.ANSWER,byPost.returnStep(due,scene))
        assertEquals(ReturnStep.ANSWER,wait.returnStep(wait.due+1000,ReturnScene(onScreen=true)))
        for(scene in listOf(ReturnScene(draft=true),ReturnScene(current=false),ReturnScene(writing=true),ReturnScene(parts=true),
            ReturnScene(busy=true),ReturnScene(ready=false)))
            assertEquals(scene.toString(),ReturnStep.PAUSE,wait.returnStep(wait.due+1000,scene))
        assertEquals(ReturnStep.PAUSE,wait.returnStep(wait.due+15*60_000L+1,ReturnScene()))
        // While the owner writes in that chat on screen, parts wait to be sent or something is busy, a letter by post waits
        // and is tried again, through its 12 hours of grace; then it pauses.
        for(scene in listOf(ReturnScene(writing=true,onScreen=true),ReturnScene(parts=true),ReturnScene(busy=true))){
            assertEquals(scene.toString(),ReturnStep.RETRY,byPost.returnStep(due,scene))
            assertEquals(scene.toString(),ReturnStep.RETRY,byPost.returnStep(eight+12*hour,scene))
            assertEquals(scene.toString(),ReturnStep.PAUSE,byPost.returnStep(eight+12*hour+1,scene))
        }
        // Not yet due: later. No key, a breaker or a switch off, or more than 12 hours late: paused.
        assertEquals(ReturnStep.RETRY,byPost.returnStep(eight-60_000L,ReturnScene()))
        assertEquals(ReturnStep.PAUSE,byPost.returnStep(due,ReturnScene(ready=false)))
        assertEquals(ReturnStep.PAUSE,byPost.returnStep(eight+13*hour,ReturnScene()))
        // Tape.claimAnswer: the worker takes a letter by post in any profile and with a draft in the box, never with parts
        // waiting. Answer now takes it in the profile on screen, paused or not.
        assertTrue(byPost.claimable(true,due,current=false,parts=false,draft=true,chooseTurn=true))
        assertFalse(byPost.claimable(true,due,current=true,parts=true,draft=false,chooseTurn=true))
        assertFalse(byPost.claimable(true,due,current=true,parts=false,draft=false,chooseTurn=false))
        assertFalse(byPost.claimable(true,eight-1,current=true,parts=false,draft=false,chooseTurn=true))
        assertFalse(byPost.claimable(true,eight+12*hour+1,current=true,parts=false,draft=false,chooseTurn=true))
        assertFalse(byPost.copy(state=PauseState.HELD).claimable(true,due,current=true,parts=false,draft=false,chooseTurn=true))
        assertTrue(byPost.copy(state=PauseState.HELD).claimable(false,due,current=true,parts=false,draft=true,chooseTurn=true))
        assertFalse(byPost.claimable(false,due,current=false,parts=false,draft=false,chooseTurn=true))
        assertFalse(byPost.claimable(false,due,current=true,parts=true,draft=false,chooseTurn=true))
        assertFalse(byPost.copy(state=PauseState.AUTOMATIC).claimable(false,due,current=true,parts=false,draft=false,chooseTurn=true))
        // A short wait as before: in the profile on screen, with an empty box.
        assertTrue(wait.claimable(true,wait.due,current=true,parts=false,draft=false,chooseTurn=true))
        assertFalse(wait.claimable(true,wait.due,current=false,parts=false,draft=false,chooseTurn=true))
        assertFalse(wait.claimable(true,wait.due,current=true,parts=false,draft=true,chooseTurn=true))
    }

    @Test fun aLetterWrittenMeanwhileJoinsAsAPostscript(){
        val b=waiting()
        // Questions and all, it rests with the letter by post until its time, with no timing request.
        val joined=b.joining(ps,added)!!.pause!!
        assertEquals(Pause(Move.LATER,Basis.POSTSCRIPT,added,eight),joined)
        assertTrue(joined.live)
        assertEquals(joined,Pause.read(joined.packed))
        assertEquals(12*hour,joined.grace)
        assertEquals(TurnPath.NORMAL,turnPath(b,ps,later=true))
        // Due within the hour, a postscript still reads back from the tape. The other bounds hold.
        val lastMinute=Pause(Move.LATER,Basis.POSTSCRIPT,eight-60_000L,eight)
        assertEquals(lastMinute,b.joining("And one more thing.",eight-60_000L)!!.pause)
        assertEquals(lastMinute,Pause.read(lastMinute.packed))
        assertNull(Pause.read(lastMinute.copy(due=lastMinute.at).packed))
        assertNull(Pause.read(lastMinute.copy(due=lastMinute.at+37*hour).packed))
        assertNull(Pause.read(Pause(Move.WAIT,Basis.POSTSCRIPT,added,added+30_000L).packed))
        assertNull(Pause.read(Pause(Move.LATER,Basis.LETTER,eight-60_000L,eight).packed))
        // Once its time has come, a letter is answered at once, carrying it: still no timing request.
        assertNull(b.joining(ps,eight)!!.pause)
        assertNull(b.joining(ps,eight+2*hour)!!.pause)
        // Pressing words leave it to the ordinary rules, which answer at once and carry the letter by post along.
        for(text in listOf("Please answer now.","It’s urgent: is the ferry running?","I need to know right away.","  "))
            assertNull(text,b.joining(text,added))
        // Only a letter by post on its way: not a short wait, a paused or quiet letter, or a postscript itself.
        val wait=Pause(Move.WAIT,Basis.MORE,came,came+30_000L)
        assertNull(waiting(wait).joining(ps,came+1000))
        assertNull(waiting(byPost.copy(state=PauseState.HELD)).joining(ps,added))
        assertNull(waiting(Pause(Move.QUIET,Basis.CLOSING,came)).joining(ps,added))
        assertNull(waiting(Pause(Move.LATER,Basis.POSTSCRIPT,came,eight)).joining(ps,added))
        // Off with Let Tally write back later, written for an earlier prompt, or too long to go along with it.
        assertNull(b.copy(replies=ReplySettings(chooseTurn=true)).joining(ps,added))
        assertNull(b.copy(versions=b.versions+"A new prompt.").joining(ps,added))
        assertNull(b.joining("x".repeat(MAX_LETTER-long.length-1),added))
        assertNotNull(b.joining("x".repeat(MAX_LETTER-long.length-2),added))
        // A letter left quiet before it: this would be the third unanswered letter, answered at once with the other two.
        val quiet=Exchange("q","Good night.",pause=Pause(Move.QUIET,Basis.CLOSING,came-hour))
        assertNull(profile.copy(letters=listOf(hello,quiet,Exchange("lbp",long,pause=byPost))).joining(ps,added))
    }

    @Test fun thePostscriptIsAnsweredWithItAtItsTime(){
        val first=Exchange("lbp",long,pause=byPost.copy(state=PauseState.CONTINUED))
        val note=Pause(Move.LATER,Basis.POSTSCRIPT,added,eight)
        val second=Exchange("ps",ps,pause=note)
        val b=profile.copy(letters=listOf(hello,first,second))
        assertEquals("ps",b.resting?.id)
        assertEquals(second,b.postscriptOf("lbp"))
        assertEquals(first,b.joined("ps"))
        assertNull(b.joined("lbp"))
        assertNull(b.carrier("lbp"))
        // The chat lines: the earlier letter goes with the next one, which is written back by post with it.
        fun line(book:LetterBook,e:Exchange,latest:Boolean,now:Long,allowed:Boolean=true)=
            book.laterLine(e,e.pause!!,latest,allowed,false,now,zone,Locale.US)
        assertEquals("Goes with your next letter",line(b,first,false,added))
        assertEquals("Writing back · around 8 AM tomorrow · with your letter of 10:47 PM",line(b,second,true,added))
        assertEquals("Writing back · around 8 AM · with your letter of 10:47 PM",line(b,second,true,at(2026,12,18,6)))
        assertEquals("Reply due",line(b,second,true,eight))
        assertEquals("Return paused",line(b,second,true,added,allowed=false))
        assertEquals("Writing back…",b.laterLine(second,note,true,true,true,eight,zone,Locale.US))
        val held=b.copy(letters=listOf(hello,first,second.copy(pause=note.copy(state=PauseState.HELD))))
        assertEquals("Return paused",line(held,held.letters[2],true,added))
        assertEquals("Goes with your next letter",line(held,first,false,added))
        // A letter by post on its own still reads as it did.
        assertEquals("Writing back · around 8 AM tomorrow",line(waiting(),waiting().letters[1],true,added))
        // At its time the worker claims it, and its request carries the letter by post in the writer's own words.
        val claimed=b.copy(letters=listOf(hello,first,second.copy(pause=note.copy(state=PauseState.AUTOMATIC))))
        assertEquals("ps",claimed.pending?.id)
        assertEquals(long+"\n\n"+ps,conversation(claimed,ps,true).fresh)
        assertEquals("ps",claimed.carrier("lbp")?.id)
        // Answer now answers both at once, the same way.
        val asked=b.copy(letters=listOf(hello,first,second.copy(pause=note.copy(state=PauseState.CLAIMED))))
        assertEquals(long+"\n\n"+ps,conversation(asked,ps,true).fresh)
        // Answered, the earlier letter went with it, and nothing rests.
        val answered=b.copy(letters=listOf(hello,first,claimed.letters[2].copy(answer="Both read.")))
        assertEquals("Went with your next letter",line(answered,first,false,eight))
        assertNull(answered.resting)
        // A third letter is answered at once, carrying both, and both went with it.
        val gone=second.copy(pause=note.copy(state=PauseState.CONTINUED))
        val third=b.copy(letters=listOf(hello,first,gone,Exchange("t","A third letter.")))
        assertNull(b.joining("A third letter.",added+60_000L))
        assertEquals(TurnPath.NORMAL,turnPath(third,"A third letter.",later=true))
        assertEquals(long+"\n\n"+ps+"\n\nA third letter.",conversation(third,"A third letter.",true).fresh)
        val after=third.copy(letters=third.letters.dropLast(1)+Exchange("t","A third letter.","All three read."))
        assertEquals("Went with your next letter",line(after,first,false,eight))
        assertEquals("Went with your next letter",line(after,gone,false,eight))
        // A letter posted later meanwhile (Post it later) waits for her reply by post: the return stays live to its time and
        // through its grace (Postbox.postBlocked reads that), and the posted letter goes after the reply.
        for(t in listOf(added,eight,eight+12*hour))assertTrue(b.resting!!.pause!!.let{it.live && t<=it.due+it.grace})
    }

    // An evening that ended with a bare "No need to reply." (left quiet on request, never carried along by inSequence),
    // then a letter by post the next night: a P.S. still joins it, and the reply by post carries the letter alone with it.
    @Test fun aNoReplyNoteBeforeItLeavesRoomForAPostscript(){
        val note=Exchange("n","No need to reply.",pause=Pause(Move.QUIET,Basis.REQUEST,came-20*hour).copy(state=PauseState.CONTINUED))
        val b=profile.copy(letters=listOf(hello,note,Exchange("lbp",long,pause=byPost)))
        assertEquals(Pause(Move.LATER,Basis.POSTSCRIPT,added,eight),b.joining(ps,added)!!.pause)
        val first=Exchange("lbp",long,pause=byPost.copy(state=PauseState.CONTINUED))
        val claimed=profile.copy(letters=listOf(hello,note,first,
            Exchange("ps",ps,pause=Pause(Move.LATER,Basis.POSTSCRIPT,added,eight).copy(state=PauseState.AUTOMATIC))))
        assertEquals(long+"\n\n"+ps,conversation(claimed,ps,true).fresh)
        assertEquals("ps",claimed.carrier("lbp")?.id)
        // A third letter is still answered at once, carrying the two letters, not the note.
        val gone=Exchange("ps",ps,pause=Pause(Move.LATER,Basis.POSTSCRIPT,added,eight).copy(state=PauseState.CONTINUED))
        val third=profile.copy(letters=listOf(hello,note,first,gone,Exchange("t","A third letter.")))
        assertEquals(TurnPath.NORMAL,turnPath(third,"A third letter.",later=true))
        assertEquals(long+"\n\n"+ps+"\n\nA third letter.",conversation(third,"A third letter.",true).fresh)
    }

    @Test fun aReturnThatPausesByItselfSaysSoOnce(){
        val (title,text)=pausedNotice("Tally")
        assertEquals("Tally’s letter by post is paused. Answer now writes it.","$title. $text")
        val kept=mutableMapOf<String,String>()
        assertTrue(firstPauseNotice({kept[it]},{k,v->kept[k]=v},"t1",eight))
        assertEquals(mapOf("later/paused/t1" to eight.toString()),kept)
        assertFalse(firstPauseNotice({kept[it]},{k,v->kept[k]=v},"t1",eight+hour))
        assertTrue(firstPauseNotice({kept[it]},{k,v->kept[k]=v},"t2",eight+hour))
        assertEquals(2,kept.size)
    }
}
