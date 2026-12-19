package org.wholemachine.tally

import org.junit.Assert.*
import org.junit.Test
import java.time.*
import java.util.Locale

class PostboxTests {
    private val zone=ZoneId.of("America/Chicago")
    private val utc=ZoneId.of("UTC")
    private val minute=60_000L
    private val hour=3_600_000L
    private fun at(y:Int,m:Int,d:Int,h:Int,min:Int=0,z:ZoneId=zone)=ZonedDateTime.of(y,m,d,h,min,0,0,z).toInstant().toEpochMilli()
    private fun letter(id:String,due:Long,created:Long=0L)=Waiting(id,"Letter $id",due,created)
    private fun book(vararg letters:Exchange,queued:List<String> = emptyList())=
        LetterBook("book","You are Tally.",letters.toList(),1L,listOf("You are Tally."),queued=queued)

    @Test fun timeChoices(){
        val morning=at(2026,12,17,9)
        assertEquals(listOf("In an hour" to morning+hour,"Tonight 8 PM" to at(2026,12,17,20),"Tomorrow 8 AM" to at(2026,12,18,8)),
            postTimes(morning,zone))
        // Tonight stays until 8 PM itself, and is gone once that has passed.
        assertEquals(at(2026,12,17,19,59)+minute,postTimes(at(2026,12,17,19,59),zone).toMap()["Tonight 8 PM"])
        assertEquals(listOf("In an hour","Tomorrow 8 AM"),postTimes(at(2026,12,17,20),zone).map{it.first})
        assertEquals(listOf("In an hour","Tomorrow 8 AM"),postTimes(at(2026,12,17,21,30),zone).map{it.first})
        // In the small hours the coming morning is offered too, and tomorrow is still the next day.
        val night=at(2026,12,17,0,30)
        assertEquals(listOf("In an hour" to night+hour,"This morning 8 AM" to at(2026,12,17,8),"Tonight 8 PM" to at(2026,12,17,20),
            "Tomorrow 8 AM" to at(2026,12,18,8)),postTimes(night,zone))
        assertEquals(listOf("In an hour","Tonight 8 PM","Tomorrow 8 AM"),postTimes(at(2026,12,17,8),zone).map{it.first})
        // Every choice is ahead of now, in any zone.
        for(now in listOf(morning,night,at(2026,12,17,19,59),at(2026,12,17,23,59),at(2026,12,31,23,30)))
            for(z in listOf(zone,utc,ZoneId.of("Asia/Tokyo")))assertTrue(postTimes(now,z).all{it.second>now})
    }

    @Test fun daylightSavingKeepsTheClockTime(){
        // The night the clocks go forward (March 14, 2027): tomorrow at 8 is 8 on the clock, ten hours away, not eleven.
        val spring=at(2027,3,13,21)
        val tomorrow=postTimes(spring,zone).toMap()["Tomorrow 8 AM"]!!
        assertEquals(at(2027,3,14,8),tomorrow)
        assertEquals(10*hour,tomorrow-spring)
        assertEquals("tomorrow 8 AM",postWhen(tomorrow,spring,zone,Locale.US))
        // The night they go back (November 7, 2027): twelve hours away.
        val fall=at(2027,11,6,21)
        assertEquals(at(2027,11,7,8),postTimes(fall,zone).toMap()["Tomorrow 8 AM"])
        assertEquals(12*hour,postTimes(fall,zone).toMap()["Tomorrow 8 AM"]!!-fall)
        // In an hour is an hour, whatever the clock then reads. This morning and tonight are clock times.
        val small=at(2027,3,14,1,30)
        val times=postTimes(small,zone).toMap()
        assertEquals("today 3:30 AM",postWhen(times["In an hour"]!!,small,zone,Locale.US))
        assertEquals(5*hour+30*minute,times["This morning 8 AM"]!!-small)
        val long=at(2027,11,7,0,30)
        assertEquals(20*hour+30*minute,postTimes(long,zone).toMap()["Tonight 8 PM"]!!-long)
        // A picked time the change skips (2:30 AM) moves forward by the gap.
        assertEquals(at(2027,3,14,3,30),pickedTime(LocalDate.of(2027,3,14),2,30,at(2027,3,13,12),zone))
        // One it repeats (1:30 AM) is the first that is still ahead.
        val first=ZonedDateTime.of(LocalDateTime.of(2027,11,7,1,30),zone).withEarlierOffsetAtOverlap().toInstant().toEpochMilli()
        assertEquals(first,pickedTime(LocalDate.of(2027,11,7),1,30,first-hour,zone))
        assertEquals(first+hour,pickedTime(LocalDate.of(2027,11,7),1,30,first+10*minute,zone))
        assertNull(pickedTime(LocalDate.of(2027,11,7),1,30,first+hour,zone))
    }

    @Test fun aPickedTimeInThePastIsRefused(){
        val now=at(2026,12,17,9)
        assertNull(pickedTime(LocalDate.of(2026,12,16),8,0,now,zone))
        assertNull(pickedTime(LocalDate.of(2026,12,17),8,59,now,zone))
        // The minute that is running has begun already.
        assertNull(pickedTime(LocalDate.of(2026,12,17),9,0,now,zone))
        assertNull(pickedTime(LocalDate.of(2026,12,17),9,0,now+30_000L,zone))
        assertEquals(now+minute,pickedTime(LocalDate.of(2026,12,17),9,1,now+30_000L,zone))
        assertEquals(at(2027,6,1,7,45),pickedTime(LocalDate.of(2027,6,1),7,45,now,zone))
    }

    @Test fun whenALetterPosts(){
        val now=at(2026,12,17,21,0,utc)
        fun text(t:Long)=postWhen(t,now,utc,Locale.US)
        assertEquals("today 9:15 PM",text(now+15*minute))
        assertEquals("tomorrow 8 AM",text(at(2026,12,18,8,0,utc)))
        assertEquals("Sunday 8 AM",text(at(2026,12,20,8,0,utc)))
        assertEquals("Dec 24, 8:30 AM",text(at(2026,12,24,8,30,utc)))
        assertEquals("Jan 2, 2027, 8 AM",text(at(2027,1,2,8,0,utc)))
        assertEquals("yesterday 8 AM",text(at(2026,12,16,8,0,utc)))
        val w=letter("a",at(2026,12,18,8,0,utc))
        assertEquals("Waiting to be posted · tomorrow 8 AM",postStatus(w,now,utc,Locale.US))
        assertEquals("Waiting to be posted · due today 8 PM",postStatus(letter("b",now-hour),now,utc,Locale.US))
        assertEquals("Posting…",postStatus(w.copy(claimed=now),now,utc,Locale.US))
    }

    @Test fun lettersPostInTheOrderOfTheirTimes(){
        val t=at(2026,12,18,8)
        val b=letter("b",t+2*hour,10)
        val c=letter("c",t+hour,30)
        val a=letter("a",t+hour,20)
        val d=letter("d",t+hour,20)
        // By time, then by when they were written, then by id.
        assertEquals(listOf("a","d","c","b"),listOf(b,c,a,d).inPostOrder().map{it.id})
        // Before any time has come it is nobody's turn. Then the earliest goes first.
        assertNull(nextToPost(listOf(b,c,a,d),t))
        assertEquals("a",nextToPost(listOf(b,c,a,d),t+hour)?.id)
        assertEquals("b",nextToPost(listOf(b),t+3*hour)?.id)
        // A letter more than three days late waits for its owner and no longer holds the others up.
        val old=letter("old",t-POST_LATE-hour)
        assertTrue(old.tooLate(t))
        assertFalse(letter("edge",t-POST_LATE).tooLate(t))
        assertEquals("a",nextToPost(listOf(old,a),t+hour)?.id)
        assertNull(nextToPost(listOf(old),t))
    }

    @Test fun oneRunnerClaimsALetter(){
        val t=at(2026,12,18,8)
        val a=letter("a",t-10*minute,1)
        val b=letter("b",t-5*minute,2)
        val c=letter("c",t+hour,3)
        val list=listOf(c,b,a)
        // Only a letter that is there, whose time has come and whose turn it is.
        assertNull(claimWaiting(list,"x",t))
        assertNull(claimWaiting(list,"c",t))
        assertNull(claimWaiting(list,"b",t))
        val claimed=claimWaiting(list,"a",t)!!
        assertEquals(listOf(c,b,a.copy(claimed=t)),claimed)
        // A second runner can't claim it, the letter behind it waits, and it can no longer be edited or cancelled.
        assertNull(claimWaiting(claimed,"a",t+1))
        assertNull(claimWaiting(claimed,"b",t+1))
        assertNull(removeWaiting(claimed,"a"))
        // An unclaimed letter can be cancelled or taken back for editing.
        assertEquals(listOf(c,a),removeWaiting(list,"b"))
        assertNull(removeWaiting(list,"x"))
        // A claim given back (an exchange opened just then) leaves the letter waiting with the reason and its next try.
        val released=releaseWaiting(claimed,"a","Waiting.",t+5*minute)
        assertEquals(listOf(c,b,a.copy(why="Waiting.",next=t+5*minute)),released)
        // The next claim starts clean.
        assertEquals(a.copy(claimed=t+5*minute),claimWaiting(released,"a",t+5*minute)!!.first{it.id=="a"})
        // Once a is posted and gone, b follows.
        assertEquals(b.copy(claimed=t+6*minute),claimWaiting(listOf(c,b),"b",t+6*minute)!!.first{it.id=="b"})
    }

    @Test fun aCrashAfterTheClaimNeitherLosesNorRepeatsALetter(){
        val t=at(2026,12,18,8)
        val a=letter("a",t-10*minute,1)
        val b=letter("b",t-5*minute,2)
        val list=listOf(b,a)
        val claimed=claimWaiting(list,"a",t)!!
        // The process died between the claim and the tape write: nothing is on the tape, so the letter waits again.
        assertEquals(list,settleWaiting(claimed,emptySet()){false})
        // It died after the tape write: the letter was posted. It leaves the outbox and is never posted again.
        assertEquals(listOf(b),settleWaiting(claimed,emptySet()){it=="a"})
        // A runner in this process holds the claim right now: nothing is touched.
        assertEquals(claimed,settleWaiting(claimed,setOf("a")){false})
        assertEquals(claimed,settleWaiting(claimed,setOf("a")){it=="a"})
        // A letter that is on the tape is dropped even without a claim, and an outbox with nothing to settle stays as it is.
        assertEquals(listOf(a),settleWaiting(list,emptySet()){it=="b"})
        assertEquals(list,settleWaiting(list,emptySet()){false})
        // The claim survives the stored form, so it is there to settle after a restart or a restore.
        assertEquals(claimed,decodeOutbox(encodeOutbox(claimed)))
    }

    @Test fun storedForm(){
        val w=Waiting("7b0c","Dear Tally,\n\n“The frost came early.”\tMore tomorrow.",1_800_000_000_000L,1_799_999_000_000L,5L,"Waiting.",7L)
        val plain=letter("b",9L)
        assertEquals(listOf(w,plain),decodeOutbox(encodeOutbox(listOf(w,plain))))
        for(empty in listOf(null,""," ","[]"))assertTrue(decodeOutbox(empty).isEmpty())
        // Entries without an id, words or a time are skipped.
        assertEquals(listOf(Waiting("a","Hello",5L,1L)),
            decodeOutbox("""[{"id":"a","text":"Hello","due":5,"created":1},{"id":"","text":"x","due":5},{"id":"b","text":" ","due":5},{"id":"c","text":"x"},7]"""))
        // A value that can't be read is never taken for an empty outbox, so a change can't write over it.
        for(bad in listOf("{not a list","{}","\"letters\""))
            assertTrue(bad,runCatching{decodeOutbox(bad)}.isFailure)
    }

    @Test fun whyALetterWaits(){
        val t=at(2026,12,18,8)
        val w=letter("a",t,1)
        val all=listOf(w)
        assertNull(postHold(w,all,t,on=true,key=true,busy=null))
        assertEquals(PostHold("",t),postHold(w,all,t-minute,true,true,null))
        // The breaker off or the key missing at its time: it stays waiting, says why and is looked at again in an hour.
        assertEquals(PostHold(POST_OFF,t+hour),postHold(w,all,t,false,true,null))
        assertEquals(PostHold(POST_NO_KEY,t+hour),postHold(w,all,t,true,false,null))
        assertEquals(POST_OFF,postHold(w,all,t,false,false,"Busy.")?.why)
        // Another exchange still open: tried again in a few minutes, less often the longer it has waited.
        assertEquals(PostHold("Busy.",t+5*minute),postHold(w,all,t,true,true,"Busy."))
        assertEquals(PostHold("Busy.",t+hour+10*minute),postHold(w,all,t+hour,true,true,"Busy."))
        assertEquals(5*minute,postRetry(w,t+30*minute))
        assertEquals(30*minute,postRetry(w,t+3*hour))
        assertEquals(30*minute,postRetry(w,t+48*hour))
        // More than three days late it waits for Post now or Edit.
        assertNull(postHold(w,all,t+POST_LATE,true,true,null))
        assertEquals(PostHold(POST_TOO_LATE,0L),postHold(w,all,t+POST_LATE+1,true,true,null))
        // A later letter waits for the one before it, which goes first.
        val b=letter("b",t+minute,2)
        assertEquals(PostHold(POST_AFTER,t+7*minute),postHold(b,listOf(b,w),t+2*minute,true,true,null))
        assertNull(postHold(w,listOf(b,w),t+2*minute,true,true,null))
        assertNull(postHold(b,listOf(b),t+2*minute,true,true,null))
        // A letter too late to post by itself doesn't keep the next one back.
        assertNull(postHold(w,listOf(letter("old",t-POST_LATE-hour),w),t,true,true,null))
    }

    @Test fun anOpenExchangeKeepsALetterBack(){
        val t=at(2026,12,18,8)
        val done=Exchange("1","Hello",answer="Hi")
        assertNull(postBlocked(book(),t))
        assertNull(postBlocked(book(done),t))
        // A reply being written, or a letter that failed and waits for Retry.
        assertNotNull(postBlocked(book(done,Exchange("2","Still open")),t))
        assertTrue(postBlocked(book(done,Exchange("2","Failed",failure="No connection")),t)!!.contains("failed"))
        // A pending return: a letter by post that is still to come, up to its twelve hours of grace.
        val later=Pause(Move.LATER,Basis.LETTER,t-2*hour,t+hour)
        assertTrue(postBlocked(book(done,Exchange("2","Take your time",pause=later)),t)!!.contains("reply to your last letter"))
        assertNotNull(postBlocked(book(done,Exchange("2","Take your time",pause=later)),t+13*hour))
        assertNull(postBlocked(book(done,Exchange("2","Take your time",pause=later)),t+13*hour+1))
        assertNotNull(postBlocked(book(Exchange("2","Hang on",pause=Pause(Move.WAIT,Basis.MORE,t,t+30_000L))),t+minute))
        // A return that is being written right now.
        assertNotNull(postBlocked(book(done,Exchange("2","Take your time",pause=later.copy(state=PauseState.AUTOMATIC))),t+hour))
        // A paused return, a letter left quiet and one set aside have ended: the next letter may follow.
        assertNull(postBlocked(book(done,Exchange("2","Take your time",pause=later.copy(state=PauseState.HELD))),t))
        assertNull(postBlocked(book(done,Exchange("2","Good night",pause=Pause(Move.QUIET,Basis.CLOSING,t-hour))),t))
        assertNull(postBlocked(book(done,Exchange("2","Never mind",abandoned=true)),t))
        // Parts waiting in the message box are a letter still being written.
        assertNotNull(postBlocked(book(done,queued=listOf("First part")),t))
    }

    @Test fun onlyAPlainTextLetterCanWait(){
        assertNull(postLaterBlock("Dear Tally, the frost came early this year.",false,false))
        assertTrue(postLaterBlock("Dear Tally",true,false)!!.contains("photo"))
        assertTrue(postLaterBlock("Dear Tally",false,true)!!.contains("parts"))
        assertNotNull(postLaterBlock("  ",false,false))
        // An enclosure waiting with the draft (lane enclose) makes it no plain text letter, like a photo.
        assertTrue(postLaterBlock("Dear Tally, the notes are enclosed.",false,false,true)!!.contains("enclosure"))
        // A draft that Send would open something else for says what: the claim's own words (Features.claim), or a web
        // request. A feature that is off claims nothing, so its phrase is a letter that can wait.
        assertEquals("This draft would open the board, so it can’t be posted later.",
            postLaterBlock("Let’s play on the board",false,false,claimed="open the board"))
        assertNull(postLaterBlock("Let’s play on the board",false,false,claimed=null))
        for((draft,word) in listOf("Search the web for night trains in Austria" to "web search",
                "Read https://example.org/hours and summarize the page." to "web page"))
            assertTrue(draft,postLaterBlock(draft,false,false)?.contains(word)==true)
        // Photos, enclosures and parts come first, as before.
        assertTrue(postLaterBlock("Let’s play on the board",true,false,claimed="open the board")!!.contains("photo"))
    }

    // Post now (PostStore.postNow) made the letter's time now and nothing more. A letter due earlier and held while
    // its owner writes went first, so the one they asked for waited behind it, and the next try forgot the ask and
    // waited for the writing too. Now the letter is marked asked: it goes first and keeps the mark until it posts.
    @Test fun postNowGoesFirst(){
        val t=at(2026,12,18,9)
        val a=letter("a",t-hour,1)
        val b=letter("b",t-30*minute,2)
        val c=letter("c",t+24*hour,3)
        assertEquals("a",nextToPost(listOf(c,b,a),t)?.id)
        // Post now on b, as postNow does it.
        val asked=b.copy(due=t,asked=true)
        val list=listOf(a,asked,c)
        assertEquals(listOf("b","a","c"),list.inPostOrder().map{it.id})
        assertEquals("b",nextToPost(list,t)?.id)
        assertNull(postHold(asked,list,t,true,true,null))
        assertEquals(PostHold(POST_AFTER,t+10*minute),postHold(a,list,t,true,true,null))
        assertNull(claimWaiting(list,"a",t))
        val claimed=claimWaiting(list,"b",t)!!
        assertTrue(claimed.first{it.id=="b"}.asked)
        // Given back (an exchange opened just then) or left behind by a crash, it is still asked and still first.
        val released=releaseWaiting(claimed,"b","Waiting.",t+5*minute)
        assertTrue(released.first{it.id=="b"}.asked)
        assertEquals("b",nextToPost(released,t+5*minute)?.id)
        assertTrue(settleWaiting(claimed,emptySet()){false}.first{it.id=="b"}.asked)
        // Post now on a letter whose time hasn't come puts it first too.
        assertEquals("c",nextToPost(listOf(a,b,c.copy(due=t,asked=true)),t)?.id)
        // The mark is stored, and a letter stored without it reads as before.
        assertEquals(list,decodeOutbox(encodeOutbox(list)))
        assertFalse(decodeOutbox("""[{"id":"a","text":"Hello","due":5,"created":1}]""").single().asked)
    }

    // An answer from the reply box of a postmark (Notices.kt, PostboxFeature.sendNow): the owner's own words, written
    // outside the app and sent now. add() keeps the saved draft for it (it never came from the composer), and like every
    // letter the owner sends it never asks quiet hours or the budget (Postbox.attempt has no Unattended call).
    @Test fun anAnswerFromTheReplyBoxGoesNow(){
        val t=at(2026,12,18,15,20)
        val waiting=listOf(letter("held",t-hour,1),letter("tomorrow",t+17*hour,2))
        val w=outboxEntry(waiting,"Yes, ten o’clock. It went fine.",0L,t,box=true,id="box")!!
        // Due now, whatever time it was given, and asked for: it goes first and never waits while its owner writes
        // (postBusy's owner), on every try until it posts.
        assertEquals(t,w.due)
        assertTrue(w.box && w.asked)
        assertEquals("box",nextToPost(waiting+w,t)?.id)
        assertNull(postHold(w,waiting+w,t,on=true,key=true,busy=null))
        assertEquals(PostHold(POST_AFTER,t+10*minute),postHold(waiting[0],waiting+w,t,true,true,null))
        // Kept across a restart; a letter set to post the usual way is neither from the box nor asked for.
        assertEquals(waiting+w,decodeOutbox(encodeOutbox(waiting+w)))
        val later=outboxEntry(waiting,"Tomorrow, then.",t+hour,t,id="later")!!
        assertEquals(t+hour,later.due)
        assertFalse(later.box || later.asked)
        assertFalse(decodeOutbox("""[{"id":"a","text":"Hello","due":5,"created":1}]""").single().box)
        // Its card doesn't call it set to post.
        assertEquals("Written in the notification · sending as soon as it can",postStatus(w,t+minute,zone,Locale.US))
        assertEquals("Posting…",postStatus(w.copy(claimed=t),t,zone,Locale.US))
        // The outbox is full: no letter, so sendNow says no and the words become the draft (Notices.kt).
        val full=List(POST_WAITING){letter("w$it",t+(it+1)*hour,it.toLong())}
        assertNull(outboxEntry(full,"One more.",0L,t,box=true))
        assertNull(outboxEntry(full,"One more.",t+hour,t))
        assertNotNull(outboxEntry(full.drop(1),"One more.",0L,t,box=true))
    }

    // SQLite joins half of an emoji to the next character (tapeText, Tape.kt). In the stored list that is the quote
    // that ends the letter's words, so one draft with a broken emoji left every waiting letter in the profile unreadable.
    @Test fun aBrokenEmojiCantSpoilTheStoredList(){
        val high=Char(0xD83D).toString()
        val face=high+Char(0xDE00)
        val gap=Char(0xFFFD).toString()
        val stored=encodeOutbox(listOf(Waiting("a","The lamp "+high,5L,1L),Waiting("b","Hi "+face,6L,2L)))
        // Every surrogate left in the stored form is half of a whole pair, which SQLite keeps as it is.
        assertEquals(stored,tapeText(stored))
        assertEquals(listOf(Waiting("a","The lamp "+gap,5L,1L),Waiting("b","Hi "+face,6L,2L)),decodeOutbox(stored))
    }
}
