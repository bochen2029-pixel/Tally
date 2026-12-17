package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId

// Quiet hours and the background budget, phone-wide. A letter by post due inside quiet hours makes no request
// and moves to their end, and Answer now still answers. With a budget of one, the first background request of
// the day goes through and the next is held until midnight.
@RunWith(AndroidJUnit4::class)
class QuietChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val returns=mutableListOf<String>()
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
    private fun work(turn:String)=WorkManager.getInstance(app).getWorkInfosForUniqueWork("later-$turn").get()
    // The settings are phone-wide, so every test leaves them as a fresh install has them.
    private fun reset(){
        Unattended.configure(app,QuietPlan())
        db.configure("quiet/count","")
        db.configure("quiet/held","")
    }
    @Before fun start()=reset()
    @After fun clean(){
        returns.forEach{Delayed.cancel(app,it)}
        reset()
        app.timingOutput="""{"action":"reply"}"""
        app.switches.save(emptySet())
    }

    private class Desk(val vm:HomeModel,val id:String)
    private fun open():Desk{
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        app.switches.save(emptySet())
        db.configure("typed","0")
        val id=db.settings(null,"A correspondent who answers long letters in the evening.","test-chat","Tally")
        db.replySettings(id,ReplySettings(chooseTurn=true,later=true))
        app.changed()
        val d=Desk(vm,id)
        waitFor{free(d) && vm.book!!.replies.later}
        return d
    }
    private fun free(d:Desk)=d.vm.page==Page.CHAT && d.vm.book?.id==d.id && !d.vm.sending && !d.vm.busy && app.delayedTurn.value==null
    // A letter the timing decision sends by post an hour later. The test runs the worker's logic itself.
    private fun letterByPost(d:Desk,words:String):Exchange{
        waitFor{free(d)}
        app.timingOutput="""{"action":"later","hours":1}"""
        val prior=d.vm.book!!.letters.size
        ui.onNodeWithTag("letter").performTextReplacement(words)
        icon("Send")
        waitFor{free(d) && d.vm.book!!.letters.size==prior+1}
        val e=d.vm.book!!.letters.last()
        assertEquals(Move.LATER,e.pause!!.move)
        assertTrue(e.pause.live)
        Delayed.cancel(app,e.id)
        returns+=e.id
        return e
    }
    // Quiet hours from an hour before t to two hours after it, on the phone's clock.
    private fun quietAround(t:Long):QuietPlan{
        val local=Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault())
        val minute=local.hour*60+local.minute
        return QuietPlan(on=true,start=(minute+23*60)%(24*60),end=(minute+120)%(24*60))
    }

    @Test fun quietHoursHoldALetterByPost(){
        val d=open()
        val posted=letterByPost(d,"The orchard is quiet now that the pickers have gone. I keep thinking about what my grandmother "+
            "said about pruning, that you cut for the tree you want in ten years. No rush, think it over.")
        val due=posted.pause!!.due
        val plan=quietAround(due)
        Unattended.configure(app,plan)
        val end=plan.until(due)!!
        assertTrue(end>due && end<=due+2*3_600_000L)
        assertFalse(Unattended.mayNotify(app,due))
        assertTrue(Unattended.mayNotify(app,end))
        // The worker's attempt at the due time: nothing reaches the provider fixture.
        val calls=app.chatCalls
        assertTrue(Delayed.attempt(app,d.id,posted.id,due,Transport(app.client)){false})
        assertEquals(calls,app.chatCalls)
        // The pause stays open with its time moved to the end of quiet hours (kept out of the night like any
        // letter by post), and its return is scheduled again.
        val moved=morningAfter(end)
        val last=db.load(d.id).letters.last()
        assertEquals(posted.id,last.id)
        assertNull(last.answer)
        assertTrue(last.pause!!.live)
        assertEquals(moved,last.pause.due)
        assertEquals(posted.pause.at,last.pause.at)
        waitFor{work(posted.id).any{it.state==WorkInfo.State.ENQUEUED}}
        val held=Unattended.held(app).first()
        assertEquals("post",held.kind)
        assertEquals(moved,held.at)
        assertTrue(held.why.startsWith("Quiet hours until"))
        // The chat line shows the new time, and Answer now still answers at once.
        shows("Writing back · around "+aroundTime(moved,System.currentTimeMillis()))
        tap("Answer now")
        waitFor{free(d) && d.vm.book!!.letters.last().answer!=null}
        assertEquals(calls+1,app.chatCalls)
        assertEquals(PauseState.CLAIMED,db.load(d.id).letters.last().pause!!.state)
        shows("On request")
        assertTrue(db.checkChain()>0)
    }

    @Test fun aReturnPausedByNoneListsNoNewTime(){
        val d=open()
        Unattended.configure(app,QuietPlan(limit=0))
        val posted=letterByPost(d,"The ice on the pond went grey this week and the heron has stopped coming. I keep a list of "+
            "the days it stood there. Take your time with this one.")
        val calls=app.chatCalls
        assertTrue(Delayed.attempt(app,d.id,posted.id,posted.pause!!.due,Transport(app.client)){false})
        assertEquals(calls,app.chatCalls)
        // With the budget at None the return pauses instead of moving, so Held lately shows no new time for it.
        assertEquals(PauseState.HELD,db.load(d.id).letters.last().pause!!.state)
        assertTrue(Unattended.held(app).none{it.ref=="post/"+posted.id})
        shows("Return paused")
    }

    @Test fun budgetOfOneAllowsTheFirstAndHoldsTheSecond(){
        val d=open()
        Unattended.configure(app,QuietPlan(limit=1))
        val posted=letterByPost(d,"I found my father’s logbook from the canal years. Every lock, every weather note, the price of "+
            "diesel in 1987. I don’t know yet what to do with it. Take your time with this one.")
        val t=posted.pause!!.due
        db.configure("quiet/count","")
        assertEquals(0,Unattended.used(app,t))
        // The first background request of the day goes through and is counted: the letter is written by post.
        val calls=app.chatCalls
        assertTrue(Delayed.attempt(app,d.id,posted.id,t,Transport(app.client)){false})
        assertEquals(calls+1,app.chatCalls)
        waitFor{free(d) && d.vm.book!!.letters.last().answer!=null}
        assertEquals(PauseState.AUTOMATIC,db.load(d.id).letters.last().pause!!.state)
        shows("By post")
        assertEquals(1,Unattended.used(app,t))
        // The second, at the same moment, is held until the next local midnight and isn't counted.
        val second=Unattended.askFor(app,"go","go/check/1",t)
        assertFalse(second.ok)
        val midnight=Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate().plusDays(1)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(midnight,second.at)
        assertEquals("Today’s background budget is spent.",second.why)
        assertEquals(1,Unattended.used(app,t))
        assertEquals(calls+1,app.chatCalls)
        // Settings shows the budget and the held request with its reason.
        icon("Settings")
        tap("Quiet hours and budget")
        shows("Background requests a day")
        shows(Unattended.used(app,System.currentTimeMillis()).toString()+" of 1 today")
        shows("Correspondence Go")
        shows("Today’s background budget is spent.")
        tap("None")
        waitFor{Unattended.plan(app).limit==0}
        shows("None allowed")
    }
}
