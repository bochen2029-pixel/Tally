package org.wholemachine.tally

import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

// Usage on this phone and the lit window. Every service is a fixture in TallyRunner.
@RunWith(AndroidJUnit4::class)
class UsageChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    fun waitFor(f:()->Boolean)=ui.waitUntil(20000){f()}
    fun text(q:String)=waitFor{ui.onAllNodesWithText(q,substring=true).fetchSemanticsNodes().isNotEmpty()}
    fun tap(q:String){
        val match=hasText(q) and isEnabled()
        waitFor{ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(match).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    fun icon(q:String){
        val match=hasContentDescription(q) and isEnabled()
        waitFor{ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(match).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    // calls, failed, sent and received bytes, once the meter has written what it holds
    fun counted(service:String,kind:String?=null):LongArray{
        settleUsage(app)
        val sql="SELECT coalesce(sum(calls),0),coalesce(sum(failed),0),coalesce(sum(sent),0),coalesce(sum(received),0) FROM usage WHERE service=?"+
            (if(kind!=null)" AND kind=?" else "")
        return db.readableDatabase.rawQuery(sql,listOfNotNull(service,kind).toTypedArray()).use{c->c.moveToFirst();LongArray(4){c.getLong(it)}}
    }
    fun profile(name:String):Pair<HomeModel,String>{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        val id=db.settings(null,vm.seed,"test-chat",name)
        app.changed()
        waitFor{vm.book?.id==id && vm.page==Page.CHAT && !vm.busy && !vm.sending && app.visibleChat==id}
        return vm to id
    }
    @After fun reset(){
        app.switches.save(emptySet())
        app.changed()
    }

    @Test fun countsOneLetterOnThisPhone(){
        val (vm,id)=profile("Tally")
        clearUsage(app)
        val calls=app.chatCalls
        ui.onNodeWithTag("letter").performTextInput("hi")
        icon("Send")
        waitFor{!vm.sending && vm.book?.id==id && vm.book!!.letters.singleOrNull()?.answer!=null}
        assertEquals(calls+1,app.chatCalls)
        // The reply body is closed before the letter is saved, so its bytes are already counted.
        waitFor{counted("Refuseless","letters")[3]>0L}
        val letter=counted("Refuseless","letters")
        assertEquals(1L,letter[0])
        assertEquals(0L,letter[1])
        assertTrue(letter[2]>0L)
        assertEquals(0L,counted("Refuseless","decisions")[0])
        icon("Settings")
        tap("Usage")
        text("Refuseless")
        text("1 letter")
        text("Counted on this phone")
        tap("Clear history")
        tap("Clear")
        waitFor{counted("Refuseless")[0]==0L}
        text("Nothing counted")
        icon("Back")
        waitFor{vm.page==Page.SETTINGS}
    }

    @Test fun lightsTheWindow(){
        val (vm,id)=profile("June")
        // On screen: nothing is waiting.
        val open=windowState(app)
        assertFalse(open.letter)
        assertEquals("June",open.name)
        // Leaving the chat records the look. A letter that arrives afterwards lights the window.
        icon("Settings")
        waitFor{vm.page==Page.SETTINGS && app.visibleChat==null}
        Thread.sleep(30)
        val turn=UUID.randomUUID().toString()
        db.begin(id,turn,"Are you still up?",false)
        db.finish(id,turn,true,"Yes. The lamp is on.")
        val waiting=windowState(app)
        assertTrue(waiting.letter)
        assertEquals("A letter is waiting",waiting.line)
        // Opening the chat puts it out.
        icon("Back")
        waitFor{vm.page==Page.CHAT && app.visibleChat==id}
        assertFalse(windowState(app).letter)
        // A planned return sends up smoke and names the profile.
        db.setAwake(id,true)
        assertTrue(db.add(Plan.manual(id,"The lamp",System.currentTimeMillis()+7_200_000L,"wake")))
        val planned=windowState(app)
        assertTrue(planned.smoke)
        assertFalse(planned.letter)
        assertEquals("June plans to write",planned.line)
        db.setAwake(id,false)
        assertNotEquals("June plans to write",windowState(app).line)
        // TallyApp.changed() calls this constantly. It must stay cheap and never throw.
        repeat(40){refreshWidgets(app)}
        // The scene draws at both widget shapes, by night and at noon, lit and dark.
        for(hour in listOf(23f,12f))for((w,h) in listOf(220 to 220,500 to 220)){
            val lit=litWindowScene(w,h,hour,true,true,2f)
            val dark=litWindowScene(w,h,hour,false,false,2f)
            assertEquals(w,lit.width);assertEquals(h,lit.height)
            assertEquals(w,dark.width);assertEquals(h,dark.height)
            assertFalse(lit.sameAs(dark))
            lit.recycle();dark.recycle()
        }
        // The RemoteViews layout inflates outside the launcher and carries the line.
        val shown=ui.runOnUiThread{
            litWindowViews(app,planned,250,110,21.5f).apply(app,FrameLayout(app)).findViewById<TextView>(R.id.lit_line).text.toString()
        }
        assertEquals("June plans to write",shown)
    }
}
