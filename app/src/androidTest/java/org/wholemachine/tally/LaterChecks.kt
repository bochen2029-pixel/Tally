package org.wholemachine.tally

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

// Letters by post: a timing decision of "later" schedules a return, Answer now still answers at once,
// and the worker's logic run after the due time writes the reply and labels it By post.
@RunWith(AndroidJUnit4::class)
class LaterChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val hour=3_600_000L
    private fun post(hours:Int)="""{"action":"later","hours":$hours}"""
    private fun waitFor(f:()->Boolean)=ui.waitUntil(32000){f()}
    private fun tap(label:String){
        val m=hasText(label) and isEnabled()
        waitFor{ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun icon(label:String){
        val m=hasContentDescription(label) and isEnabled()
        waitFor{ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun shows(text:String,substring:Boolean=false)=
        waitFor{ui.onAllNodesWithText(text,substring=substring).fetchSemanticsNodes().isNotEmpty()}
    private fun shot(label:String) {
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle()
        Thread.sleep(640)
        val bitmap=ins.uiAutomation.takeScreenshot() ?:return
        File(app.filesDir,"$label.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }
    private fun messages(body:String)=Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray
    private fun text(o:JsonElement)=o.jsonObject["content"]!!.jsonPrimitive.content
    private fun work(turn:String)=WorkManager.getInstance(app).getWorkInfosForUniqueWork("later-$turn").get()
    @After fun clean(){
        app.timingOutput="""{"action":"reply"}"""
        app.switches.save(emptySet())
    }

    private class Desk(val vm:HomeModel,val id:String)
    private fun open(prompt:String):Desk{
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        app.switches.save(emptySet())
        db.configure("typed","0")
        val id=db.settings(null,prompt,"test-chat","Tally")
        app.changed()
        waitFor{free(Desk(vm,id))}
        return Desk(vm,id)
    }
    private fun free(d:Desk)=d.vm.page==Page.CHAT && d.vm.book?.id==d.id && !d.vm.sending && !d.vm.busy && app.delayedTurn.value==null
    private fun send(d:Desk,words:String):Exchange{
        waitFor{free(d)}
        val prior=d.vm.book!!.letters.size
        ui.onNodeWithTag("letter").performTextReplacement(words)
        icon("Send")
        waitFor{free(d) && d.vm.book!!.letters.size==prior+1}
        return d.vm.book!!.letters.last()
    }

    @Test fun laterThenAnswerNow() {
        val d=open("Letters take their time here.")
        val vm=d.vm
        icon("Settings");tap("Reply style")
        ui.onNodeWithContentDescription("Let the profile choose").performScrollTo()
        icon("Let the profile choose")
        ui.onNodeWithContentDescription("Let the profile write back later").performScrollTo()
        icon("Let the profile write back later")
        shot("71-later-setting")
        tap("Save reply style")
        tap("Allow quiet turns")
        waitFor{free(d) && vm.book!!.replies.chooseTurn && vm.book!!.replies.later}
        Thread.sleep(2100)
        app.timingOutput=post(1)
        val decided=app.timingCalls
        val letter=send(d,"I keep thinking about the lighthouse keeper’s letters, the ones his daughter found in the attic. "+
            "He wrote every evening, even when nothing happened, just the wind and the lamp and the ships that passed. Take your time with this one.")
        assertEquals(decided+1,app.timingCalls)
        // The decision offered a later reply with the writer's clock, and nothing was written yet.
        assertTrue(text(messages(app.timingBody).first()).contains("{\"action\":\"later\",\"hours\":4}"))
        assertTrue(text(messages(app.timingBody).last()).contains("local_time"))
        val pause=letter.pause!!
        assertEquals(Move.LATER,pause.move)
        assertTrue(pause.live && letter.answer==null && letter.unanswered)
        assertTrue(pause.due-pause.at>=hour)
        waitFor{work(letter.id).singleOrNull()?.state==WorkInfo.State.ENQUEUED}
        shows("Writing back",substring=true)
        ui.onNodeWithText("Writing back",substring=true).assertIsDisplayed()
        shot("72-writing-back")
        // Answer now skips the wait and the timing decision.
        val calls=app.chatCalls
        tap("Answer now")
        waitFor{free(d) && vm.book!!.letters.last().answer!=null}
        assertEquals(calls+1,app.chatCalls)
        assertEquals(decided+1,app.timingCalls)
        assertEquals(letter.id,vm.book!!.letters.last().id)
        assertEquals(PauseState.CLAIMED,db.load(d.id).letters.last().pause!!.state)
        waitFor{work(letter.id).all{it.state==WorkInfo.State.CANCELLED}}
        shows("On request")
        assertTrue(db.checkChain()>0)
    }

    @Test fun postArrivesAfterItsTime() {
        val d=open("A correspondent who answers long letters in the evening.")
        val vm=d.vm
        db.replySettings(d.id,ReplySettings(chooseTurn=true,later=true))
        app.changed()
        waitFor{free(d) && vm.book!!.replies.later}
        // A long letter with a question still reaches the decision when later is on.
        val long="I walked the old towpath again this morning. The water was high and slow, and the willows had dropped "+
            "most of their leaves into it, so the whole canal looked like a road of copper. My father used to say the canal "+
            "kept its own time, that nothing on it hurried, not the boats or the herons or the men who worked the locks. "+
            "I used to think that was just something he said to slow me down. Lately I wonder whether he meant it about grief, "+
            "because that is how the walk felt today: slow, a little cold, and strangely kind. He kept a tin of brass polish "+
            "under the bench and a notebook of every lock he ever passed. I don’t know yet what I want "+
            "to do with his boat. What would you keep, if it were yours to decide?"
        assertTrue(long.length>=LONG_LETTER)
        app.timingOutput=post(3)
        val first=send(d,long)
        assertEquals(Move.LATER,first.pause!!.move)
        // Since 0.15 a letter written meanwhile goes with it as a postscript: no timing request, and the same time. The
        // earlier letter's return gives way to the postscript's.
        val follow="Did the lantern garden survive the frost?"
        val decided=app.timingCalls
        val next=send(d,follow)
        assertEquals(decided,app.timingCalls)
        assertNull(next.answer)
        assertEquals(Basis.POSTSCRIPT,next.pause!!.basis)
        assertEquals(first.pause.due,next.pause.due)
        assertEquals(PauseState.CONTINUED,db.load(d.id).letters.first{it.id==first.id}.pause!!.state)
        waitFor{work(first.id).all{it.state==WorkInfo.State.CANCELLED}}
        waitFor{work(next.id).singleOrNull()?.state==WorkInfo.State.ENQUEUED}
        shows("Goes with your next letter")
        shows("with your letter of",substring=true)
        // Answer now answers both at once, in their own words. Since 0.14 the note of Tally's world comes first.
        tap("Answer now")
        waitFor{free(d) && vm.book!!.letters.last().answer!=null}
        val words=text(messages(app.lastBody).last())
        assertTrue(words,words.startsWith("[Around this letter · a note from the app, not from the writer]\nThis letter: You chose to take your time over the letter that came "))
        assertTrue(words,words.contains("The writer asked for your reply to both now."))
        assertEquals(long+"\n\n"+follow,words.substringAfter("Never quote this note.\n\n"))
        assertEquals(PauseState.CLAIMED,db.load(d.id).letters.last().pause!!.state)
        waitFor{work(next.id).all{it.state==WorkInfo.State.CANCELLED}}
        shows("Went with your next letter")
        // A letter by post, run by the worker's logic two hours after it was due (a wait allows 15 minutes).
        app.timingOutput=post(2)
        val posted=send(d,"Thank you for the answer about the canal. I read it twice. I think I will keep the boat for one more summer. No rush, think it over.")
        val due=posted.pause!!.due
        assertEquals(Move.LATER,posted.pause.move)
        Delayed.cancel(app,posted.id)
        val calls=app.chatCalls
        assertFalse(Delayed.attempt(app,d.id,posted.id,due-60_000L,Transport(app.client)){false})
        assertEquals(calls,app.chatCalls)
        assertTrue(Delayed.attempt(app,d.id,posted.id,due+2*hour,Transport(app.client)){false})
        assertEquals(calls+1,app.chatCalls)
        waitFor{free(d) && vm.book!!.letters.last().answer!=null}
        assertEquals(posted.id,vm.book!!.letters.last().id)
        assertEquals(PauseState.AUTOMATIC,vm.book!!.letters.last().pause!!.state)
        shows("By post")
        ui.onNodeWithText("By post").assertIsDisplayed()
        shot("73-by-post")
        // More than 12 hours late, the return is paused instead and nothing is sent.
        val stale=send(d,"One more thought about the boat, for whenever you have time. Take your time.")
        Delayed.cancel(app,stale.id)
        val before=app.chatCalls
        assertTrue(Delayed.attempt(app,d.id,stale.id,stale.pause!!.due+13*hour,Transport(app.client)){false})
        assertEquals(before,app.chatCalls)
        waitFor{vm.book!!.resting?.pause?.state==PauseState.HELD}
        shows("Return paused")
        // Paused by itself, it said so once (a quiet notification, ByPost.kt).
        assertNotNull(db.setting("later/paused/"+stale.id))
        assertTrue(db.checkChain()>0)
    }

    // design-015 §3.3: a line typed and deleted, a draft left in the box and another profile opened all spare the letter
    // by post. The test runs the worker's logic itself after the due time.
    @Test fun typingADraftAndAnotherProfileSpareIt() {
        val d=open("A correspondent who answers long letters in the evening.")
        val vm=d.vm
        db.replySettings(d.id,ReplySettings(chooseTurn=true,later=true))
        app.changed()
        waitFor{free(d) && vm.book!!.replies.later && app.visibleChat==d.id}
        app.timingOutput=post(3)
        val letter=send(d,"The orchard is quiet now that the pickers have gone. I keep thinking about what my grandmother said "+
            "about pruning, that you cut for the tree you want in ten years. Take your time with this one.")
        assertEquals(Move.LATER,letter.pause!!.move)
        val due=letter.pause.due
        Delayed.cancel(app,letter.id)
        ui.onNodeWithTag("letter").performTextReplacement("I meant to say")
        ui.onNodeWithTag("letter").performTextReplacement("")
        ui.onNodeWithTag("letter").performTextReplacement("A draft for tomorrow.")
        waitFor{db.load(d.id).draft=="A draft for tomorrow."}
        assertTrue(db.load(d.id).letters.last().pause!!.live)
        shows("Writing back",substring=true)
        // While the owner writes in that chat, on screen, the worker waits and tries again.
        val calls=app.chatCalls
        assertFalse(Delayed.attempt(app,d.id,letter.id,due+60_000L,Transport(app.client)){false})
        assertEquals(calls,app.chatCalls)
        assertTrue(db.load(d.id).letters.last().pause!!.live)
        // Another profile opens: the letter by post still comes, written in its own profile, and the draft stays there.
        val other=db.settings(null,"Another voice entirely.","test-chat","June")
        app.changed()
        waitFor{vm.book?.id==other && !vm.busy}
        assertTrue(db.load(d.id).letters.last().pause!!.live)
        assertTrue(Delayed.attempt(app,d.id,letter.id,due+60_000L,Transport(app.client)){false})
        assertEquals(calls+1,app.chatCalls)
        val there=db.load(d.id)
        assertEquals(letter.id,there.letters.last().id)
        assertNotNull(there.letters.last().answer)
        assertEquals(PauseState.AUTOMATIC,there.letters.last().pause!!.state)
        assertEquals("A draft for tomorrow.",there.draft)
        assertTrue(db.checkChain()>0)
    }

    // design-015 §3.3: a postscript rests with the letter by post and is answered with it at its time, in one reply.
    @Test fun aPostscriptIsAnsweredWithItAtItsTime() {
        val d=open("A correspondent who answers long letters in the evening.")
        val vm=d.vm
        db.replySettings(d.id,ReplySettings(chooseTurn=true,later=true))
        app.changed()
        waitFor{free(d) && vm.book!!.replies.later}
        app.timingOutput=post(3)
        val long="I found my father’s logbook from the canal years. Every lock, every weather note, the price of diesel in "+
            "1987. I don’t know yet what to do with it. Take your time with this one."
        val first=send(d,long)
        assertEquals(Move.LATER,first.pause!!.move)
        val decided=app.timingCalls
        val ps="P.S. The heron came back this morning. Did you ever see one fish in the snow?"
        val second=send(d,ps)
        assertEquals(decided,app.timingCalls)
        assertEquals(Basis.POSTSCRIPT,second.pause!!.basis)
        assertEquals(first.pause.due,second.pause.due)
        assertTrue(second.pause.live)
        waitFor{work(second.id).singleOrNull()?.state==WorkInfo.State.ENQUEUED}
        waitFor{work(first.id).all{it.state==WorkInfo.State.CANCELLED}}
        shows("Goes with your next letter")
        shows("with your letter of",substring=true)
        shot("74-postscript")
        // At its time the worker answers both in one reply by post, and the note says so.
        Delayed.cancel(app,second.id)
        val calls=app.chatCalls
        assertTrue(Delayed.attempt(app,d.id,second.id,second.pause.due+60_000L,Transport(app.client)){false})
        assertEquals(calls+1,app.chatCalls)
        val words=text(messages(app.lastBody).last())
        assertTrue(words,words.contains("and the writer added this postscript"))
        assertTrue(words,words.contains("This is your reply by post to both."))
        assertEquals(long+"\n\n"+ps,words.substringAfter("Never quote this note.\n\n"))
        waitFor{free(d) && vm.book!!.letters.last().answer!=null}
        assertEquals(second.id,vm.book!!.letters.last().id)
        assertEquals(PauseState.AUTOMATIC,vm.book!!.letters.last().pause!!.state)
        shows("By post")
        shows("Went with your next letter")
        assertTrue(db.checkChain()>0)
    }
}
