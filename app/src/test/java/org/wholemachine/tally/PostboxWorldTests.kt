package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*

// Post it later in Tally's world (PostboxWorld.kt). The design's words (design-014 §3.6), its dates a day back as
// WorldTests explains: December 18, 2026 is a Friday.
class PostboxWorldTests {
    private val zone=ZoneId.of("America/Chicago")
    private val hour=3_600_000L
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0)=ZonedDateTime.of(y,m,d,h,min,0,0,zone).toInstant().toEpochMilli()
    private fun letter(id:String,due:Long,created:Long=due-hour)=Waiting(id,"Dear Tally, the secret is $id.",due,created)
    private val saturday=at(2026,12,19,7,30)
    private val sunday=at(2026,12,20,19,5)

    // Situation 2: written Friday at 11:42 PM, posted Saturday at 7:30 AM.
    @Test fun aPostedLetterSaysWhenItWasWrittenAndWhenItWasSetToPost(){
        val w=letter("posted",saturday,at(2026,12,18,23,42))
        val receipt=readPostedReceipt(postedReceipt(w))
        assertEquals(at(2026,12,18,23,42) to saturday,receipt)
        assertEquals(listOf(WorldLine(Tier.LETTER,"The writer wrote it last night at 11:42 PM and set it to post at 7:30 AM.")),
            postboxLines(receipt,emptyList(),"posted",saturday,at(2026,12,18,17),zone))
        // Its reply written later that day (by post), or the next morning: the same facts, from then.
        assertEquals("The writer wrote it yesterday at 11:42 PM and set it to post at 7:30 AM.",
            postboxLines(receipt,emptyList(),"posted",at(2026,12,19,13,20),0L,zone).single().text)
        assertEquals("The writer wrote it on Friday at 11:42 PM and set it to post yesterday at 7:30 AM.",
            postboxLines(receipt,emptyList(),"posted",at(2026,12,20,9),0L,zone).single().text)
        // A letter from before 0.13 doesn't know when it was written.
        assertEquals("The writer set it to post at 7:30 AM.",postboxLines(0L to saturday,emptyList(),"posted",saturday,0L,zone).single().text)
        // A letter that wasn't posted later has no receipt and no line.
        assertEquals(emptyList<WorldLine>(),postboxLines(null,emptyList(),"typed",saturday,0L,zone))
    }

    @Test fun onlyAWellFormedReceiptCounts(){
        for(bad in listOf(null,"","12","12|","12|0","12|-5","a|b","1|2|3"))assertNull(bad,readPostedReceipt(bad))
        assertEquals(0L to 5L,readPostedReceipt("x|5"))
        assertEquals(0L to 5L,readPostedReceipt("-3|5"))
    }

    // Situation 3: on Sunday evening another letter waits for Monday morning.
    @Test fun lettersStillWaitingAreToldByTheirTimesOnly(){
        val monday=letter("next",at(2026,12,21,8))
        assertEquals(listOf(WorldLine(Tier.NOW,"Another letter from the writer is set to post tomorrow at 8 AM. You'll read it then.")),
            postboxLines(null,listOf(monday),"reply",sunday,0L,zone))
        // More than one: the next one's time and how many follow it, in post order whatever the outbox's order.
        val three=listOf(letter("c",at(2026,12,30,9)),letter("b",at(2026,12,22,9)),monday)
        assertEquals("Another letter from the writer is set to post tomorrow at 8 AM, and two more after it. You'll read them then.",
            postboxLines(null,three,"reply",sunday,0L,zone).single().text)
        assertEquals("Another letter from the writer is set to post on Tuesday at 9 AM. You'll read it then.",
            postboxLines(null,listOf(letter("b",at(2026,12,22,9))),"reply",sunday,0L,zone).single().text)
        assertEquals("Another letter from the writer is set to post on Wednesday, December 30. You'll read it then.",
            postboxLines(null,listOf(letter("c",at(2026,12,30,9))),"reply",sunday,0L,zone).single().text)
        // Never their words.
        assertTrue(postboxLines(null,three,"reply",sunday,0L,zone).none{it.text.contains("secret")})
    }

    @Test fun aLetterWhoseTimeHasComeGoesAfterThisOne(){
        val due=letter("due",at(2026,12,20,19))
        assertEquals("Another letter from the writer is waiting to be posted after this one. You'll read it then.",
            postboxLines(null,listOf(due),"reply",sunday,0L,zone).single().text)
        assertEquals("Another letter from the writer is waiting to be posted after this one, and one more after it. You'll read them then.",
            postboxLines(null,listOf(letter("later",at(2026,12,21,8)),due),"reply",sunday,0L,zone).single().text)
    }

    @Test fun neitherThisLetterNorOneTooLateIsWaiting(){
        // More than three days late, a letter no longer posts by itself (it waits for Post now or Edit).
        val late=letter("late",sunday-POST_LATE-1)
        assertEquals(emptyList<WorldLine>(),postboxLines(null,listOf(late),"reply",sunday,0L,zone))
        assertEquals(1,postboxLines(null,listOf(letter("late",sunday-POST_LATE)),"reply",sunday,0L,zone).size)
        // The letter the note goes with is never another one waiting.
        val self=letter("posted",saturday)
        assertEquals(listOf(Tier.LETTER),postboxLines(readPostedReceipt(postedReceipt(self)),listOf(self),"posted",saturday,0L,zone).map{it.tier})
        assertEquals(emptyList<WorldLine>(),postboxLines(null,emptyList(),"reply",sunday,0L,zone))
    }

    // An answer from the reply box of her notification (Notices.kt, owner question 7): she knows why it may be short, and
    // it is never called a letter set to post.
    @Test fun aLetterFromTheReplyBoxSaysSo(){
        val w=outboxEntry(emptyList(),"Yes. Ten.",0L,saturday,box=true,id="box")!!
        val raw=postedReceipt(w)
        assertTrue(fromReplyBox(raw))
        assertNull(readPostedReceipt(raw))
        assertFalse(fromReplyBox(postedReceipt(letter("posted",saturday))))
        assertFalse(fromReplyBox(null))
        assertEquals(listOf(WorldLine(Tier.LETTER,"The writer wrote this in the reply box of your notification, without opening Tally.")),
            postboxLines(readPostedReceipt(raw),emptyList(),"box",saturday,0L,zone,box=fromReplyBox(raw)))
        // Another letter still waiting is told as before.
        assertEquals(listOf(Tier.LETTER,Tier.NOW),
            postboxLines(null,listOf(letter("next",at(2026,12,20,8))),"box",saturday,0L,zone,box=true).map{it.tier})
    }

    // Both together, as a posted letter's note has them: LETTER first, then NOW. Lines carry no time: they aren't news.
    @Test fun aPostedLetterWithAnotherWaiting(){
        val lines=postboxLines(at(2026,12,18,23,42) to saturday,listOf(letter("next",at(2026,12,20,8))),"posted",saturday,0L,zone)
        assertEquals(listOf(Tier.LETTER,Tier.NOW),lines.map{it.tier})
        assertEquals("Another letter from the writer is set to post tomorrow at 8 AM. You'll read it then.",lines[1].text)
        assertTrue(lines.all{it.at==0L && it.short==null})
    }
}
