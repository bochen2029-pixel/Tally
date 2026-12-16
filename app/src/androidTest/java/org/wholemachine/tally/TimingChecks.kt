package org.wholemachine.tally

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import kotlinx.serialization.json.*
import java.io.File

@RunWith(AndroidJUnit4::class)
class TimingChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    fun waitFor(f:()->Boolean)=ui.waitUntil(18000){f()}
    fun tap(label:String){
        val m=hasText(label) and isEnabled()
        waitFor{ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    fun icon(label:String){
        val m=hasContentDescription(label) and isEnabled()
        waitFor{ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()}
        ui.onNode(m).performSemanticsAction(SemanticsActions.OnClick)
    }
    fun shot(name:String){
        ui.waitForIdle();Thread.sleep(450)
        val bitmap=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$name.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }
    @After fun clean(){app.failed=false;app.switches.save(emptySet())}
    @Test fun typeInParts(){
        app.switches.save(emptySet())
        db.configure("typed","0")
        val seed=app.assets.open("tally.txt").bufferedReader().use{it.readText().trimEnd()}
        val id=db.settings(null,seed,"test-chat","Tally")
        app.changed()
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        fun free()=vm.page==Page.CHAT && !vm.sending && !vm.busy && vm.book?.id==id
        fun input(t:String){ui.onNodeWithTag("letter").performTextReplacement(t)}
        fun part(t:String,n:Int){
            input(t)
            icon("Add part")
            waitFor{free() && vm.book!!.queued.size==n}
        }
        waitFor{free()}
        assertEquals(MessageTiming.INSTANT,vm.timing)
        val initial=app.chatCalls
        icon("Settings")
        tap("Reply style")
        ui.onNodeWithText("Short pause").performScrollTo()
        tap("Short pause")
        ui.onNodeWithText("Saved on this phone").performScrollTo()
        shot("51-pause")
        tap("Save reply style")
        waitFor{free() && vm.timing==MessageTiming.PAUSE}
        Thread.sleep(2400)
        val p=listOf("I need a name for a bookshop.","There’s a catch…","It only opens after dark. Nothing too cute.")
        part(p[0],1)
        val firstDeadline=vm.sendAt
        assertTrue(firstDeadline>0)
        part(p[1],2)
        assertTrue(vm.sendAt>firstDeadline)
        val secondDeadline=vm.sendAt
        shot("52-inparts")
        input(p[2])
        waitFor{vm.sendAt==0L}
        ui.runOnIdle{ vm.dispatchIfDue(id,firstDeadline);vm.dispatchIfDue(id,secondDeadline) }
        assertEquals(0,db.load(id).letters.size)
        assertEquals(initial,app.chatCalls)
        assertEquals(p.take(2),db.load(id).queued)
        assertThrows(Exception::class.java){ db.begin(id,"unrelated","wrong",false) }
        val due=Plan.manual(id,"Old follow-up",System.currentTimeMillis(),"wake")
        db.add(due)
        assertFalse(db.claim(due,System.currentTimeMillis()))
        db.closePlan(due,"cancelled")
        tap("Send all")
        waitFor{free() && vm.book!!.letters.size==1 && vm.book!!.letters[0].answer!=null}
        assertEquals(initial+1,app.chatCalls)
        val paired=db.load(id).letters.single()
        assertEquals(p,paired.parts)
        assertEquals(p.asLetter(),paired.user)
        assertTrue(db.load(id).queued.isEmpty())
        val lines=Json.parseToJsonElement(app.lastBody).jsonObject["messages"]!!.jsonArray
        assertEquals(2,lines.size)
        assertEquals(seed,lines.first().jsonObject.getValue("content").jsonPrimitive.content)
        assertEquals(p.asLetter(),lines.last().jsonObject.getValue("content").jsonPrimitive.content)
        ui.onNodeWithText("Read").assertIsDisplayed()
        shot("53-combined")
        ui.runOnIdle {
            vm.changeDraft("Another thought")
            vm.submitText()
            vm.changeDraft("written immediately")
        }
        waitFor{free() && vm.book!!.queued.size==1}
        assertEquals("written immediately",vm.draft)
        assertEquals(0L,vm.sendAt)
        icon("Edit together")
        waitFor{free() && vm.book!!.queued.isEmpty()}
        assertEquals("Another thought\n\nwritten immediately",vm.draft)
        part("I have one more detail…",1)
        val armed=vm.sendAt
        assertTrue(armed>0)
        icon("Pause sending")
        assertEquals(0L,vm.sendAt)
        icon("Edit together")
        waitFor{free() && vm.book!!.queued.isEmpty()}
        assertEquals("I have one more detail…",vm.draft)
        part("On a platform…",1)
        icon("Library")
        waitFor{vm.page==Page.LIBRARY && vm.sendAt==0L}
        val other=db.settings(null,"Another entirely separate voice.",null,"June")
        app.changed()
        waitFor{vm.book?.id==other}
        assertTrue(vm.book!!.queued.isEmpty())
        assertEquals(MessageTiming.INSTANT,vm.timing)
        db.switch(id);app.changed()
        waitFor{free() && vm.book!!.queued.size==1}
        assertEquals(0L,vm.sendAt)
        assertEquals(initial+1,app.chatCalls)
        part("Near the station.",2)
        val dueAt=vm.sendAt
        waitFor{free() && vm.book!!.letters.size==2 && vm.book!!.letters.last().answer!=null}
        assertTrue(android.os.SystemClock.elapsedRealtime()>=dueAt)
        assertEquals(initial+2,app.chatCalls)
        assertEquals(listOf("On a platform…","Near the station."),db.load(id).letters.last().parts)
        ui.runOnIdle{vm.saveReplySettings(vm.book!!.replies.copy(timing=MessageTiming.MANUAL))}
        waitFor{free() && vm.timing==MessageTiming.MANUAL}
        part("Is the name still right?",1)
        assertEquals(0L,vm.sendAt)
        app.failed=true
        tap("Send now")
        waitFor{free() && vm.book!!.pending?.failure!=null}
        val pending=vm.book!!.pending!!
        app.failed=false
        tap("Retry")
        waitFor{free() && vm.book!!.pending==null}
        assertEquals(3,db.load(id).letters.size)
        assertEquals(pending.id,db.load(id).letters.last().id)
        assertEquals(listOf("Is the name still right?"),db.load(id).letters.last().parts)
        assertEquals(initial+4,app.chatCalls)
        assertTrue(db.checkChain()>7)
    }
}
