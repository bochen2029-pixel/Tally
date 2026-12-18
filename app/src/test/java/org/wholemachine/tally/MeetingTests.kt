package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.*

class MeetingTests {
    @get:Rule val tmp=TemporaryFolder()
    private val brief=Brief("Budget","Jo","Decision maker\nDeadline\nOffer","June 12 is possible",MeetingMode.CUES,true)
    private val lines=listOf(Moment(2,5300,"line","We can deliver by June 12."),Moment(3,10100,"line","Jo, can you confirm delivery?"))
    @Test fun focusAndDirectQuestions(){
        assertEquals(Trigger.DIRECT,trigger(brief,lines.last().text))
        assertEquals(Trigger.OTHER,trigger(brief,"The room is warmer today."))
        assertEquals(Trigger.FOCUS,trigger(brief,"Our deadline is on Friday."))
        assertEquals(4,questions(brief.copy(focus="one\ntwo")).size)
        assertTrue(worthy(Trigger.OTHER,mapOf("watch2" to .90),true))
        assertFalse(worthy(Trigger.OTHER,mapOf("watch2" to .43),true))
        assertTrue(worthy(Trigger.DIRECT,null,true))
    }
    @Test fun clipMustCiteAnActualLine(){
        val raw="""{"kind":"say","text":"We can deliver on June 12.","source":2,"topic":1}"""
        val cue=parseCue(raw,brief,lines,null)!!
        assertEquals(2L,cue.evidence.seq)
        assertNull(parseCue(raw,brief,lines,cue.text))
        assertNull(parseCue("""{"kind":"pass"}""",brief,lines,null))
        assertThrows(Exception::class.java){parseCue(raw,brief,emptyList(),null)}
        assertThrows(Exception::class.java){parseCue(raw.replace("say","execute"),brief,lines,null)}
    }
    @Test fun itCannotPublishAStaleAnswer(){
        val f=CueFence()
        val one=f.invalidate()
        assertTrue(f.live(one,20))
        assertTrue(corrected("Wait, actually it is the 14th."))
        val two=f.invalidate()
        assertFalse(f.live(one,100))
        assertTrue(f.live(two,500))
        assertFalse(f.live(two,23000))
    }
    @Test fun meetingAndChatAreIsolated(){
        val json=cueFrame(brief,lines,Trigger.DIRECT,null).body()
        assertTrue(json.contains("Decision maker") && json.contains("June 12"))
        assertFalse(json.contains("tools"))
        val s=Session("a","b",100,brief,21000,"saved")
        val notes=meetingText(s,lines+Moment(4,11700,"ask","When?",3))
        assertTrue(notes.contains("[ASK]") && notes.contains("source 00:10"))
        assertFalse(notes.contains(brief.notes))
    }
    @Test fun clockRequiresAClearRequest() {
        assertEquals(300,secondsFor("Set a timer for five minutes."))
        assertEquals(90,secondsFor("Set a 90 second timer"))
        assertEquals(1500,secondsFor("Start a twenty-five minute timer"))
        assertNull(secondsFor("Don't set a timer for five minutes"))
        assertNull(secondsFor("What if I set a timer for 5 minutes?"))
        assertNull(secondsFor("Set a timer for five minutes, actually change that"))
        assertNull(secondsFor("Set a timer for 0 minutes"))
        assertNull(secondsFor("Start a timer for 999999999 hours"))
        assertEquals("watch the price",briefFor("start recording, watch the price"))
        assertNull(briefFor("I want to understand how to start recording"))
    }
    @Test fun verifyAllThreeMp3Rates() {
        for(k in listOf(32,48,64)) {
            val target=tmp.root.resolve("test-$k.mp3")
            RecordingFile(target,k).use { w->
                for (index in 0 until 75) {
                    val pcm=ShortArray(640){ (sin(2*PI*440*(it+index*640)/16000)*5100).toInt().toShort() }
                    w.write(pcm,pcm.size)
                }
                assertEquals(3000L,w.ms)
            }
            val bytes=target.readBytes()
            assertTrue(bytes.size in (k*375)..(k*420))
            assertEquals(255,bytes[0].toInt() and 255)
            assertEquals(0,bytes.size%(k*3))
        }
    }
    @Test fun breakersCanOnlyNarrowThisMeeting(){
        val s=MeetingState(active=true,session=Session("a","b",0,brief,0,"recording"),
            ms=9700,interim="wait",cue=Moment(5,9500,"ask","When?",2),connected=true)
        val watch=s.limit(setOf(Module.WATCH))
        assertEquals(s.cue,watch.cue)
        assertTrue(watch.active)
        val muted=watch.limit(setOf(Module.PROMPTER))
        assertTrue(muted.connected)
        assertNull(muted.cue)
        val local=muted.limit(setOf(Module.INPUT)).limit(emptySet())
        assertFalse(local.connected)
        assertEquals("",local.interim)
        assertTrue(local.active && !local.closing && local.ms==9700L)
        assertEquals(setOf(Module.INPUT,Module.PROMPTER,Module.WATCH),local.disabled)
        assertTrue(MeetingState().disabled.isEmpty())
    }
    @Test fun reviewNeverCitesAnotherCue(){
        val short=brief.copy(focus="When?")
        val text="""{"items":[{"status":"supported","text":"June 12.","source":2}]}"""
        val rows=lines+Moment(4,12200,"ask","Can you do it sooner?",2)
        assertEquals(5300L,auditResults(text,short,rows).single().ms)
        assertThrows(Exception::class.java){auditResults(text.replace("\"source\":2","\"source\":4"),short,rows)}
        assertFalse(auditFrame(short,reviewLines(rows)).body().contains("sooner"))
        assertThrows(Exception::class.java){auditResults(text,brief,lines)}
    }
    // "Facts Tally may use" and the watch list are the listener's own words. A suggested
    // answer that repeats one of their figures was dropped as if the model had made it up.
    @Test fun aFigureFromTheListenersOwnBriefIsNotInvented(){
        val b=Brief("Kitchen","Jo","Is the total under $20,000?","We can deliver by June 12.",MeetingMode.CUES,false)
        val asked=listOf(Moment(7,4000,"line","Jo, when can you deliver?"))
        val say="""{"kind":"say","text":"We can deliver by June 12.","source":7,"topic":0}"""
        assertEquals("We can deliver by June 12.",parseCue(say,b,asked,null)?.text)
        val heard=listOf(Moment(9,9000,"line","With the island it comes to 23 thousand."))
        assertEquals("note",parseCue("""{"kind":"note","text":"That is over your $20,000 limit.","source":9,"topic":1}""",b,heard,null)?.kind)
        // A date nobody gave is still made up, and nothing private becomes a remark for the room.
        assertNull(parseCue(say.replace("June 12","June 14"),b,asked,null))
        val room=b.copy(plan=MeetingPlan(Participation.JOIN,roomConsent=true))
        assertNull(parseCue(say.replace("\"say\"","\"speak\""),room,asked,null,true))
    }
    // The setup page kept the brief in plain remember, so turning the phone rebuilt it and lost
    // the typed priorities, name and facts. Everything comes back except permission to speak.
    @Test fun theBriefBeingPreparedSurvivesRotation(){
        val b=brief.copy(kbps=64,plan=MeetingPlan(Participation.JOIN,Initiative.RESERVED,FocusPolicy.STRICT,"Watch the deadline.",roomConsent=true))
        val saved=with(briefSaver){androidx.compose.runtime.saveable.SaverScope{true}.save(b)}!!
        assertEquals(b.copy(plan=b.plan.copy(roomConsent=false)),briefSaver.restore(saved))
    }
    // Beyond the dates QcTests covers: a part of the day, and an ISO time written with a T.
    @Test fun aPartOfTheDayNarrowsTheDayInsteadOfBecomingASearchWord(){
        val zone=ZoneId.of("America/Chicago")
        fun at(d:Int,h:Int)=ZonedDateTime.of(2026,12,d,h,0,0,0,zone)
        fun ms(z:ZonedDateTime)=z.toInstant().toEpochMilli()
        val now=at(17,10)
        archiveQuery("Do you remember what we discussed yesterday evening?",now).let{
            assertTrue(it.explicit)
            assertEquals(emptyList<String>(),it.terms)
            assertEquals(ms(at(16,17)),it.from);assertEquals(ms(at(17,0)),it.until)
        }
        assertEquals(listOf("lease"),archiveQuery("lease yesterday evening",now).terms)
        archiveQuery("What did Richard say last night?",now).let{
            assertEquals(listOf("richard"),it.terms)
            assertEquals(ms(at(16,18)),it.from);assertEquals(ms(at(17,6)),it.until)
        }
        archiveQuery("this morning",now).let{assertEquals(ms(at(17,0)),it.from);assertEquals(ms(at(17,12)),it.until)}
        archiveQuery("yesterday afternoon",now).let{assertEquals(ms(at(16,12)),it.from);assertEquals(ms(at(16,18)),it.until)}
        // "Tonight" can be a plan still to come, so it stays a word to search for.
        archiveQuery("what did we say about dinner tonight",now).let{assertFalse(it.range);assertEquals(listOf("dinner","tonight"),it.terms)}
        // A clock time still wins. A range runs from the first part to the end of the second.
        archiveQuery("last night at 9pm",now).let{assertEquals(ms(at(16,21)),it.from);assertEquals(ms(at(16,22)),it.until)}
        archiveQuery("yesterday morning to yesterday evening",now).let{
            assertEquals(ms(at(16,0)),it.from);assertEquals(ms(at(17,0)),it.until)
        }
        assertEquals(ms(at(16,17)),archiveQuery("offer since yesterday evening",now).from)
        // On their own the words are still words to search for.
        assertEquals(listOf("morning","shift"),archiveQuery("morning shift",now).terms)
        assertEquals(listOf("night","train"),archiveQuery("the night train",now).terms)
        assertEquals(86400000L,archiveQuery("yesterday",now).let{it.until-it.from})
        val spaced=archiveQuery("rent 2026-12-01 09:00 to 2026-12-01 12:30",now)
        assertEquals(ms(at(1,9)),spaced.from)
        assertEquals(spaced,archiveQuery("rent 2026-12-01T09:00 to 2026-12-01T12:30",now))
    }
}
