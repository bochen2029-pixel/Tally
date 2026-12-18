package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Specialists as Tally's world tells them (ConsultWorld.kt): asking, or answered and not shared. Never the question or
// the answer. Zone America/Chicago, the design's Saturday moved back a day (December 19, 2026).
class ConsultWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val now=at(2026,12,19,7,30)
    private fun asked(id:String,at:Long,state:String,host:ModelHost=ModelHost.MISTRAL,model:String="mistral-large-latest")=
        Consultation(id,at,host,model,host.label,"Is this clause standard?","your draft",state,if(state=="answered")"It is common." else "")
    private fun lines(all:List<Consultation>,letters:List<Exchange> = emptyList(),turn:String="t")=consultLines(all,letters,turn,now)
    // A letter that shared an excerpt: its reply carries the specialist's receipt.
    private fun sharing(id:String,posted:Long,name:String="Mistral",model:String="mistral-large-latest")=
        Exchange(id,"What do you make of this?","A reply.",posted=posted,webRefs=specialistReceipt(name,model),browserTurn=true)

    @Test fun theSituationInTheDesignsWords(){
        val l=lines(listOf(asked("1",at(2026,12,19,7,24),"asking"))).single()
        assertEquals("The writer is asking a second model (Mistral · mistral-large-latest) a question. Its answer reaches you only if they share it.",l.text)
        assertEquals("The writer is asking a second model a question. Its answer reaches you only if they share it.",l.short)
        assertEquals(Tier.NOW,l.tier)
    }

    @Test fun anAnswerStandsUntilItIsShared(){
        val answer=asked("1",at(2026,12,18,22),"answered")
        assertEquals(listOf("The writer asked a second model (Mistral · mistral-large-latest) a question and has its answer. "+
            "It reaches you only if they share it."),lines(listOf(answer)).map{it.text})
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
        assertEquals(2,lines(listOf(answer,asking),listOf(Exchange("t","Good morning.")),"t").size)
    }

    @Test fun onlyWhatIsStillTrueTwoAtMostNewestFirst(){
        // Still "asking" long after a request could last: Tally closed while it ran.
        assertEquals(emptyList<WorldLine>(),lines(listOf(asked("1",at(2026,12,19,7,15),"asking"))))
        assertEquals(emptyList<WorldLine>(),lines(listOf(asked("2",at(2026,12,19,7,25),"failed"))))
        // An answer left unshared for more than a week is no longer weighed.
        assertEquals(emptyList<WorldLine>(),lines(listOf(asked("3",at(2026,12,11,9),"answered"))))
        val three=listOf(asked("a",at(2026,12,17,9),"answered",ModelHost.GEMINI,"gemini-4-carbon"),
            asked("b",at(2026,12,19,7,28),"asking"),asked("c",at(2026,12,18,9),"answered",ModelHost.OPENAI,"gpt-6.3-astra"))
        assertEquals(listOf("(Mistral · mistral-large-latest)","(OpenAI · gpt-6.3-astra)"),
            lines(three).map{"("+it.text.substringAfter('(').substringBefore(')')+")"})
    }

    @Test fun noSpecialistsNoLines(){
        assertEquals(emptyList<WorldLine>(),lines(emptyList()))
    }
}
