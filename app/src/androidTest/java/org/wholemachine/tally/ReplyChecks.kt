package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.graphics.Bitmap
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReplyChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val privatePrompt="This is the private voice. Use it exactly.  "
    val request="Just sit with that a second. I don’t need advice."
    fun waitFor(f:()->Boolean)=ui.waitUntil(20000){f()}
    fun text(q:String)=waitFor{ui.onAllNodesWithText(q,substring=true).fetchSemanticsNodes().isNotEmpty()}
    fun tap(q:String){
        val match=hasText(q) and isEnabled()
        waitFor{ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(match).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    fun icon(q:String){
        waitFor{ui.onAllNodes(hasContentDescription(q) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription(q).performSemanticsAction(SemanticsActions.OnClick)
    }
    fun shot(name:String){
        ui.waitForIdle();Thread.sleep(540)
        val bmp=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$name.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        bmp.recycle()
    }
    @After fun clean(){
        app.styleCase=false
        app.reviewer.reset()
        app.reviewWait=0
        app.failSecond=false
        app.slowSecond=false
        app.reviewChoice="quiet"
        app.reviewStatus=200
        app.switches.save(emptySet())
        db.configure("typed","0")
        app.changed()
    }
    @Test fun singleMessageAndPunctuation(){
        app.switches.save(emptySet())
        app.styleCase=false
        db.setServiceKey("deepgram","test-voice")
        db.configure("typed","1")
        app.phrases.clear()
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        val id=db.settings(null,vm.seed,"test-chat","Tally")
        db.replySettings(id,ReplySettings(LengthMode.AUTO))
        app.changed()
        fun ready()=vm.book?.id==id && vm.page==Page.CHAT && !vm.busy && !vm.sending && vm.playing==null
        waitFor{ready()}
        fun selectDashSetting(){
            icon("Settings")
            tap("Reply style")
            val toggle=ui.onNodeWithContentDescription("Remove em dashes")
            toggle.performScrollTo()
            icon("Remove em dashes")
        }
        selectDashSetting()
        ui.onNodeWithContentDescription("Remove em dashes").assertIsOn()
        shot("71-punctuation")
        tap("Save reply style")
        waitFor{ready() && vm.book!!.replies.removeEmDashes}
        val calls=app.chatCalls
        ui.onNodeWithTag("letter").performTextInput("hi")
        icon("Send")
        waitFor{ready() && vm.book!!.letters.singleOrNull()?.answer!=null}
        val raw="Hi — what’s on your mind?"
        val visible="Hi, what’s on your mind?"
        assertEquals(calls+1,app.chatCalls)
        assertEquals(raw,db.load(id).letters.single().answer)
        assertEquals(listOf(visible),app.phrases.toList())
        ui.onNodeWithText("Read").assertIsDisplayed()
        ui.onNodeWithText(visible).assertIsDisplayed()
        ui.onNodeWithText(raw).assertDoesNotExist()
        ui.runOnIdle { androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime()) }
        Thread.sleep(1900)
        shot("72-read")
        ui.activityRule.scenario.recreate()
        text(visible)
        ui.onNodeWithText("Read").assertIsDisplayed()
        selectDashSetting()
        tap("Save reply style")
        waitFor{ready() && !vm.book!!.replies.removeEmDashes}
        ui.onNodeWithText(raw).assertIsDisplayed()
        assertEquals(calls+1,app.chatCalls)
        assertEquals(vm.seed,db.load(id).prompt)
        assertTrue(db.checkChain()>0)
    }
    @Test fun reviewAndRecover(){
        app.switches.save(emptySet())
        db.setServiceKey("jev","test-evaluator")
        db.setServiceKey("deepgram","test-voice")
        db.configure("typed","1")
        val id=db.settings(null,privatePrompt,"test-chat","Tally")
        app.styleCase=true
        app.draftCount=0
        app.phrases.clear()
        app.changed()
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        waitFor{vm.book?.id==id && vm.latest?.jev==true}
        icon("Settings")
        tap("Reply style")
        tap("Auto")
        text("Just listen")
        shot("41-length")
        tap("Next example")
        text("Walk me through")
        ui.onNodeWithText("Observe").performScrollTo()
        tap("Observe")
        ui.onNodeWithText("Time for JEV").performScrollTo()
        shot("42-observe")
        tap("Review first")
        ui.onNodeWithContentDescription("Review hands-free turns").performScrollTo()
        shot("43-review")
        tap("Save reply style")
        text("Allow one retry")
        shot("44-consent")
        tap("Allow one retry")
        waitFor{vm.page==Page.CHAT && !vm.busy}
        assertEquals(LengthMode.AUTO,db.load(id).replies.length)
        assertEquals(ReviewMode.FIRST,db.load(id).replies.review)
        ui.onNodeWithTag("letter").performTextInput(request)
        icon("Send")
        waitFor{vm.book?.lastNote?.outcome==Outcome.REVISED && vm.playing==null}
        val first=db.load(id)
        assertEquals(2,app.draftCount)
        assertEquals(1,app.reviewCount)
        assertEquals(request,first.letters.single().user)
        assertEquals("I’m here.",first.letters.single().answer)
        assertEquals(listOf("I’m here."),app.phrases.toList())
        assertFalse(app.reviewJson.contains(privatePrompt))
        assertTrue(app.reviewJson.contains("First draft"))
        assertFalse(app.lastBody.contains("First draft"))
        assertTrue(app.lastBody.contains("Only acknowledge the feeling"))
        icon("Settings");tap("Reply style")
        ui.onNodeWithText("option probability",substring=true).performScrollTo()
        text("One retry delivered")
        shot("45-note")
        icon("Back");icon("Back")
        val settings=first.replies
        fun drive(expected:Outcome,opts:ReplySettings=settings,spoken:Boolean=false,turnText:String=request):Delivered{
            val key=UUID.randomUUID().toString()
            app.draftCount=0
            db.replySettings(id,opts)
            db.begin(id,key,turnText,false)
            val b=db.load(id)
            val base=conversation(b,turnText,true)
            val emitted=StringBuilder()
            val r=app.reviewer.deliver(b,key,base,Transport(app.client),requireNotNull(db.account()),spoken,{},{emitted.append(it)})
            assertEquals(r.text,emitted.toString())
            assertEquals(expected,r.note.outcome)
            db.finish(id,key,true,r.text,r.frame.recalled,r.note)
            r.observe?.invoke()
            return r
        }
        drive(Outcome.STREAM,spoken=true)
        assertEquals(1,app.reviewCount)
        drive(Outcome.REVISED,settings.copy(speech=true),true)
        drive(Outcome.LOW,settings.copy(threshold=99))
        assertEquals(1,app.draftCount)
        app.failSecond=true
        assertEquals("First draft. Here is some advice.",drive(Outcome.FALLBACK).text)
        app.failSecond=false
        app.reviewStatus=401
        drive(Outcome.UNAVAILABLE)
        val afterError=app.reviewCount
        drive(Outcome.PAUSED)
        assertEquals(afterError,app.reviewCount)
        app.reviewStatus=200
        app.reviewer.reset()
        app.reviewWait=1600L
        val start=android.os.SystemClock.elapsedRealtime()
        drive(Outcome.UNAVAILABLE,settings.copy(deadline=250))
        assertTrue(android.os.SystemClock.elapsedRealtime()-start<1400)
        app.reviewWait=0L
        app.reviewer.reset()
        drive(Outcome.WAIT,settings.copy(review=ReviewMode.OBSERVE))
        waitFor{db.load(id).lastNote?.outcome==Outcome.OBSERVED}
        assertEquals(1,app.draftCount)
        // A late observation must not overwrite a newer turn's decision.
        app.reviewWait=400
        val observed=app.reviewCount
        drive(Outcome.WAIT,settings.copy(review=ReviewMode.OBSERVE))
        waitFor{app.reviewCount>observed}
        val newer=drive(Outcome.STREAM,settings.copy(review=ReviewMode.OFF))
        Thread.sleep(520)
        assertEquals(newer.note,db.load(id).lastNote)
        app.reviewWait=0
        // Test the opt-in memory candidate against a real SQLite conversation.
        val story=UUID.randomUUID().toString()
        db.begin(id,story,"As a child I held a screw for my father.",false)
        db.finish(id,story,true,"He wanted you nearby.")
        repeat(4){n->
            val k=UUID.randomUUID().toString()
            db.begin(id,k,"A recent exchange "+n,false)
            db.finish(id,k,true,"Just a short letter.")
        }
        db.memoryOptions(id,true,4)
        app.reviewChoice="restore"
        val restored=drive(Outcome.REVISED,settings.copy(weak=true),turnText="The toolbox has an envelope of little screws.")
        assertEquals(story,restored.frame.recalled.single().source)
        assertTrue(app.reviewJson.contains("my father"))
        assertTrue(app.lastBody.contains("my father"))
        assertEquals(story,db.load(id).memory.receipts[restored.note.turn]!!.single().source)
        app.reviewChoice="quiet"
        val count=app.reviewCount
        drive(Outcome.SKIP,turnText="Do you know my password?")
        app.switches.save(setOf(Module.REVIEW.name))
        drive(Outcome.STREAM)
        app.switches.save(emptySet())
        db.setServiceKey("jev","")
        drive(Outcome.MISSING)
        assertEquals(count,app.reviewCount)
        val other=db.settings(null,"Separate profile",null)
        assertEquals(ReplySettings(),db.load(other).replies)
        assertNull(db.load(other).lastNote)
        assertEquals(settings,db.load(id).replies)
        assertTrue(db.checkChain()>20)
        app.changed()
    }
}
