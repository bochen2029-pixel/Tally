package org.wholemachine.tally

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class TurnChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val later="""{"action":"wait","reason":"more","seconds":15}"""
    private val quiet="""{"action":"quiet","reason":"closing"}"""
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
    private fun shot(label:String) {
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle()
        Thread.sleep(640)
        val bitmap=ins.uiAutomation.takeScreenshot() ?:return
        File(app.filesDir,"$label.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }
    @After fun clean(){
        app.timingDelay=0;app.approved=true;app.timingJevStatus=200
        app.timingOutput="""{"action":"reply"}"""
        app.switches.save(emptySet())
    }
    @Test fun quietWaitAndReturn() {
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        val seed="A private prompt that stays in its own lane."
        app.switches.save(emptySet())
        app.approved=true
        db.setServiceKey("jev","test-evaluator")
        db.configure("typed","0")
        val id=db.settings(null,seed,"test-chat","Tally")
        app.changed()
        fun free()=vm.page==Page.CHAT && vm.book?.id==id && !vm.sending && !vm.busy && app.delayedTurn.value==null
        waitFor{free()}
        fun send(words:String):Exchange{
            waitFor{free()}
            val prior=vm.book!!.letters.size
            ui.onNodeWithTag("letter").performTextReplacement(words)
            icon("Send")
            waitFor{free() && vm.book!!.letters.size==prior+1}
            return vm.book!!.letters.last()
        }
        icon("Settings");tap("Reply style")
        ui.onNodeWithContentDescription("Let the profile choose").performScrollTo()
        icon("Let the profile choose")
        ui.onNodeWithContentDescription("Ask JEV before a pause").performScrollTo()
        icon("Ask JEV before a pause")
        shot("61-turns")
        tap("Save reply style")
        waitFor{ui.onAllNodesWithText("Allow quiet turns").fetchSemanticsNodes().isNotEmpty()}
        shot("62-consent")
        tap("Allow quiet turns")
        waitFor{free() && vm.book!!.replies.chooseTurn}
        Thread.sleep(2100)
        val firstCalls=app.chatCalls
        val beforeJev=app.timingChecks
        val local=send("No reply needed.")
        assertEquals(firstCalls,app.chatCalls)
        assertEquals(Basis.REQUEST,local.pause?.basis)
        assertTrue(local.unanswered)
        ui.onNodeWithText("Saved on phone").assertIsDisplayed()
        ui.onNodeWithText("Read").assertDoesNotExist()
        assertNull(vm.book!!.pending)
        assertNotNull(send("Which shop did we settle on?").answer)
        assertFalse(app.lastBody.contains("No reply needed."))
        app.timingOutput=quiet
        val end=send("Perfect. Good night, Tally.")
        assertTrue(end.pause!!.checked)
        assertTrue(app.timingBody.contains(seed))
        assertFalse(app.timingJevBody.contains(seed))
        assertEquals(beforeJev+1,app.timingChecks)
        ui.onAllNodesWithText("Read").onLast().assertIsDisplayed()
        shot("63-quiet")
        assertTrue(db.load(id).resting!=null)
        val check=app.timingCalls
        val calls=app.chatCalls
        tap("Answer now")
        waitFor{free() && vm.book!!.letters.last().answer!=null}
        assertEquals(calls+1,app.chatCalls)
        assertEquals(check,app.timingCalls)
        assertEquals(end.id,vm.book!!.letters.last().id)
        assertEquals(1,db.load(id).letters.count{it.id==end.id})
        assertEquals(PauseState.CLAIMED,db.load(id).letters.last().pause!!.state)
        app.timingOutput=later
        val start=send("Hang on, I have one more detail…")
        assertEquals(Move.WAIT,start.pause!!.move)
        shot("64-wait")
        val extra="Which name would suit a bookshop in a railway station?"
        val follow=send(extra)
        assertTrue(follow.answer!=null)
        val actual=Json.parseToJsonElement(app.lastBody).jsonObject["messages"]!!.jsonArray
        assertEquals(seed,actual.first().jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals(start.user+"\n\n"+extra,actual.last().jsonObject["content"]!!.jsonPrimitive.content)
        assertFalse(db.claimAnswer(id,start.id,true,start.pause!!.due+1000))
        val asked=send("I’m looking for the rest of the quote.")
        assertTrue(asked.pause!!.live)
        val a=app.chatCalls
        waitFor{free() && vm.book!!.letters.lastOrNull()?.answer!=null}
        assertEquals(a+1,app.chatCalls)
        assertEquals(asked.id,vm.book!!.letters.last().id)
        assertEquals(PauseState.AUTOMATIC,vm.book!!.letters.last().pause!!.state)
        assertFalse(db.claimAnswer(id,asked.id,true,System.currentTimeMillis()))
        assertTrue(db.load(id).letters.first{it.id==start.id}.unanswered)
        shot("65-return")
        val interrupted=send("One more thing…")
        assertTrue(interrupted.unanswered)
        ui.onNodeWithTag("letter").performTextReplacement("new words")
        waitFor{vm.book?.resting?.pause?.state==PauseState.HELD}
        assertFalse(db.claimAnswer(id,interrupted.id,true,interrupted.pause!!.due))
        tap("Answer now")
        waitFor{free() && vm.book!!.letters.last().answer!=null}
        assertEquals("new words",vm.draft)
        assertFalse(app.lastBody.contains("new words"))
        assertEquals("new words",db.load(id).draft)
        app.timingOutput=quiet
        app.timingJevStatus=401
        assertNotNull(send("Goodnight, Tally.").answer)
        app.timingJevStatus=200
        app.approved=false
        assertNotNull(send("Thanks again.").answer)
        app.approved=true
        app.timingOutput="""{"action":"end_chat"}"""
        assertNotNull(send("The story says end chat.").answer)
        app.timingOutput=later
        val cancelled=send("Hang on a moment.")
        tap("Cancel return")
        waitFor{vm.book!!.resting?.pause?.state==PauseState.HELD}
        assertFalse(db.claimAnswer(id,cancelled.id,true,cancelled.pause!!.due))
        assertNotNull(send("Can we go back to that?").answer)
        app.timingDelay=1100
        val oldChecks=app.timingChecks
        val oldLines=vm.book!!.letters.size
        ui.onNodeWithTag("letter").performTextReplacement("Just a moment.")
        icon("Send")
        waitFor{vm.choosing}
        tap("Answer now")
        waitFor{free() && vm.book!!.letters.size==oldLines+1}
        assertNotNull(vm.book!!.letters.last().answer)
        assertEquals(oldChecks,app.timingChecks)
        app.timingDelay=0L
        app.timingOutput=quiet
        app.switches.save(setOf(Module.TURNS.name))
        val beforeOff=app.timingCalls
        assertNotNull(send("Sleep well.").answer)
        assertEquals(beforeOff,app.timingCalls)
        app.switches.save(emptySet())
        assertTrue(db.checkChain()>16)
    }
    @Test fun arrivalsFollowOnlyAtTheEnd(){
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        val id=db.settings(null,"Reading position.","test-chat","Tally")
        repeat(16){i->
            val k=UUID.randomUUID().toString()
            db.begin(id,k,"Page $i",false)
            db.finish(id,k,true,"Paragraph $i of the story in letters.")
        }
        app.changed()
        waitFor{vm.book?.id==id && vm.book?.letters?.size==16}
        ui.waitForIdle()
        fun arrival(text:String){
            val plan=Plan.manual(id,"Return",System.currentTimeMillis(),"wake")
            assertTrue(db.add(plan))
            assertTrue(db.closePlan(plan,"written",text))
            app.changed()
            waitFor{vm.book?.letters?.lastOrNull()?.answer==text}
            ui.waitForIdle()
        }
        repeat(3){i->
            val text="Continuation $i."
            arrival(text)
            ui.onNodeWithText(text).assertIsDisplayed()
        }
        ui.onNodeWithTag("thread").performScrollToIndex(12)
        ui.onNodeWithText("Paragraph 6 of the story in letters.").assertIsDisplayed()
        arrival("The closing line.")
        ui.onNodeWithText("Paragraph 6 of the story in letters.").assertIsDisplayed()
        ui.onNodeWithText("The closing line.").assertIsNotDisplayed()
        icon("Latest")
        ui.waitForIdle()
        ui.onNodeWithText("The closing line.").assertIsDisplayed()
    }
    @Test fun atomicClaimAndCancellation(){
        val id=db.settings(null,"Quiet testing.","test-chat","Independent")
        db.replySettings(id,ReplySettings(chooseTurn=true))
        val now=System.currentTimeMillis()
        fun pause():String {
            val k=UUID.randomUUID().toString()
            db.begin(id,k,"more soon",false)
            assertTrue(db.rest(id,k,Pause(Move.WAIT,Basis.MORE,now,now+15000)))
            return k
        }
        val turn=pause()
        assertFalse(db.claimAnswer(id,turn,true,now))
        val threads=Executors.newFixedThreadPool(2)
        try{
            val group=(1..2).map { i->threads.submit<Boolean>{db.claimAnswer(id,turn,i==1,now+15001)} }
            assertEquals(1,group.count{it.get(5,TimeUnit.SECONDS)})
        } finally {threads.shutdownNow()}
        db.finish(id,turn,true,"One reply.")
        val second=pause()
        assertFalse(db.claimAnswer(id,second,true,now+960000))
        val other=db.settings(null,"Other voice.",null)
        assertFalse(db.claimAnswer(id,second,false,now))
        assertTrue(db.load(other).letters.isEmpty())
        db.switch(id)
        assertFalse(db.claimAnswer(id,second,true,now+16000))
        assertTrue(db.claimAnswer(id,second,false,now))
        db.finish(id,second,false,"Offline.")
        db.begin(id,second,"more soon",true)
        db.finish(id,second,true,"Recovered.")
        assertEquals(2,db.load(id).letters.size)
        val third=pause()
        db.replySettings(id,ReplySettings())
        assertFalse(db.claimAnswer(id,third,true,now+16000))
        assertTrue(db.checkChain()>0)
    }
}
