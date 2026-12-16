package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ProfileChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private fun waitFor(f:()->Boolean)=ui.waitUntil(20000){f()}
    private fun found(t:String){waitFor{ui.onAllNodesWithText(t,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    private fun tap(t:String){
        waitFor{ui.onAllNodes(hasText(t) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(hasText(t) and isEnabled()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun button(t:String){
        waitFor{ui.onAllNodes(hasContentDescription(t) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription(t).performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun shot(name:String){
        ui.waitForIdle();Thread.sleep(650)
        val bitmap=ins.uiAutomation.takeScreenshot() ?: return
        File(app.filesDir,"$name.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }
    @Test fun inspectChooseReturnAndIsolate() {
        val prompt=app.assets.open("tally.txt").bufferedReader().use{it.readText().trimEnd()}
        app.switches.save(emptySet())
        db.configure("typed","0")
        val id=db.settings(null,prompt,"test-chat","Tally")
        fun turn(q:String,a:String):String{
            val t=UUID.randomUUID().toString()
            db.begin(id,t,q,false)
            db.finish(id,t,true,a)
            return t
        }
        val topic=turn("I still wonder if the lantern garden should have a winter.","Let's revisit the lantern garden when the first frost arrives.")
        val favorite=turn("My favorite coffee blend is Early Dock.","I prefer dark roast. We may need two pots.")
        turn("Where would you put the railway bookshop?","I like the old waiting room. Everybody there has time.")
        turn("What should the nurse read?","Something short enough to finish on the way home.")
        turn("I want a sign for the front door.","Open until the last train.")
        turn("What about a bell?","A small brass one, just above the door.")
        app.changed()
        waitFor{ui.onAllNodesWithContentDescription("Library").fetchSemanticsNodes().isNotEmpty()}
        button("Library")
        tap("Memory")
        found("Long memory is off")
        button("Recall earlier letters")
        tap("Enable recall")
        found("Long memory is on")
        tap("Last 4")
        waitFor{db.load(id).memory.recent==4}
        shot("31-memory")
        tap("Tastes")
        found("My favorite coffee")
        shot("32-tastes")
        tap("Open")
        found("lantern garden")
        ui.onNodeWithTag("memory-"+topic).performSemanticsAction(SemanticsActions.OnClick)
        found("Original exchange")
        shot("33-original")
        button("Back")
        button("Back")
        found("New correspondence")
        button("Back")
        val message="How should the lantern garden handle winter?"
        ui.onNodeWithTag("letter").performTextInput(message)
        button("Settings")
        tap("View context")
        found("unfinished thought matched")
        button("Back")
        button("Back")
        button("Send")
        waitFor{db.load(id).memory.receipts.isNotEmpty()}
        val b=db.load(id)
        val reply=b.letters.last()
        assertEquals(listOf(topic),b.memory.receipts[reply.id]!!.map{it.source})
        val raw=Json.parseToJsonElement(app.lastBody).jsonObject.getValue("messages").jsonArray
        val expected=listOf(prompt)+listOf(b.letters[0],b.letters[2],b.letters[3],b.letters[4],b.letters[5]).flatMap{listOf(it.user,it.answer!!)}+message
        assertEquals(expected,raw.map{it.jsonObject.getValue("content").jsonPrimitive.content})
        assertEquals(1,raw.count{it.jsonObject.getValue("role").jsonPrimitive.content=="system"})
        found("Recalled 1")
        shot("34-recalled")
        tap("Recalled 1")
        found("What came back")
        found("unfinished thought matched")
        shot("35-receipt")
        button("Back")
        db.setAwake(id,true)
        app.changed()
        val linked=Plan.manual(id,"Return to the lantern garden",System.currentTimeMillis()+7200000,"wake").copy(source=topic)
        assertTrue(db.add(linked))
        assertFalse(db.add(linked.copy(id="second")))
        db.mark(id,topic,Marking.CLOSED)
        assertEquals("cancelled",db.agenda(id).first{it.id==linked.id}.state)
        db.setAwake(id,false)
        db.mark(id,favorite,Marking.EXCLUDE)
        assertFalse(db.load(id).visibleHistory().any { it.id==favorite })
        assertTrue(db.load(id).letters.any { it.id==favorite })
        val other=db.settings(null,"A distinct character.","test-chat","June")
        assertTrue(db.load(other).letters.isEmpty())
        assertEquals(MemoryProfile(),db.load(other).memory)
        assertEquals("June",db.library().first { it.id==other }.name)
        assertThrows(Exception::class.java){db.mark(other,topic,Marking.KEEP)}
        db.switch(id)
        assertEquals("Tally",db.load(id).name)
        assertTrue(db.load(id).memory.enabled)
        assertEquals(4,db.load(id).memory.recent)
        assertEquals(Marking.EXCLUDE,db.load(id).memory.marks[favorite])
        assertEquals(Marking.CLOSED,db.load(id).memory.marks[topic])
        assertEquals(prompt,db.load(id).prompt)
        assertTrue(db.checkChain()>12)
        app.changed()
    }
}
