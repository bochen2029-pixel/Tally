package org.wholemachine.tally

import androidx.work.ExistingWorkPolicy
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class WagerTests {
    private val today=LocalDate.of(2026,12,17) // a Thursday
    private fun due(s:String)=wagerDue(s,today)

    @Test fun duePhrases(){
        assertEquals(LocalDate.of(2026,12,18),due("I bet he answers by Friday"))
        assertEquals(LocalDate.of(2026,12,18),due("I bet it rains tomorrow"))
        assertEquals(LocalDate.of(2026,12,24),due("The parcel arrives next week"))
        assertEquals(LocalDate.of(2026,12,31),due("They fix it by the end of the month"))
        assertEquals(LocalDate.of(2026,12,31),due("She calls by the end of the year"))
        assertEquals(LocalDate.of(2027,3,1),due("We finish by March"))
        assertEquals(LocalDate.of(2027,3,1),due("The ice holds until March"))
        assertEquals(LocalDate.of(2027,3,3),due("We finish by March 3"))
        assertEquals(LocalDate.of(2027,3,3),due("by the 3rd of March"))
        assertEquals(LocalDate.of(2026,12,20),due("in 3 days"))
        assertEquals(LocalDate.of(2027,1,7),due("in 3 weeks"))
        assertEquals(LocalDate.of(2027,3,17),due("in three months"))
        assertEquals(LocalDate.of(2026,12,24),due("I bet it snows before Christmas"))
        assertEquals(LocalDate.of(2026,12,25),due("by Christmas"))
        // Nothing named: a week from today.
        assertNull(wagerDate("It snows",today))
        assertEquals(LocalDate.of(2026,12,24),due("It snows"))
    }

    @Test fun moreDuePhrases(){
        assertEquals(today,due("before Friday"))
        assertEquals(LocalDate.of(2026,12,24),due("in a week"))
        assertEquals(LocalDate.of(2026,12,31),due("a fortnight from now"))
        assertEquals(LocalDate.of(2027,1,31),due("by the end of next month"))
        assertEquals(LocalDate.of(2027,1,1),due("by New Year’s"))
        assertEquals(LocalDate.of(2026,12,31),due("before new year"))
        assertEquals(LocalDate.of(2027,2,14),due("on 2027-02-14"))
        assertEquals(LocalDate.of(2026,12,19),due("by the weekend"))
        assertEquals(today,due("tonight"))
        assertEquals(LocalDate.of(2026,12,19),due("the day after tomorrow"))
        assertNull(wagerDate("on 2020-01-01",today))
        // A month already past this year means next year's.
        val june=LocalDate.of(2027,6,10)
        assertEquals(LocalDate.of(2028,3,1),wagerDue("by March",june))
        assertEquals(LocalDate.of(2027,6,30),wagerDue("in June",june))
        assertEquals(LocalDate.of(2027,12,24),wagerDue("before Christmas",june))
        assertEquals(LocalDate.of(2027,12,24),wagerDue("before Christmas",LocalDate.of(2026,12,25)))
    }

    @Test fun nextFridayIsNotTomorrow(){
        // On a Thursday, "next Friday" is the Friday of next week; "this Friday" and "by Friday" are tomorrow.
        assertEquals(LocalDate.of(2026,12,25),due("I bet he answers next Friday"))
        assertEquals(LocalDate.of(2026,12,18),due("I bet he answers this Friday"))
        assertEquals(LocalDate.of(2026,12,21),due("by next Monday"))
        assertEquals(LocalDate.of(2026,12,26),due("I bet it snows next weekend"))
        assertEquals(LocalDate.of(2026,12,19),due("this weekend"))
        // "This Friday" said on a Friday is today. "By Friday" still means the next one.
        val friday=LocalDate.of(2026,12,18)
        assertEquals(friday,wagerDue("I bet he calls this Friday",friday))
        assertEquals(LocalDate.of(2026,12,25),wagerDue("by Friday",friday))
        assertEquals(LocalDate.of(2026,12,26),wagerDue("next weekend",LocalDate.of(2026,12,19)))
    }

    @Test fun betsInWords(){
        assertEquals("I bet it snows before Christmas.",draftBet("Ha. I bet it snows before Christmas."))
        assertEquals("Wanna bet it rains tomorrow?",draftBet("Wanna bet it rains tomorrow?"))
        assertEquals("My money's on the ice holding.",draftBet("My money’s on the ice holding."))
        assertEquals("I'll bet you a coffee.",draftBet("Fine.\nI’ll bet you a coffee."))
        assertNull(draftBet("I betrayed nobody."))
        assertNull(draftBet("Hi. How are you?"))
        assertNull(draftBet(""))
        assertEquals("Then I'll bet you a poem the ice holds until March.",
            replyBet("It might. Then I’ll bet you a poem the ice holds until March."))
        assertEquals("That's a wager I'd take.",replyBet("Hmm. That’s a wager I’d take."))
        assertNull(replyBet("The Night Shelf opens at sunset and closes at midnight."))
    }

    @Test fun claimsWithoutTheirLeadIn(){
        assertEquals("it snows before Christmas",wagerClaim("I bet it snows before Christmas."))
        assertEquals("the ice holds until March",wagerClaim("Then I'll bet you a poem the ice holds until March."))
        assertEquals("it rains tomorrow",wagerClaim("Wanna bet it rains tomorrow?"))
        assertEquals("the train is late",wagerClaim("I bet you a coffee the train is late."))
        assertEquals("the shop opens late",wagerClaim("I'd bet that the shop opens late."))
        assertEquals("that was a long day",wagerClaim("I bet that was a long day."))
        assertEquals("you're right",wagerClaim("I bet you're right."))
        assertEquals("It'll snow before Friday",wagerClaim("It'll snow before Friday, I bet."))
        assertEquals("the ice holding",wagerClaim("My money's on the ice holding."))
        assertEquals("That's a wager I'd take",wagerClaim("That's a wager I'd take."))
    }

    @Test fun youStaysWithTheClaim(){
        assertEquals("you can't finish the book by Friday",wagerClaim("I bet you can't finish the book by Friday."))
        assertEquals("you won't call him",wagerClaim("I’ll bet you won’t call him."))
        assertEquals("you finishing first",wagerClaim("My money’s on you finishing first."))
        // Before a stake or the claim's own subject, "you" is who the bet is with.
        assertEquals("you can't finish it",wagerClaim("I bet you a coffee you can't finish it."))
        assertEquals("the ice holds",wagerClaim("I bet you the ice holds."))
        assertEquals("Paris wins",wagerClaim("I bet you Paris wins."))
        assertEquals("it will snow",wagerClaim("I bet you, it will snow."))
        assertEquals("it rains",wagerClaim("I bet you £5 it rains."))
    }

    @Test fun notEveryIBetIsAWager(){
        assertNull(replyBet("That was a long drive. I bet you’re tired."))
        assertNull(replyBet("I bet that was a long day."))
        assertNull(replyBet("I’ll bet you’re right."))
        assertNull(draftBet("Oh, I bet!"))
        assertNull(draftBet("You must be exhausted, I bet."))
        // A stake, a later day or what will happen still makes one.
        assertEquals("I bet you a coffee you're wrong.",draftBet("I bet you a coffee you’re wrong."))
        assertEquals("I bet you're going to love it by Christmas.",replyBet("I bet you’re going to love it by Christmas."))
        assertEquals("I bet it's going to snow.",replyBet("I bet it’s going to snow."))
    }

    @Test fun quotedBetsAreSomeoneElses(){
        assertNull(replyBet("You wrote “I bet it snows before Christmas.” We shall see."))
        assertNull(replyBet("You wrote: “It was cold. I bet it snows before Christmas.” I hope so."))
        assertNull(draftBet("My sister texted \"I bet you can't finish the book by Friday.\" Ha."))
        // A closing quotation mark ends the sentence before the bet.
        val own=draftBet("He said “no.” I bet it snows before Christmas.")
        assertEquals("I bet it snows before Christmas.",own)
        assertEquals("it snows before Christmas",wagerClaim(own!!))
        assertEquals("I bet “Dune” wins the prize by March.",replyBet("I bet “Dune” wins the prize by March."))
    }

    private fun w(id:String,backer:String,state:String,settled:Long)=
        Wager(id,"b","claim "+id,backer,settled-1000,settled+1,state,settled=settled)

    @Test fun honestScore(){
        assertEquals("me",w("a","me","held",1).winner)
        assertEquals("agent",w("a","me","missed",1).winner)
        assertEquals("me",w("a","agent","missed",1).winner)
        assertNull(w("a","agent","void",1).winner)
        assertNull(Wager("o","b","open","agent",0,1).winner)
        val s=wagerScore(listOf(w("a","me","held",100),w("b","agent","held",200),w("c","me","missed",300),
            w("d","agent","missed",400),w("e","agent","held",500),w("f","me","void",600),Wager("g","b","still open","me",0,9999)))
        assertEquals(2,s.me)
        assertEquals(3,s.agent)
        assertEquals(listOf(1,1,2,1),listOf(s.heldMe,s.missedMe,s.heldAgent,s.missedAgent))
        assertEquals(listOf(1,5,1),listOf(s.open,s.settled,s.calledOff))
        // A called-off wager breaks nothing: the last result is e, Tally's.
        assertEquals("agent",s.streakBy)
        assertEquals(1,s.streak)
        assertEquals("e",s.agentRight?.id)
        assertEquals("a",s.meRight?.id)
        assertEquals("You 2 · Tally 3",s.board("Tally"))
        assertEquals("5 settled · 1 open · 1 called off",s.counts())
        assertEquals("Tally took the last one.",s.streakLine("Tally"))
        val run=wagerScore(listOf(w("x","agent","held",10),w("y","me","missed",20),w("z","agent","held",30)))
        assertEquals("Tally has won the last 3.",run.streakLine("Tally"))
        assertEquals("You’ve won the last 2.",wagerScore(listOf(w("p","me","held",1),w("q","agent","missed",2))).streakLine("Tally"))
        assertEquals(WagerScore(),wagerScore(emptyList()))
        assertNull(WagerScore().streakLine("Tally"))
        assertEquals("Tally’s bet didn’t hold · point to you",wagerResult(w("a","agent","missed",1),"Tally"))
        assertEquals("It held. A point to Tally.",wagerVerdict(w("a","agent","held",1),"Tally"))
        assertEquals("Called off. No points.",wagerVerdict(w("a","agent","void",1),"Tally"))
    }

    @Test fun tellInTheWritersVoice(){
        val held=Wager("1","b","The snow comes before Christmas","agent",0,1,"held",settled=5)
        assertEquals("The tally: your bet that the snow comes before Christmas — it held. That’s 3–2 to you.",
            wagerTell(held,WagerScore(me=2,agent=3)))
        val mine=Wager("2","b","I finish the book by Friday","me",0,1,"missed",stake="Loser writes a poem.",settled=5)
        assertEquals("The tally: my bet that I finish the book by Friday — it didn’t hold. That’s 2–2. Stake: Loser writes a poem.",
            wagerTell(mine,WagerScore(me=2,agent=2)))
        val off=Wager("3","b","that the ferry runs","me",0,1,"void",settled=5)
        assertEquals("The tally: I’m calling off my bet that the ferry runs. The score stays 4–1 to me.",
            wagerTell(off,WagerScore(me=4,agent=1)))
        assertEquals("that IT approves it",wagerThat("IT approves it."))
        assertEquals("that Paris wins",wagerThat("Paris wins"))
    }

    // design-015 D15: every start recovers the reminders and keeps what is queued; keeping and extending a wager replace it.
    @Test fun remindersRecoverWithoutReplacing(){
        val t=wagerReminder(Wager("w1","b","The ice holds","me",0,123_456L))
        assertEquals("wager-w1",t.name)
        assertEquals(123_456L,t.at)
        assertEquals("w1",t.input.getString("wager"))
        assertEquals(setOf("wagers"),t.tags)
        assertEquals(WagerWorker::class.java,t.worker)
        assertEquals(ExistingWorkPolicy.KEEP,wagerPolicy(true))
        assertEquals(ExistingWorkPolicy.REPLACE,wagerPolicy(false))
    }

    @Test fun labelsAndMoments(){
        val zone=ZoneId.of("Europe/London")
        fun ms(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
        val now=ms(2026,12,17,10)
        fun at(d:LocalDate)=wagerDueAt(d,now,zone)
        assertEquals(ms(2026,12,18,WAGER_HOUR),at(LocalDate.of(2026,12,18)))
        // Past the evening hour, today still counts until the last minute.
        assertEquals(ms(2026,12,17,23,59),wagerDueAt(today,ms(2026,12,17,20),zone))
        assertTrue(wagerDueAt(LocalDate.of(2026,12,16),now,zone)<now)
        assertEquals("due today",wagerDueLabel(at(today),now,zone))
        assertEquals("due tomorrow",wagerDueLabel(at(LocalDate.of(2026,12,18)),now,zone))
        assertEquals("due in 3 days",wagerDueLabel(at(LocalDate.of(2026,12,20)),now,zone))
        assertEquals("due in 3 weeks",wagerDueLabel(at(LocalDate.of(2027,1,7)),now,zone))
        assertEquals("due in 3 months",wagerDueLabel(at(LocalDate.of(2027,3,17)),now,zone))
        assertEquals("due in 2 years",wagerDueLabel(at(LocalDate.of(2029,1,17)),now,zone))
        assertEquals("overdue",wagerDueLabel(at(LocalDate.of(2026,12,18)),ms(2026,12,19,9),zone))
        assertEquals("The ice holds",("  the ice holds").wagerShown())
    }
}
