package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Her promise to write (AgendaPromise.kt, design-015 #1, item 6). Zone America/Chicago; December 18, 2026 is a Friday.
// Most replies come on Thursday at 10:47 PM.
class AgendaPromiseTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(2026,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val night=at(12,17,22,47)
    private fun found(reply:String,t:Long=night)=letterPromise(reply,t,zone)?.let{it.topic to it.due}

    @Test fun theDesignsPromise(){
        val p=letterPromise("Good luck tomorrow! I'll write tomorrow about how it went.",night,zone)!!
        assertEquals("how it went",p.topic)
        assertEquals(at(12,18,9),p.due)
        assertEquals("I'll write tomorrow about how it went.",p.sentence)
    }

    @Test fun promisesToWrite(){
        val nine=at(12,18,9)
        fun own(s:String)=s.replace('’','\'')
        val cases=listOf(
            Triple("I'll write to you on Friday about the garden.",night,"the garden" to nine),
            Triple("I'll write again tonight.",at(12,18,12),"I'll write again tonight." to at(12,18,20)),
            Triple("Good luck tomorrow! I'll write tomorrow evening to hear how it went.",night,"I'll write tomorrow evening to hear how it went." to at(12,18,20)),
            Triple("I'll check in with you tomorrow.",night,"I'll check in with you tomorrow." to nine),
            Triple("I'll get back to you tomorrow about the recipe.",night,"the recipe" to nine),
            Triple("I'll be in touch on Monday.",night,"I'll be in touch on Monday." to at(12,21,9)),
            Triple("I'll write more this weekend about the trip.",night,"the trip" to at(12,19,9)),
            Triple("I'll write you a proper letter tomorrow.",night,"I'll write you a proper letter tomorrow." to nine),
            Triple("I'll drop you a line next week about the plans.",night,"the plans" to at(12,21,9)),
            Triple("I will write back tomorrow morning.",night,"I will write back tomorrow morning." to nine),
            Triple("Tomorrow I'll write about the snow.",night,"the snow" to nine),
            Triple("I'll write about it tomorrow.",night,"I'll write about it tomorrow." to nine),
            Triple("I'm going to write to you tomorrow afternoon about the concert.",night,"the concert" to at(12,18,14)),
            Triple("I'll write tonight.",night,"I'll write tonight." to nine),
            Triple("I'll write in an hour.",at(12,18,12),"I'll write in an hour." to at(12,18,13)),
            Triple("I'll write later today about the doctor's news.",at(12,18,10),"the doctor's news" to at(12,18,11)),
            Triple("I'll write first thing in the morning.",at(12,18,1,30),"I'll write first thing in the morning." to nine),
            Triple("I'll definitely write tomorrow about the ice on the lake.",night,"the ice on the lake" to nine),
            Triple("I'll write to you over the weekend.",night,"I'll write to you over the weekend." to at(12,19,9)),
            Triple("I'll write again on Sunday, once I've read it.",night,"I'll write again on Sunday, once I've read it." to at(12,20,9)),
            Triple("Sleep well. I'll write tomorrow about the dream you mentioned.",night,"the dream you mentioned" to nine),
            Triple("I'll write tomorrow, and tell you about the garden.",night,"I'll write tomorrow, and tell you about the garden." to nine),
            Triple("I’ll write back this evening about the fox.",at(12,18,9),"the fox" to at(12,18,20)),
            Triple("I will write to you tomorrow about how the interview went.",night,"how the interview went" to nine),
            Triple("I'll write next Tuesday about the move.",night,"the move" to at(12,22,9)),
            Triple("I'll be sure to write tomorrow about the recital.",night,"the recital" to nine),
            Triple("I'll write tomorrow about Sunday's concert.",night,"Sunday's concert" to nine),
            Triple("I'll write about the meeting on Monday.",night,"the meeting" to at(12,21,9)),
            Triple("Rest now. I'll write again tomorrow night.",at(12,18,15),"I'll write again tomorrow night." to at(12,19,20)),
            Triple("I'll write in a bit.",at(12,18,20,30),"I'll write in a bit." to at(12,19,9)),
            Triple("I'll write tomorrow to hear how it went.",night,"I'll write tomorrow to hear how it went." to nine),
            Triple("Tomorrow I'll write.",night,"Tomorrow I'll write." to nine),
            Triple("I'll write to you properly tomorrow about the house.",night,"the house" to nine),
            // Looking up at the stars is no look-up, so her promise to write stands.
            Triple("I'll look up at the stars tonight, and I'll write to you tomorrow.",night,
                "I'll look up at the stars tonight, and I'll write to you tomorrow." to nine))
        for((reply,t,want) in cases)assertEquals(reply,want,found(reply,t))
        assertEquals(own("I’ll write back this evening about the fox."),letterPromise("I’ll write back this evening about the fox.",at(12,18,9),zone)?.sentence)
    }

    // Write first's clock: an hour ahead at least, a week at most, and never at night (nightEnd).
    @Test fun itsTimeOnWriteFirstsClock(){
        // Tonight at 10:47 PM is past 9 PM: tomorrow at 9 AM. An hour from 8:30 PM is 9:30 PM: tomorrow at 9 AM too.
        assertEquals(at(12,18,9),found("I'll write tonight.")?.second)
        assertEquals(at(12,19,9),found("I'll write in an hour.",at(12,18,20,30))?.second)
        // Tonight at 7:30 PM is less than an hour off: in an hour, 8:30 PM.
        assertEquals(at(12,18,20,30),found("I'll write tonight.",at(12,18,19,30))?.second)
        // Before 5 AM "tomorrow" is the coming morning; a weekday is the next one; the weekend on a Saturday is Sunday.
        assertEquals(at(12,18,9),found("I'll write tomorrow.",at(12,18,2))?.second)
        assertEquals(at(12,25,9),found("I'll write on Friday.",at(12,18,10))?.second)
        assertEquals(at(12,20,9),found("I'll write this weekend.",at(12,19,10))?.second)
        assertEquals(at(12,19,9),found("I'll write this weekend.")?.second)
        assertEquals("I'll write this evening." to at(12,18,20),found("I'll write this evening.",at(12,18,10)))
        // Writing this down is something else.
        assertNull(found("I'll write this down tomorrow."))
    }

    @Test fun notPromisesToWrite(){
        val replies=listOf("I'll write when I can.","I'll write soon.","I'll write.","I wrote to you yesterday.","Will you write tomorrow?",
            "If you like, I'll write tomorrow.","Maybe I'll write tomorrow.","Shall I write tomorrow?","\"I'll write tomorrow,\" she said.",
            "“I'll write tomorrow,” I told the postman.","Write to me tomorrow!","You'll write tomorrow, I hope.","She'll write tomorrow.",
            "Let me know if you want me to write tomorrow.","I'll write it down tomorrow.","I'll write that down for you tomorrow.",
            "I'll write up the notes tomorrow.","I'd write tomorrow if I could.","I won't write tomorrow.","I could write tomorrow.",
            "I'll write a list of the plants tomorrow.","I'll write a poem about it tomorrow.","I'll write you a poem tomorrow.",
            "I'll write more of my novel tomorrow.","I'll write the rest tonight.","I'll get back to my book tomorrow.",
            "I'll write more about that sometime.","I'll write tomorrow if I have time.","I'll write tomorrow unless you'd rather I didn't.",
            "I'll probably write tomorrow.","Do you want me to write tomorrow?","I'm writing to you from the train.",
            "Here's what I'll write tomorrow: nothing.","Tomorrow, I'll be busy writing.","")
        for(reply in replies)assertNull(reply,found(reply))
        // A reply that promises to look something up writes back with that letter: its promise to write yields.
        for(reply in listOf("I'll look into it and write you tomorrow.","I'll find out about the ferry. I'll write you tomorrow.",
                "I'll check the timetable and write tomorrow.","I'll see what I can find and get back to you tomorrow.",
                "Let me look into the ferry times; I'll write tomorrow.",
                // However she looks into it, as an errand reads it: one letter, not an errand's and Write first's too.
                "I'll do my best to find out when the ferry runs, and I'll write to you tomorrow.",
                "I'll poke around in the archives, and I'll write to you tomorrow.",
                "I'll do some digging on the ferry company, and I'll write to you on Monday."))
            assertNull(reply,found(reply))
        // Checking in is writing, not looking something up; nor is checking her own diary.
        assertEquals("I'll check in tomorrow." to at(12,18,9),found("I'll check in tomorrow."))
        assertEquals("the dates" to at(12,18,9),found("I'll check my diary. I'll write tomorrow about the dates."))
    }

    // A reply as chat sees it: hers, to a letter, finished, and not excluded from context.
    @Test fun aReplyAsChatSeesIt(){
        val e=Exchange("r","Big interview at ten.","Good luck! I'll write tomorrow about how it went.",posted=night)
        fun book(vararg letters:Exchange,marks:Map<String,Marking> = emptyMap())=
            LetterBook("b","prompt",letters.toList(),0,listOf("prompt"),memory=MemoryProfile(marks=marks))
        val b=book(e)
        assertEquals("how it went" to at(12,18,9),letterPromise(b,e,zone)?.let{it.topic to it.due})
        assertEquals("r",b.letterPromiseReply()?.id)
        assertNull(letterPromise(book(e,marks=mapOf("r" to Marking.EXCLUDE)),e,zone))
        assertNull(letterPromise(b,e.copy(answer=null),zone))
        val own=Exchange("w","","I'll write tomorrow about the snow.",outgoing=true,posted=night)
        assertNull(letterPromise(b,own,zone))
        assertEquals("r",book(e,own).letterPromiseReply()?.id)
    }

    // agenda/promised/<turn> holds the plan's id, or "no" once cancelled or refused.
    @Test fun theLineUnderTheReply(){
        val plan=Plan("p","b","how it went",at(12,18,9),"wake",origin="model")
        assertEquals(AgendaPromiseLine.KEPT,agendaPromiseLine(true,true,true,"p",plan))
        // Kept, it stays under the reply wherever it is, while the plan is open.
        assertEquals(AgendaPromiseLine.KEPT,agendaPromiseLine(false,true,true,"p",plan))
        for(state in listOf("written","quiet","cancelled","superseded","expired","paused"))
            assertEquals(state,AgendaPromiseLine.NONE,agendaPromiseLine(true,true,true,"p",plan.copy(state=state)))
        assertEquals(AgendaPromiseLine.NONE,agendaPromiseLine(true,true,true,"p",null))
        assertEquals(AgendaPromiseLine.NONE,agendaPromiseLine(true,true,false,"no",null))
        // Write first off for the profile: the way to turn it on, under her newest reply only, and not while the breaker is off.
        assertEquals(AgendaPromiseLine.TURN_ON,agendaPromiseLine(true,true,false,"",null))
        assertEquals(AgendaPromiseLine.NONE,agendaPromiseLine(false,true,false,"",null))
        assertEquals(AgendaPromiseLine.NONE,agendaPromiseLine(true,false,false,"",null))
        // Her time has passed: turning Write first on would keep nothing (keepLetterPromise), so no line offers it.
        assertEquals(AgendaPromiseLine.NONE,agendaPromiseLine(true,true,false,"",null,ahead=false))
        // Write first on and nothing kept yet: chat keeps it as soon as it is free, so there is nothing to show.
        assertEquals(AgendaPromiseLine.NONE,agendaPromiseLine(true,true,true,"",null))
        assertEquals("tomorrow at 9 AM",letterPromiseAt(at(12,18,9),night,zone))
        assertEquals("on Tuesday at 9 AM",letterPromiseAt(at(12,22,9),night,zone))
    }
}
