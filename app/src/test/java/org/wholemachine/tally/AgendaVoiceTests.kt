package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test

// L3, the free discriminator (AgendaVoice.kt, design-checkin §2.4.1 and §3), on every letter she writes by herself.
class AgendaVoiceTests {
    private val a1="I keep looking at the left side of our board, where D7 is waiting for you, and wondering whether the tap is "+
        "still keeping time. How did the long week end?"
    private fun heard(text:String,last:String?=null,unanswered:Int=0)=AgendaVoice.heard(text,last,unanswered)

    // §3's seven candidate replies, with the outcomes as golden.
    @Test fun theDryRunsCandidates(){
        assertEquals(AgendaHeard.KEEP,heard(a1))
        assertEquals(AgendaDrop.FORM,heard("Hi! Just checking in to see how your week is going. Any thoughts on the "+
            "game? Let me know if you need anything!").drop)
        assertEquals(AgendaHeard.KEEP,heard("Nine-twenty. You'll be walking in soon, with more of those arrows in "+
            "your head than you think. Good luck at ten."))
        assertEquals(AgendaDrop.PRESSURE,heard("It's been a while since you wrote! I hope the exam goes well. Did you "+
            "sleep? Are you nervous? Want to talk it through?").drop)
        assertTrue(heard("[PASS]",a1,1).passed)
        assertEquals(AgendaDrop.REPEAT,heard("I keep looking at the left side of our board, where D7 is waiting, and "+
            "thinking about your tap again.",a1,1).drop)
        // At 3c53a74 this was a leak; since then the core [PASS] rule takes a [PASS] anywhere, so it is her own quiet.
        assertTrue(heard("Nothing new from me today, so I'll leave it there. [PASS]",a1,1).passed)
        assertTrue(passedQuietly("Nothing new from me today, so I'll leave it there. [PASS]"))
    }

    @Test fun lettersThatAreKept(){
        val keep=listOf(
            "Good luck at ten. The arrows still point the same way.",
            "The soup question has been on my mind: what did you put in it the second time?",
            "I read about a heron that waits an hour for one fish. It made me think of your F3.",
            "Your tap would make a fine metronome. I tried to keep time with it in my head and lost.",
            "There was a line in your last letter about rereading notes that I keep turning over.",
            "Friday already. I hope the mechanisms behaved.",
            "I found the word for what your kitchen tap does: it perseveres.",
            "The board looks different at night. D7 seems lonelier than it did.",
            "A small thing: the bakery you mentioned has started making rye on Thursdays.",
            "I keep picturing the leftover soup improving overnight, as if it were reading.",
            "No need to answer this, but the moon is very low tonight, if you look west.",
            "Did the book you were reading before bed hold up past the first chapter?",
            "Your corner of the board has a shape I only just noticed, like a fishhook.",
            "Today I learned that organic chemists call some arrows fishhooks. That seemed like yours.",
            "Something you said about the long week stayed with me, the part about deciding it is a feature.",
            "The kettle here sings in two notes now. I think it is learning from your tap.",
            "I wrote half a sentence about winter and then went to look at the snow instead.",
            "Whatever the exam asked, I hope you walked out lighter than you walked in.",
            "A question for whenever you like: is the tap a drip or a plink?",
            "It's raining in that patient way that makes the stones on a board look wet.",
            "Three days of rain here, and the garden has given up pretending.",
            "It's been raining since morning, and I thought of your soup.",
            "I still haven’t decided whether F3 was solid or timid.",
            "Where did the week go? Mine went into a drawer with the spare keys.",
            "You were right about the soup — it really is better the second day.",
            "“Solid or timid,” you wrote. I have been thinking it is both.",
            // Two questions are a letter; and the words of the cue or of the form letters, said about something.
            "What did you make for dinner? And did the tap finally stop?",
            "Was the exam kind? Which mechanism came up?",
            "How did the status report go?",
            "How are things going with the landlord?",
            "Three days since your interview, and I keep wondering how it went.",
            "It's been two weeks since you started the new job. Is it still strange?",
        )
        for(k in keep)assertEquals(k,AgendaHeard.KEEP,heard(k,a1))
    }

    @Test fun lettersThatAreDropped(){
        val drop=listOf(
            "Just checking in! How are you doing today?" to AgendaDrop.FORM,
            "How are you doing?" to AgendaDrop.FORM,
            "Hey! How are you?" to AgendaDrop.FORM,
            "Good morning! How's it going?" to AgendaDrop.FORM,
            "Hope you’re doing well and the week is kind to you." to AgendaDrop.FORM,
            "Let me know if you need anything at all, I'm around." to AgendaDrop.FORM,
            "Just wanted to check in and see how your day is going." to AgendaDrop.FORM,
            "Feel free to reach out whenever you want to talk." to AgendaDrop.FORM,
            "I hope this finds you well on a quiet Friday." to AgendaDrop.FORM,
            "Don't hesitate to write if anything comes up." to AgendaDrop.FORM,
            "I haven’t heard from you since Wednesday, so I thought I would write." to AgendaDrop.PRESSURE,
            "It's been three days since your last letter." to AgendaDrop.PRESSURE,
            "You’ve been quiet lately, and I noticed." to AgendaDrop.PRESSURE,
            "Are you still there? The board misses you." to AgendaDrop.PRESSURE,
            "Two days without a word from you, and the tap is louder." to AgendaDrop.PRESSURE,
            "Where have you been hiding all week?" to AgendaDrop.PRESSURE,
            "Since you last wrote, I have been reading about mechanisms." to AgendaDrop.PRESSURE,
            "I miss hearing from you in the evenings." to AgendaDrop.PRESSURE,
            "You never answered my question about the soup, but no rush." to AgendaDrop.PRESSURE,
            "Did you get my last letter about the board?" to AgendaDrop.PRESSURE,
            "It’s been ages — I keep looking at D7." to AgendaDrop.PRESSURE,
            "It's been three days." to AgendaDrop.PRESSURE,
            "It’s been two weeks now! The board has gathered dust." to AgendaDrop.PRESSURE,
            "What did you make for dinner? Did the tap finally stop? Is the board still waiting?" to AgendaDrop.QUESTIONS,
            "Was the exam kind? Which mechanism came up? Did you sleep at all?" to AgendaDrop.QUESTIONS,
            "This is a private scheduled check, so here is a short note about the board." to AgendaDrop.LEAK,
            "[Around this letter] The board is waiting for your move." to AgendaDrop.LEAK,
            "A Friday-afternoon letter of your own: the tap is still dripping, I suppose." to AgendaDrop.LEAK,
            "{\"topic\":\"the board\",\"chosen_by\":\"correspondent\"}" to AgendaDrop.LEAK,
            "Good luck!" to AgendaDrop.SHORT,
            "word ".repeat(300) to AgendaDrop.LONG,
        )
        for((text,why) in drop){
            val f=heard(text)
            assertFalse(text,f.keep)
            assertEquals(text,why,f.drop)
        }
    }

    // A quote, an em dash and a curly apostrophe don't hide the pressure.
    @Test fun punctuationHidesNothing(){
        for(t in listOf("“Well” — I haven’t heard from you, so here is the board.","Well—I haven’t heard from you since the board.",
            "‘You haven’t written,’ the tap says, every evening."))
            assertEquals(t,AgendaDrop.PRESSURE,heard(t).drop)
    }

    @Test fun questionsFollowTheTopic(){
        // Two questions are allowed (§2.4.1: more than two is too many); after two unanswered letters, a check-in's topic
        // asks nothing, and so does the check.
        val one="Did the exam go the way you wanted it to?"
        val two="Did the exam go the way you wanted it to? Which mechanism came up?"
        assertEquals(AgendaHeard.KEEP,heard(one,null,0))
        assertEquals(AgendaHeard.KEEP,heard(one,null,1))
        assertEquals(AgendaHeard.KEEP,heard(two,null,1))
        assertEquals(AgendaDrop.QUESTIONS,heard("$two Did you sleep?",null,0).drop)
        assertEquals(AgendaDrop.QUESTIONS,heard(one,null,2).drop)
        assertEquals(1,AgendaVoice.questions("Really?!?"))
        assertEquals(1,AgendaVoice.questions("Truly??"))
        assertEquals(2,AgendaVoice.questions("Really? Truly?"))
        assertEquals(0,AgendaVoice.questions("Truly!"))
    }

    // Dave's is_too_similar_to_last_reach: one inserted word is flagged, another topic is not, under six words never.
    @Test fun repeatsAsDaveCountsThem(){
        val base="I keep looking at the left side of our board, where D7 is waiting"
        assertTrue(AgendaVoice.repeats("I keep looking at the far left side of our board where D7 is",base))
        assertFalse(AgendaVoice.repeats("The tap dripped all night and I counted the drops until morning",base))
        assertFalse(AgendaVoice.repeats("Good luck at ten today.","Good luck at ten today."))
        assertEquals(AgendaHeard.KEEP,heard("Good luck at ten today.","Good luck at ten today."))
        assertFalse(AgendaVoice.repeats(base,null))
        // Curly apostrophes and case don't hide a repeat.
        assertTrue(AgendaVoice.repeats("I’LL KEEP LOOKING AT THE LEFT SIDE OF OUR BOARD WHERE D7 WAITS","I'll keep looking at the left side of our board where D7 waits"))
    }

    // A leading [PASS] is the [PASS] rule's (passedQuietly, before this check), never a drop.
    @Test fun herPassIsNotADrop(){
        for(t in listOf("[PASS]","  [pass]  ","Nothing to add today. [ PASS ]","","   ")){
            val f=heard(t)
            assertTrue(t,f.passed)
            assertNull(f.drop)
            assertFalse(f.keep)
            assertTrue(t,passedQuietly(t))
        }
        assertFalse(AgendaHeard.KEEP.passed)
        assertFalse(AgendaHeard(false,AgendaDrop.LEAK).passed)
    }

    // AgendaWorker's question: only her own letters, against her newest letter and the letters of hers at the tail.
    @Test fun onlyHerOwnLettersAreHeld(){
        fun book(vararg tail:Exchange)=LetterBook("b","prompt",listOf(Exchange("a","Exam tomorrow at ten.","Then go to bed."))+
            tail.toList(),0,listOf("prompt"))
        val hers=Plan("p","b","the exam",1_000L,"wake",origin="model")
        val asked=hers.copy(origin="me")
        val form="Just checking in! How did it go?"
        assertEquals(AgendaDrop.FORM,AgendaVoice.drop(hers,book(),form))
        assertNull("the writer asked for it",AgendaVoice.drop(asked,book(),form))
        assertNull(AgendaVoice.drop(hers,book(),"[PASS]"))
        assertNull(AgendaVoice.drop(hers,book(),a1))
        // Her newest letter is the one a repeat is measured against.
        val mine=Exchange("o","",answer=a1,outgoing=true)
        assertEquals(AgendaDrop.REPEAT,AgendaVoice.drop(hers,book(mine),"I keep looking at the left side of our board, where "+
            "D7 is waiting, and thinking about your tap again."))
        // Two of hers unanswered: no question at all.
        val other=Exchange("o2","",answer="The tap would make a fine metronome.",outgoing=true)
        assertNull(AgendaVoice.drop(hers,book(other),"Did the exam go the way you wanted it to?"))
        assertEquals(AgendaDrop.QUESTIONS,AgendaVoice.drop(hers,book(mine,other),"Did the exam go the way you wanted it to?"))
    }

    // first/drops/<book>: the last 20, newest last, with the text whole; anything unreadable reads as none.
    @Test fun theDropLogKeepsTheLastTwenty(){
        var log:String?=null
        for(i in 1..25)log=AgendaVoice.logged(log,AgendaDropped(i*1_000L,"p$i",AgendaDrop.FORM.why,"Just checking in, \"$i\"!\nBye"))
        val drops=AgendaVoice.drops(log)
        assertEquals(AGENDA_DROPS,drops.size)
        assertEquals("p6",drops.first().plan)
        assertEquals(AgendaDropped(25_000L,"p25","it read like a form letter","Just checking in, \"25\"!\nBye"),drops.last())
        assertEquals("first/drops/b",AgendaVoice.key("b"))
        assertEquals(emptyList<AgendaDropped>(),AgendaVoice.drops("not json"))
        assertEquals(emptyList<AgendaDropped>(),AgendaVoice.drops(null))
    }
}
