package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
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
}
