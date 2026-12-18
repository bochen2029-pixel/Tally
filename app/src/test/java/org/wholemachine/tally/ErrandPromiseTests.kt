package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Her promise to look into something (ErrandPromise.kt, design-015 #1). Zone America/Chicago; December 18, 2026 is a
// Friday. Most replies come on Thursday at 10:47 PM, as her long letter does in the design's day.
class ErrandPromiseTests {
    private val zone=ZoneId.of("America/Chicago")
    private fun at(m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(2026,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private val night=at(12,17,22,47)
    private val ferry="Could you find out when the ferry to Madeline Island runs in winter?"
    private val ferryAsked="When the ferry to Madeline Island runs in winter?"
    private fun found(reply:String,letter:String="",t:Long=night)=errandPromise(reply,letter,t,zone)?.let{it.question to it.due}

    @Test fun theDesignsPromise(){
        val p=errandPromise("I'll look into the ferry times and write you in the morning.","",night,zone)!!
        assertEquals("The ferry times",p.question)
        assertEquals(at(12,18,8),p.due)
        assertEquals("I'll look into the ferry times and write you in the morning.",p.sentence)
        // Among other sentences, with a curly apostrophe: the sentence that promises.
        val q=errandPromise("What a question! I’ll look into the ferry times and write you in the morning. Sleep well.",ferry,night,zone)!!
        assertEquals("I'll look into the ferry times and write you in the morning.",q.sentence)
        assertEquals("The ferry times",q.question)
    }

    @Test fun promisesAndWhatTheyLookInto(){
        val morning=at(12,18,8)
        val inAnHour=night+3_600_000L
        val cases=listOf(
            Triple("Of course. I'll look into it and write you tomorrow.",ferry,ferryAsked to morning),
            Triple("Let me find out.","When does the ferry stop running for the winter?","When does the ferry stop running for the winter?" to morning),
            Triple("I'll check the timetable tonight.","","The timetable" to inAnHour),
            Triple("I'll find out whether the museum opens on Mondays.","","Whether the museum opens on Mondays" to morning),
            Triple("I'll find out when the ferry leaves and write you in the morning.","","When the ferry leaves" to morning),
            Triple("Tomorrow I'll look into the ferry times.","","The ferry times" to morning),
            Triple("I'll look into it by Friday.",ferry,ferryAsked to morning),
            Triple("I'll look into the ferry times for you first thing tomorrow.","","The ferry times" to morning),
            Triple("I'll research the history of the lighthouse this weekend.","","The history of the lighthouse" to at(12,19,8)),
            Triple("I'll double-check the opening hours in the morning.","","The opening hours" to morning),
            Triple("I'll see what I can find out about the old mill.","","The old mill" to morning),
            Triple("I'll see what I can find.",ferry,ferryAsked to morning),
            Triple("I’ll dig into the archives on Monday and let you know.","","The archives" to at(12,21,8)),
            Triple("I'm going to look into the night train, and I'll write you tomorrow evening.","","The night train" to at(12,18,20)),
            Triple("I will find out more about the bridge.","","The bridge" to morning),
            Triple("Let me look into whether the sleeper still stops in Dijon.","","Whether the sleeper still stops in Dijon" to morning),
            Triple("I'll look it up.","Do you know when the library closes on Saturdays?","When the library closes on Saturdays?" to morning),
            Triple("I'll do some digging on the ferry company next week.","","The ferry company" to at(12,21,8)),
            Triple("I'll look into your question properly and get back to you.",ferry,ferryAsked to morning),
            Triple("Good night! I'll look into the bus routes, then write.","","The bus routes" to morning),
            Triple("I'm off to bed; I'll look into it tomorrow.",ferry,ferryAsked to morning),
            Triple("I'll find out tomorrow whether the market is open on Christmas Eve.","","Whether the market is open on Christmas Eve" to morning),
            Triple("I'll check whether the pass is open and write you in an hour.","","Whether the pass is open" to inAnHour),
            Triple("I'll look up the recipe tonight.","","The recipe" to inAnHour),
            Triple("I promise I'll look into the ferry times.","","The ferry times" to morning),
            Triple("I'll try to find out who built the lighthouse.","","Who built the lighthouse" to morning),
            Triple("I'll check on the ferry company's winter schedule before Friday.","","The ferry company's winter schedule" to morning),
            Triple("I'll quickly check what the ferry costs and write you within the hour.","","What the ferry costs" to inAnHour),
            Triple("I'll dig up what I can about the old mill.","","The old mill" to morning),
            Triple("I'll look into the ferry times later today.","","The ferry times" to inAnHour),
            Triple("Leave it with me — I'll find out.",ferry,ferryAsked to morning),
            Triple("I'll look into it first thing and report back.",ferry,ferryAsked to morning),
            Triple("I shall look into the matter of the missing letters.","","The matter of the missing letters" to morning),
            Triple("I'll look into the train strike — it may affect your trip.","","The train strike" to morning),
            Triple("Let me see what I can dig up on the old lighthouse keeper.","","The old lighthouse keeper" to morning),
            Triple("I'm going to find out what happened to the old mill, and I'll write you on Saturday.","","What happened to the old mill" to at(12,19,8)),
            Triple("I'll look into it tonight and write you tomorrow.",ferry,ferryAsked to morning),
            Triple("Let me check what time the ferry leaves.","","What time the ferry leaves" to morning),
            Triple("I'll find out whether you need a visa for Norway.","","Whether you need a visa for Norway" to morning),
            Triple("I'll look into it later.",ferry,ferryAsked to morning),
            Triple("I'll look into the ferry. I'll also check the bus.","","The ferry" to morning),
            // With a promise to write in the same sentence (AgendaPromiseTests: that one yields to this).
            Triple("I'll do my best to find out when the ferry runs, and I'll write to you tomorrow.","","When the ferry runs" to morning),
            Triple("I'll poke around in the archives, and I'll write to you tomorrow.","","The archives" to morning))
        for((reply,letter,want) in cases)assertEquals(reply,want,found(reply,letter))
    }

    @Test fun theTimeSheNamed(){
        // Tonight at 8 while it is ahead; past it, in an hour.
        assertEquals("The timetable" to at(12,18,20),found("I'll check the timetable tonight.","",at(12,18,12)))
        // Before 5 AM, "in the morning" and "tomorrow" are the coming morning.
        assertEquals("The ferry times" to at(12,18,8),found("I'll look into the ferry times and write you in the morning.","",at(12,18,1,30)))
        assertEquals("The ferry times" to at(12,18,8),found("I'll look into the ferry times tomorrow.","",at(12,18,1,30)))
        // The weekend on a Saturday is Sunday; a Friday said on a Friday is next week's.
        assertEquals("The ferry times" to at(12,20,8),found("I'll look into the ferry times this weekend.","",at(12,19,10)))
        assertEquals("The ferry times" to at(12,25,8),found("I'll look into the ferry times on Friday.","",at(12,18,10)))
        assertEquals("The ferry times" to at(12,18,11,5),found("I'll look into the ferry times in an hour.","",at(12,18,10,5)))
        // Nothing named: tomorrow at 8 AM.
        assertEquals("The ferry times" to at(12,19,8),found("I'll look into the ferry times.","",at(12,18,10)))
        // Tomorrow afternoon is 2 PM, not the morning.
        assertEquals(ferryAsked to at(12,18,14),found("I'll look into it and write you tomorrow afternoon.",ferry))
        assertEquals("The ferry times" to at(12,18,14),found("I'll look up the ferry times tomorrow afternoon."))
    }

    @Test fun notPromises(){
        val replies=listOf(
            "If you like, I could look into the ferry times." to "",
            "I could look into it if you want." to ferry,
            "Would you like me to look into it?" to ferry,
            "Shall I find out whether the ferry runs?" to "",
            "Do you want me to check the timetable?" to "",
            "Maybe I'll look into it someday." to ferry,
            "Perhaps I'll find out more about it tomorrow." to ferry,
            "He said, \"I'll look into the ferry times,\" and never did." to "",
            "“I'll look into it,” she said." to ferry,
            "She wrote, “I'll look into it. I promise.” Then she forgot." to ferry,
            "I looked into the ferry times yesterday." to "",
            "I found out the ferry stops in winter." to "",
            "You'll find out soon enough." to "",
            "I won't look into it." to ferry,
            "I'll check in with you tomorrow." to ferry,
            "I'll check back later." to ferry,
            "I'll check on you tomorrow evening." to "",
            "I'll check on him tomorrow." to ferry,
            "Let me know if you'd like me to look into it." to ferry,
            "I'll look into your eyes and see the answer." to "",
            "I'll look into the fire for a while and think of you." to "",
            "I'll think about it." to ferry,
            "I'll write tomorrow." to ferry,
            "Let me know what you find out." to "",
            "I'd look into it if I were you." to ferry,
            "I can look into it if you'd like." to ferry,
            "I'll look into it if I have time." to ferry,
            "I'll find out eventually, I suppose." to ferry,
            "I'll find out soon enough." to ferry,
            "I'll find out when you tell me." to "",
            "I'll find out what you think when you write." to "",
            "Here's what I'll look into next: nothing." to "",
            "I'll look into it?" to ferry,
            "I'll look into it, unless you'd rather I didn't." to ferry,
            "Should I look into the ferry times for you?" to "",
            "I'll probably look into it tomorrow." to ferry,
            "I'll look into myself and find the answer." to "",
            "I would look into it, but I can't." to ferry,
            "Looking into ferry times all evening was fun." to "",
            // A gaze up, not a look-up; her own understanding; what the writer will tell her.
            "Tonight I'll look up at the stars and think of you." to "",
            "I'll look up at the sky tonight and think of you." to ferry,
            "I'll look up from my book now and then." to "",
            "Let me check that I've understood you." to "",
            "Let me check I have this right." to ferry,
            "I'll find out how it ends when you write." to "",
            "I'll find out tomorrow how it went." to ferry,
            "Let me find out what you meant." to "",
            "" to ferry)
        for((reply,letter) in replies)assertNull(reply,found(reply,letter))
        // "It" with nothing asked in the letter: nothing to look into. A question about her or the writer isn't one.
        assertNull(found("I'll look into it.","How was your day?"))
        assertNull(found("Let me check.",""))
        assertNull(found("I'll look into it.","The aurora was out last night. Did you see it?"))
    }

    @Test fun whatTheWriterAsked(){
        assertEquals(ferryAsked,errandAsked(ferry))
        assertEquals("When does the ferry stop running for the winter?",errandAsked("We loved the island. When does the ferry stop running for the winter?"))
        assertEquals("Whether the bridge is open in January?",errandAsked("Do you happen to know whether the bridge is open in January?"))
        assertNull(errandAsked("How are you? What do you think of the plan?"))
        assertNull(errandAsked("No questions today."))
    }

    // A reply as chat sees it: hers, to a letter, finished, without sources, and not excluded from context.
    @Test fun aReplyAsChatSeesIt(){
        val promise="I'll look into the ferry times and write you in the morning."
        val e=Exchange("r",ferry,promise,posted=night)
        fun book(vararg letters:Exchange,marks:Map<String,Marking> = emptyMap())=
            LetterBook("b","prompt",letters.toList(),0,listOf("prompt"),memory=MemoryProfile(marks=marks))
        val b=book(Exchange("a","an early note","an early reply",posted=night-86_400_000L),e)
        assertEquals("The ferry times" to at(12,18,8),errandPromise(b,e,zone)?.let{it.question to it.due})
        assertEquals("r",b.errandPromiseReply()?.id)
        // A reply that used the web or saved records has Check again under it instead, and an excluded one goes nowhere.
        assertNull(errandPromise(b,e.copy(webRefs="[]"),zone))
        assertNull(errandPromise(b,e.copy(recordRefs="mail-1"),zone))
        assertNull(errandPromise(b,e.copy(browserTurn=true),zone))
        assertNull(errandPromise(book(e,marks=mapOf("r" to Marking.EXCLUDE)),e,zone))
        // Her own letters (an errand's, Write first's) aren't replies, and a letter without a reply has nothing.
        val own=Exchange(ERRAND_ID+"x","",promise,outgoing=true,posted=night)
        assertNull(errandPromise(b,own,zone))
        assertNull(errandPromise(b,Exchange("p",ferry),zone))
        assertEquals("r",book(e,own).errandPromiseReply()?.id)
        assertEquals("a",book(Exchange("a","an early note","an early reply"),Exchange("p","pending")).errandPromiseReply()?.id)
    }

    // A reply offers once: its receipt holds the errand's id, or "no" once declined or cancelled.
    @Test fun theLineUnderTheReply(){
        fun errand(state:String)=Errand(ERRAND_ID+"e","b",night,"look","The ferry times",at(12,18,8),1,state=state,reply="r")
        assertEquals(ErrandPromiseLine.OFFER,errandPromiseLine(true,true,"",null))
        assertEquals(ErrandPromiseLine.TURN_ON,errandPromiseLine(true,false,"",null))
        // Only her newest reply offers; an older one keeps its line only once kept.
        assertEquals(ErrandPromiseLine.NONE,errandPromiseLine(false,true,"",null))
        assertEquals(ErrandPromiseLine.PLANNED,errandPromiseLine(false,true,ERRAND_ID+"e",errand("planned")))
        assertEquals(ErrandPromiseLine.PLANNED,errandPromiseLine(true,true,ERRAND_ID+"e",errand("planned")))
        assertEquals(ErrandPromiseLine.UNDER_WAY,errandPromiseLine(true,true,ERRAND_ID+"e",errand("running")))
        assertEquals(ErrandPromiseLine.UNDER_WAY,errandPromiseLine(true,true,ERRAND_ID+"e",errand("ready")))
        assertEquals(ErrandPromiseLine.FAILED,errandPromiseLine(true,true,ERRAND_ID+"e",errand("failed")))
        // Errands turned off for the profile hold it: no "writes back tomorrow at 8 AM", the way to turn them on instead.
        assertEquals(ErrandPromiseLine.TURN_ON,errandPromiseLine(true,false,ERRAND_ID+"e",errand("planned")))
        assertEquals(ErrandPromiseLine.TURN_ON,errandPromiseLine(false,false,ERRAND_ID+"e",errand("planned")))
        // Done (its letter is in chat), cancelled, gone, declined: nothing, and never an offer again.
        for(state in listOf("done","cancelled"))assertEquals(state,ErrandPromiseLine.NONE,errandPromiseLine(true,true,ERRAND_ID+"e",errand(state)))
        assertEquals(ErrandPromiseLine.NONE,errandPromiseLine(true,true,ERRAND_ID+"e",null))
        assertEquals(ErrandPromiseLine.NONE,errandPromiseLine(true,true,"no",null))
        assertEquals(ErrandPromiseLine.NONE,errandPromiseLine(true,false,"no",null))
    }

    @Test fun whenTheLineSaysIt(){
        val p=errandPromise("I'll look into the ferry times and write you in the morning.","",night,zone)!!
        // The time she named while it is ahead; once it has passed, in an hour.
        assertEquals(at(12,18,8),errandPromiseDue(p,night+60_000L))
        assertEquals(at(12,18,9,30),errandPromiseDue(p,at(12,18,8,30)))
        assertEquals("tomorrow 8 AM",errandPromiseWhen(at(12,18,8),night,zone,java.util.Locale.US))
        assertEquals("today 8 AM",errandPromiseWhen(at(12,18,8),at(12,18,7),zone,java.util.Locale.US))
        assertEquals("Monday 8 AM",errandPromiseWhen(at(12,21,8),night,zone,java.util.Locale.US))
        assertEquals("tomorrow at 8 AM",errandPromiseAt(at(12,18,8),night,zone))
        assertEquals("on Monday at 8 AM",errandPromiseAt(at(12,21,8),night,zone))
    }
}
