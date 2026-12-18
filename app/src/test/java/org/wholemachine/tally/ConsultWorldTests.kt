package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Specialists as Tally's world tells them (ConsultWorld.kt): asking while it lasts, and an answer not shared as news once.
// Never the question or the answer. Zone America/Chicago, the design's Saturday moved back a day (December 19, 2026).
class ConsultWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val now=at(2026,12,19,7,30)
    // Her last letter's note was told on Thursday morning, before any of these answers came.
    private val thursday=at(2026,12,17,8)
    private fun asked(id:String,at:Long,state:String,host:ModelHost=ModelHost.MISTRAL,model:String="mistral-large-latest")=
        Consultation(id,at,host,model,host.label,"Is this clause standard?","your draft",state,if(state=="answered")"It is common." else "")
    private fun lines(all:List<Consultation>,letters:List<Exchange> = emptyList(),turn:String="t",told:Long=thursday)=
        consultLines(all,letters,turn,now,told)
    // A letter that shared an excerpt: its reply carries the specialist's receipt.
    private fun sharing(id:String,posted:Long,name:String="Mistral",model:String="mistral-large-latest")=
        Exchange(id,"What do you make of this?","A reply.",posted=posted,webRefs=specialistReceipt(name,model),browserTurn=true)

    @Test fun theSituationInTheDesignsWords(){
        val l=lines(listOf(asked("1",at(2026,12,19,7,24),"asking"))).single()
        assertEquals("The writer is asking a second model (Mistral · mistral-large-latest) a question. Its answer reaches you only if they share it.",l.text)
        assertEquals("The writer is asking a second model a question. Its answer reaches you only if they share it.",l.short)
        assertEquals(Tier.NOW,l.tier)
        // Asking stands in every note while it lasts, told or not.
        assertEquals(listOf(l),lines(listOf(asked("1",at(2026,12,19,7,24),"asking")),told=at(2026,12,19,7,29)))
    }

    // design-015 D17: an answer she hasn't seen is news once, at its answer time, never a standing line that invites her to
    // ask after it in every letter.
    @Test fun anAnswerIsNewsOnceUntilItIsShared(){
        val answer=asked("1",at(2026,12,18,22),"answered")
        val l=lines(listOf(answer)).single()
        assertEquals("The writer asked a second model (Mistral · mistral-large-latest) a question and got its answer. "+
            "It reaches you only if they share it.",l.text)
        assertEquals("The writer asked a second model a question and got its answer. It reaches you only if they share it.",l.short)
        assertEquals(Tier.NEWS,l.tier)
        assertEquals(answer.at,l.at)
        // Told with a letter after it came: not again.
        assertEquals(emptyList<WorldLine>(),lines(listOf(answer),told=at(2026,12,18,23)))
        // Shared after it came: nothing to say, the excerpt went in that letter.
        assertEquals(emptyList<WorldLine>(),lines(listOf(answer),listOf(sharing("s",at(2026,12,18,23)))))
        // A share of an earlier answer from the same model, or of another model's, leaves this one unshared.
        assertEquals(1,lines(listOf(answer),listOf(sharing("s",at(2026,12,18,21)))).size)
        assertEquals(1,lines(listOf(answer),listOf(sharing("s",at(2026,12,18,23),"OpenAI","gpt-6.3-astra"))).size)
        // This letter shares an excerpt, and its receipt comes only with the reply: no answer is called unshared,
        // and the one still being asked stays.
        val pending=Exchange("t","What do you make of this?",browserTurn=true)
        val asking=asked("2",at(2026,12,19,7,25),"asking",ModelHost.OPENAI,"gpt-6.3-astra")
        assertEquals(listOf("The writer is asking a second model (OpenAI · gpt-6.3-astra) a question. Its answer reaches you only if they share it."),
            lines(listOf(answer,asking),listOf(pending),"t").map{it.text})
        // An ordinary letter shares nothing.
        assertEquals(listOf(Tier.NOW,Tier.NEWS),lines(listOf(answer,asking),listOf(Exchange("t","Good morning.")),"t").map{it.tier})
        // Asked again later: the new answer is news of its own.
        val again=answer.copy(at=at(2026,12,19,7,20))
        assertEquals(listOf(again.at),lines(listOf(again),told=at(2026,12,18,23)).map{it.at})
    }

    @Test fun onlyWhatIsStillTrueTwoAtMostNewestFirst(){
        // Still "asking" long after a request could last: Tally closed while it ran.
        assertEquals(emptyList<WorldLine>(),lines(listOf(asked("1",at(2026,12,19,7,15),"asking"))))
        assertEquals(emptyList<WorldLine>(),lines(listOf(asked("2",at(2026,12,19,7,25),"failed"))))
        // An answer more than a week old is no news, told or not.
        assertEquals(emptyList<WorldLine>(),lines(listOf(asked("3",at(2026,12,11,9),"answered")),told=0L))
        val three=listOf(asked("a",at(2026,12,17,9),"answered",ModelHost.GEMINI,"gemini-4-carbon"),
            asked("b",at(2026,12,19,7,28),"asking"),asked("c",at(2026,12,18,9),"answered",ModelHost.OPENAI,"gpt-6.3-astra"))
        assertEquals(listOf("(Mistral · mistral-large-latest)","(OpenAI · gpt-6.3-astra)"),
            lines(three).map{"("+it.text.substringAfter('(').substringBefore(')')+")"})
        // In the note, the news comes under "Since your last letter" and the question being asked under "Now".
        val note=worldNote(lines(three)).text
        assertTrue(note.indexOf("Since your last letter:")<note.indexOf("got its answer"))
        assertTrue(note.indexOf("Now:")<note.indexOf("is asking a second model"))
    }

    @Test fun noSpecialistsNoLines(){
        assertEquals(emptyList<WorldLine>(),lines(emptyList()))
    }
}
