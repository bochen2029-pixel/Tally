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
import java.io.File

@RunWith(AndroidJUnit4::class)
class ProviderChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val model get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    fun waitFor(f:()->Boolean)=ui.waitUntil(24000L){f()}
    fun hit(m:SemanticsMatcher){
        waitFor{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    fun tap(s:String)=hit(hasText(s))
    fun icon(s:String)=hit(hasContentDescription(s))
    fun shot(name:String){
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle();Thread.sleep(670)
        val bmp=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$name.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        bmp.recycle()
    }
    @After fun restore(){
        app.denyModels=false
        app.denyWeb=false
        app.webPrefs().edit().clear().commit()
        app.switches.save(emptySet())
        db.clearKey()
        db.settings(null,"Test chat","test-chat")
        app.changed()
    }
    @Test fun searchAndReadWithIndependentKey(){
        val vm=model
        app.switches.save(emptySet())
        db.configure("typed","0")
        val id=db.settings(null,vm.seed,"test-chat","Tally")
        app.changed()
        waitFor{vm.book?.id==id}
        assertEquals(WebAccess(),app.webAccess(id))
        icon("Settings")
        ui.onNodeWithText("Web access").performScrollTo()
        tap("Web access")
        icon("Search the web")
        icon("Read a page")
        ui.onNodeWithTag("webKey").performTextReplacement("deep-fixture")
        tap("Save web access")
        waitFor{!vm.busy && !vm.webSettings}
        assertEquals(WebAccess(true,true),app.webAccess(id))
        assertEquals("test-chat",db.account()?.key)
        assertEquals("deep-fixture",db.accounts().entries[ModelHost.DEEPSEEK]?.key)
        tap("Web access")
        shot("113-web")
        hit(hasContentDescription("Back") and hasAnyAncestor(isDialog()))
        waitFor{!vm.webSettings}
        icon("Back")
        waitFor{vm.page==Page.CHAT}
        val n=app.callsByDestination.size
        fun send(text:String){
            val old=db.load(id).letters.size
            ui.onNodeWithTag("letter").performTextReplacement(text)
            icon("Send")
            waitFor{!vm.sending && vm.book?.letters?.size==old+1}
        }
        send("Search the web for The Night Shelf hours")
        assertEquals(listOf("api.deepseek.com/v1/tools/search","api.refuseless.com/v1/chat/completions"),app.callsByDestination.drop(n))
        assertFalse(app.webRequest.contains("Tally"))
        assertTrue(app.webRequest.contains("The Night Shelf hours"))
        assertTrue(app.lastBody.contains("The shop opens at sunset"))
        assertFalse(app.lastBody.contains("deep-fixture"))
        val receipt=db.load(id).letters.single()
        assertEquals(2,references(receipt.webRefs).size)
        shot("114-webreply")
        tap("Web sources · 2")
        shot("115-sources")
        hit(hasContentDescription("Back") and hasAnyAncestor(isDialog()))
        send("Read https://example.org/hours and summarize")
        assertEquals("""{"url":"https://example.org/hours"}""",app.webRequest)
        assertEquals(1,references(db.load(id).letters.last().webRefs).size)
        val count=app.callsByDestination.size
        app.denyWeb=true
        send("Look up station timetables")
        assertTrue(db.load(id).pending!!.failure!!.contains("401"))
        assertEquals(count+1,app.callsByDestination.size)
        tap("Edit message")
        waitFor{vm.book?.pending==null}
        send("Let's talk about books.")
        assertEquals(count+2,app.callsByDestination.size)
        assertEquals("api.refuseless.com/v1/chat/completions",app.callsByDestination.last())
        assertTrue(db.checkChain()>0)
        app.switches.plain()
        assertEquals(WebAccess(),app.webAccess(id))
        assertEquals(WebAccess(),app.webAccess("different"))
    }
    @Test fun upgradeAndSwitch(){
        val vm=model
        app.switches.save(emptySet())
        db.configure("typed","0")
        val id=db.settings(null,vm.seed,"test-chat","Tally")
        db.writableDatabase.execSQL("UPDATE local SET v=? WHERE k='secret'",arrayOf(KeyVault.seal("test-chat")))
        db.begin(id,"before-switch-"+id,"Our shop is called Night Shelf.",false)
        db.finish(id,"before-switch-"+id,true,"I remember.")
        app.changed()
        waitFor{vm.book?.id==id}
        assertEquals(ModelHost.REFUSELESS,db.account()!!.route.host)
        val before=app.callsByDestination.size
        icon("Settings")
        val key="sk-proj-"+"fixture"
        ui.onNodeWithTag("key").performTextReplacement(key)
        waitFor{vm.route.host==ModelHost.OPENAI}
        assertEquals(before,app.callsByDestination.size)
        icon("Choose provider and model")
        shot("111-providers")
        app.denyModels=true
        tap("List models");tap("List now")
        waitFor{ui.onAllNodesWithText("declined model listing",substring=true).fetchSemanticsNodes().isNotEmpty()}
        assertEquals(ModelHost.REFUSELESS,db.account()!!.route.host)
        assertEquals(before+1,app.callsByDestination.size)
        app.denyModels=false
        tap("List models");tap("List now")
        waitFor{ui.onAllNodesWithText("Available models").fetchSemanticsNodes().isNotEmpty()}
        shot("112-list")
        tap("gpt-6-luna")
        tap("Use this provider")
        tap("Save changes")
        tap("Save connection")
        waitFor{vm.page==Page.CHAT && vm.latest?.routes?.active?.host==ModelHost.OPENAI && !vm.busy}
        assertEquals("gpt-6-luna",db.account()!!.route.model)
        assertEquals(2,db.accounts().entries.size)
        assertEquals(vm.seed,db.load(id).prompt)
        ui.onNodeWithTag("letter").performTextReplacement("Are you there?")
        icon("Send")
        waitFor{!vm.sending && db.load(id).letters.last().answer=="Still here."}
        assertTrue(app.lastBody.contains("Night Shelf") && app.lastBody.contains("gpt-6-luna"))
        assertFalse(app.lastBody.contains(key))
        assertEquals(before+3,app.callsByDestination.size)
        assertTrue(app.callsByDestination.takeLast(3).all{it.startsWith("api.openai.com/")})
        assertEquals(2,db.load(id).letters.size)
        ui.activityRule.scenario.recreate()
        icon("Settings")
        icon("Choose provider and model")
        tap("Refuseless")
        tap("Use this provider")
        tap("Save changes");tap("Save connection")
        waitFor{db.account()?.route?.host==ModelHost.REFUSELESS && vm.page==Page.CHAT}
        assertEquals("test-chat",db.account()?.key)
        assertTrue(db.checkChain()>0)
        assertFalse(db.readableDatabase.rawQuery("SELECT v FROM local WHERE k='secret'",null).use{it.moveToFirst();it.getString(0)}.contains(key))
        assertTrue(db.load(id).letters.none{it.answer?.contains("PRIVATE")==true})
    }
}
