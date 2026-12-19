package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test

// Regression tests for the Agenda and Write first, from the functional review of the core.
class AgendaTests {
    // A reminder or a to-do the writer asked for in a letter was dropped while any check-in was open.
    @Test fun aReminderIsKeptWhileACheckInIsOpen(){
        val open=listOf(Plan("w","b","the winter question",2_000,"wake",origin="model"))
        fun asked(mode:String)=Plan("n","b","call the dentist",if(mode=="todo")null else 3_000L,mode,origin="model")
        assertFalse(secondFollowUp(asked("alert"),open))
        assertFalse(secondFollowUp(asked("todo"),open))
        // Still one automatic follow-up at a time, whoever scheduled the open one.
        assertTrue(secondFollowUp(asked("wake"),open))
        assertTrue(secondFollowUp(asked("wake"),listOf(open[0].copy(origin="me"))))
        // A finished one no longer counts, and the writer's own items are never refused.
        for(state in listOf("written","quiet","cancelled","paused","expired"))
            assertFalse(state,secondFollowUp(asked("wake"),listOf(open[0].copy(state=state))))
        assertFalse(secondFollowUp(asked("wake"),listOf(Plan("r","b","tea",1_000,"alert"),Plan("t","b","milk",null,"todo"))))
        assertFalse(secondFollowUp(asked("wake").copy(origin="me"),open))
    }

    // design-checkin: a letter handed to Write first (writeFirst) is a wake plan of hers, so the one open automatic letter
    // per correspondence holds both ways: none is taken while the planner's return is open, and the planner adds none
    // while that letter waits to be written. The writer's reminders and to-dos are still saved.
    @Test fun oneOpenLetterOfHersEitherWay(){
        val planned=Plan("r","b","the winter question",2_000,"wake",origin="model")
        val handed=Plan("checkin-1","b","a Friday-afternoon letter of your own",3_000,"wake",origin="model")
        assertTrue(secondFollowUp(handed,listOf(planned)))
        assertTrue(secondFollowUp(planned.copy(id="r2"),listOf(handed)))
        assertFalse(secondFollowUp(handed,listOf(planned.copy(state="written"))))
        assertFalse(secondFollowUp(handed,listOf(planned.copy(state="held"))))
        assertFalse(secondFollowUp(handed,emptyList()))
        assertFalse(secondFollowUp(Plan("n","b","call the dentist",4_000,"alert",origin="model"),listOf(handed)))
        assertFalse(secondFollowUp(Plan("t","b","buy milk",null,"todo",origin="model"),listOf(handed)))
    }

    // A Write first letter landed on a paused return, which then lost Answer now and never went along with the
    // writer's next letter. One that landed while Answer now was being written left that letter stuck.
    @Test fun aWriteFirstLetterWaitsForAPausedReturn(){
        val t=1_800_000_000_000L
        fun book(last:Exchange,queued:List<String> = emptyList())=LetterBook("b","prompt",
            listOf(Exchange("a","an early note","an early reply"),last),0,listOf("prompt"),queued=queued)
        val post=Pause(Move.LATER,Basis.LETTER,t,t+4*3_600_000L)
        val wait=Pause(Move.WAIT,Basis.MORE,t,t+30_000L)
        // Between turns: after a reply, another letter from Tally or a letter set aside.
        assertTrue(book(Exchange("l","hello","a reply")).openToALetter())
        assertTrue(book(Exchange("o","",answer="a letter",outgoing=true)).openToALetter())
        assertTrue(book(Exchange("s","set aside",abandoned=true)).openToALetter())
        // After a letter Tally left unanswered, or one a new prompt closed.
        assertTrue(book(Exchange("l","good night",pause=Pause(Move.QUIET,Basis.CLOSING,t))).openToALetter())
        assertTrue(book(Exchange("l","a long letter",pause=post.copy(state=PauseState.CONTINUED))).openToALetter())
        // A reply still to come by itself.
        assertFalse(book(Exchange("l","a long letter",pause=post)).openToALetter())
        assertFalse(book(Exchange("l","one more thing…",pause=wait)).openToALetter())
        // A paused return: Cancel return, a draft, another profile, a budget of None.
        assertFalse(book(Exchange("l","a long letter",pause=post.copy(state=PauseState.HELD))).openToALetter())
        assertFalse(book(Exchange("l","one more thing…",pause=wait.copy(state=PauseState.HELD))).openToALetter())
        // A reply being written after Answer now, a letter with no reply yet, a failed one and waiting parts.
        assertFalse(book(Exchange("l","a long letter",pause=post.copy(state=PauseState.CLAIMED))).openToALetter())
        assertFalse(book(Exchange("l","hello")).openToALetter())
        assertFalse(book(Exchange("l","hello",failure="Offline.")).openToALetter())
        assertFalse(book(Exchange("l","hello","a reply"),listOf("a part")).openToALetter())
        // The tape applies the same rule when it claims the item and when it writes the letter. A pause that
        // Answer now has claimed reads as none there.
        assertFalse(errandMayFollow("ask",null))
        assertFalse(errandMayFollow("ask",post.copy(state=PauseState.HELD)))
        assertTrue(errandMayFollow("ask",Pause(Move.QUIET,Basis.SPACE,t)))
    }

    // Answer now and an automatic return claim a letter without writing a tape line. A Write first letter filed then
    // sat inside the open exchange, and that exchange's reply could never be saved.
    @Test fun aWriteFirstLetterNeverLandsInsideAnOpenExchange(){
        val t=1_800_000_000_000L
        val post=Pause(Move.LATER,Basis.LETTER,t,t+4*3_600_000L)
        // As Tape.claim and Tape.closePlan read the tape: the newest line, and a claimed pause reads as none.
        // Pending or claimed (ask), being retried (retry) or failed and awaiting Retry (failed): held.
        for(tail in listOf("ask","retry","failed"))assertFalse(tail,errandMayFollow(tail,null))
        for(tail in listOf(null,"reply","outreach","aside"))assertTrue("$tail",errandMayFollow(tail,null))
        // As the worker reads the letters it loaded.
        fun book(last:Exchange)=LetterBook("b","prompt",listOf(Exchange("a","an early note","an early reply"),last),0,listOf("prompt"))
        for(state in listOf(PauseState.CLAIMED,PauseState.AUTOMATIC))
            assertFalse(state.name,book(Exchange("l","a long letter",pause=post.copy(state=state))).openToALetter())
        assertFalse(book(Exchange("l","a long letter",failure="Interrupted.",pause=post.copy(state=PauseState.AUTOMATIC))).openToALetter())
        // Once that reply is saved, the next letter may follow.
        assertTrue(book(Exchange("l","a long letter","the reply",pause=post.copy(state=PauseState.CLAIMED))).openToALetter())
    }

    // A quiet answer wrapped in a sentence ("Nothing to add today. [PASS]") was delivered as a letter with the token in
    // it, because only an answer starting with [PASS] counted (found by the check-in design's dry run).
    @Test fun aQuietAnswerIsQuietWhereverThePassStands(){
        for(m in listOf("[PASS]","[PASS] Nothing to add.","Nothing to add today. [PASS]","Let it rest.\n\n[pass]","[ PASS ]",""," \n"))
            assertTrue(m,passedQuietly(m))
        for(m in listOf("Good luck at ten.","He passed the exam!","A pass at move 40 surprised me.","PASS the salt, please."))
            assertFalse(m,passedQuietly(m))
    }
}
