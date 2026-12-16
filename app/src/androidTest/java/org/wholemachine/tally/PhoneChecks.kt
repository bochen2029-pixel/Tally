package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PhoneChecks {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    private fun screen(name:String) {
        ui.waitForIdle()
        Thread.sleep(800)
        val bitmap=ins.uiAutomation.takeScreenshot() ?:return
        File(app.filesDir,"$name.png").outputStream().use{ bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
    }
    private fun awaitText(text:String) {
        ui.waitUntil(20000L) { ui.onAllNodesWithText(text,substring=true).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun openApp() {
        ui.waitUntil(20000L){ui.onAllNodesWithTag("key").fetchSemanticsNodes().isNotEmpty() ||
            ui.onAllNodesWithTag("letter").fetchSemanticsNodes().isNotEmpty()}
        if(app.tape.currentId()==null) {
            screen("01-start")
            ui.onNodeWithTag("key").performTextInput("test-chat")
            ui.onNodeWithContentDescription("Choose provider and model").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            ui.onNodeWithText("Use this provider").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            ui.onNodeWithText("Edit prompt").performScrollTo().assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            awaitText("Done")
            screen("08-editor")
            ui.onNodeWithTag("fullPrompt").performTextReplacement("You are Tally. Be specific.  ")
            ui.onNodeWithText("Done").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            ui.onNodeWithText("Begin").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            ui.waitUntil(15000){ui.onAllNodesWithTag("letter").fetchSemanticsNodes().isNotEmpty()}
        } else {
            val id=app.tape.settings(null,"You are Tally. Be specific.  ","test-chat")
            app.changed()
            ui.waitUntil(20000L){ui.onAllNodesWithText("The first letter").fetchSemanticsNodes().isNotEmpty()}
        }
    }
    @Test fun wholeExchangeAndAgenda() {
        openApp()
        val db=app.tape
        val id=db.currentId()!!
        assertEquals("You are Tally. Be specific.  ",db.load(id).prompt)
        assertEquals("test-chat",db.secret())
        awaitText("The first letter")
        screen("02-empty")
        ui.onNodeWithTag("letter").performTextInput("Help me name a bookshop that only opens after dark. Nothing too cute.")
        ui.onNodeWithContentDescription("Send").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("second shift")
        val request=Json.parseToJsonElement(app.lastBody).jsonObject
        assertEquals(2,request["messages"]!!.jsonArray.size)
        assertEquals(db.load(id).prompt,request["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content)
        assertFalse(app.lastBody.contains("test-chat"))
        assertFalse(db.load(id).letters.single().answer!!.contains("PRIVATE"))
        screen("03-chat")
        ui.onNodeWithContentDescription("Library").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("New correspondence")
        screen("09-library")
        ui.onNodeWithContentDescription("Back").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertTrue(db.load(id).letters.single().offset!=null)
        ui.onNodeWithContentDescription("Letter postmark").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("The light at the moment")
        screen("07-postmark")
        ui.onNodeWithContentDescription("Close").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        app.failed=true
        ui.onNodeWithTag("letter").performTextInput("Are you sure?")
        ui.onNodeWithContentDescription("Send").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("rejected the key")
        ui.onNodeWithText("Saved on phone").assertIsDisplayed()
        screen("10-retry")
        app.failed=false
        ui.onNodeWithText("Retry").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.waitUntil(18000L) {db.load(id).letters.last().answer!=null}
        assertEquals(2,db.load(id).letters.size)
        ui.activityRule.scenario.recreate()
        awaitText("Are you sure?")
        ui.onNodeWithContentDescription("Agenda").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("Write first")
        ui.onNodeWithText("Add to agenda").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        screen("11-new")
        ui.onNodeWithTag("topic").performTextInput("Choose a name for the bookshop")
        ui.onNodeWithText("Save item").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("Choose a name for the bookshop")
        screen("04-agenda")
        ui.onNodeWithContentDescription("Mark done").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.waitUntil(12000L){db.agenda(id).any{it.state=="done"}}
        ui.onNodeWithContentDescription("Back").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.waitUntil(20000L) { ui.onAllNodes(hasContentDescription("Settings") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Settings").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("Voice & JEV")
        screen("12-settings")
        ui.onNodeWithText("Voice & JEV").performScrollTo().assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("Save voice settings")
        screen("05-voice")
        ui.onNodeWithText("Read replies aloud").performScrollTo()
        ui.onAllNodes(isToggleable()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("Conversation mode")
        ui.onNodeWithText("Experimental.",substring=true).performScrollTo()
        screen("13-live")
        ui.onNodeWithTag("Deepgram API key").performTextInput("test-voice")
        ui.onNodeWithTag("TypeSafe JEV key").performTextInput("test-evaluator")
        ui.onNodeWithText("Save voice settings").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.waitUntil(15000L){db.serviceKey("jev")!=null}
        val speech=SpeechApi(app)
        val recorded=ins.context.assets.open("Z-Hey_Tallynow.wav").use{it.readBytes()}
        val words=speech.transcribe(recorded)
        assertEquals("how is your day?",removeWake(words))
        assertTrue(speech.addressed(words))
        assertTrue(speech.worthSending("the clock","last","phrase"))
        app.approved=false
        assertFalse(speech.addressed(words))
        assertFalse(speech.worthSending("the clock","last","phrase"))
        app.approved=true
        val picture=Bitmap.createBitmap(320,320,Bitmap.Config.ARGB_8888)
        val buf=java.io.ByteArrayOutputStream()
        picture.compress(Bitmap.CompressFormat.JPEG,90,buf)
        val data=android.util.Base64.encodeToString(buf.toByteArray(),android.util.Base64.NO_WRAP)
        assertEquals("A photo made it through.",Transport(app.client).receive(frame("sys",emptyList(),"",jpeg=data),requireNotNull(db.account())){})
        assertNotNull(speech.locate("a".repeat(64),buf.toByteArray(),"clock"))
        app.approved=false
        assertNull(speech.locate("a".repeat(64),buf.toByteArray(),"clock"))
        app.approved=true
        var total=0
        Aura(app).stream("This is an audio fixture."){_,n->total+=n}
        assertEquals(12000,total)
        val early=LiveSpeaker(app,"test-voice")
        early.write("Here is the first sentence.")
        ui.waitUntil(8000){app.phrases.contains("Here is the first sentence.")}
        ui.waitUntil(8000){early.started}
        early.write(" Here is the rest.")
        early.end()
        assertTrue(early.waitForAudio())
        assertEquals(listOf("Here is the first sentence.","Here is the rest."),app.phrases.toList())
        checkSpokenTurn(db,id)
        app.interruption=true
        val mid=LiveSpeaker(app,"test-voice")
        mid.write("An answer that is still being spoken.")
        ui.waitUntil(8000){mid.started}
        val capture=Overlap(app,"test-voice",mid,.9){}
        capture.answering("An answer that is still being spoken.")
        capture.start()
        ui.waitUntil(8000){capture.cut}
        assertEquals("Wait, I meant the other one.",capture.finish())
        app.interruption=false
        val seen=app.phrases.size
        mid.write("This should be inaudible.")
        mid.end()
        mid.waitForAudio()
        assertEquals(seen,app.phrases.size)
        app.shortPhrase=true
        val oldJudgments=app.jevCount
        val more=LiveSpeaker(app,"test-voice")
        val pending=Overlap(app,"test-voice",more,1.5){}
        pending.answering("A completely different topic.")
        pending.start()
        ui.waitUntil(5000L){pending.cut}
        pending.cancel()
        more.cancel()
        assertEquals(oldJudgments+1,app.jevCount)
        app.shortPhrase=false
        Wakes.install(app)
        db.setAwake(id,true)
        Wakes.consider(app,id,db.latest(id),System.currentTimeMillis())
        ui.waitUntil(30000L){db.agenda(id).any { it.origin=="model" }}
        val revisit=db.agenda(id).first{it.origin=="model"}
        assertTrue(db.closePlan(revisit,"cancelled"))
        Wakes.cancel(app,revisit.id)
        val manual=Plan.manual(id,"Circle back to our discussion",System.currentTimeMillis()+1700,"wake")
        db.add(manual)
        Wakes.schedule(app,manual)
        ui.waitUntil(50000L){db.agenda(id).any{it.id==manual.id && it.state=="written"}}
        assertEquals("Did he come back?",db.load(id).letters.single{it.outgoing}.answer)
        awaitText("Did he come back?")
        ui.onNodeWithText("Did he come back?").assertIsDisplayed()
        assertEquals(1,db.load(id).letters.count{it.outgoing})
        val alert=Plan.manual(id,"Offline notification",System.currentTimeMillis()+1000,"alert")
        db.add(alert)
        Wakes.schedule(app,alert)
        ui.waitUntil(40000L){db.agenda(id).any{it.id==alert.id && it.state=="due"}}
        assertTrue(db.checkChain()>=12)
        assertThrows(Exception::class.java){db.writableDatabase.execSQL("DELETE FROM tape WHERE seq=1")}
        db.setAwake(id,false)
        val another=db.settings(null,"An unfamiliar voice",null)
        assertTrue(db.load(another).letters.isEmpty())
        assertEquals("test-chat",db.secret())
        db.switch(id)
        assertEquals(4,db.load(id).letters.size)
        db.settings(id,"Revision",null)
        assertEquals(2,db.load(id).versions.size)
        assertTrue(db.checkChain()>=14)
        app.changed()
        ui.waitForIdle()
        ui.waitUntil(20000L) { ui.onAllNodes(hasContentDescription("Settings") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Settings").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.onNodeWithText("Circuit breakers").performScrollTo().assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        screen("14-switch")
        ui.onNodeWithText("Text only").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.waitUntil(10000L){app.switches.plain}
        screen("06-switches")
        ui.onNodeWithContentDescription("Back").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.onNodeWithContentDescription("Attach photo").assertDoesNotExist()
        ui.onNodeWithContentDescription("Hands-free").assertDoesNotExist()
        ui.onNodeWithContentDescription("Agenda").assertDoesNotExist()
        ui.onNodeWithContentDescription("Meetings").assertDoesNotExist()
        ui.onNodeWithTag("letter").performTextInput("Do you still have our correspondence?")
        ui.onNodeWithContentDescription("Send").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.waitUntil(15000L) {db.load(id).letters.count { it.answer!=null }==5}
        assertTrue(app.lastBody.contains("second shift"))
        assertEquals("Revision",db.load(id).prompt)
        assertEquals("test-chat",db.secret())
        app.switches.save(emptySet())
    }
    private fun checkSpokenTurn(db:Tape,id:String) {
        val bytes=ins.context.assets.open("Z-Hey_Tallynow.wav").use{it.readBytes()}
        val buffer=java.nio.ByteBuffer.wrap(bytes,44,bytes.size-44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val data=ShortArray(buffer.remaining()+8000)
        buffer.get(data,8000,buffer.remaining())
        app.fixture=data
        val tts=app.speechCount
        val asr=app.listens
        val jev=app.jevCount
        db.configure("speak","1")
        ui.runOnIdle{ VoiceService.start(ui.activity,VoiceService.HOT) }
        ui.waitUntil(40000L){app.speechCount>tts && app.recording}
        ui.runOnIdle{ VoiceService.start(ui.activity,VoiceService.STOP) }
        ui.waitUntil(6000){app.voice.value.mode.isEmpty()}
        assertFalse(app.overlapped)
        assertTrue(app.partialDelivered)
        assertEquals(2,app.spokenSockets)
        assertEquals(asr+1,app.listens)
        assertEquals(jev+1,app.jevCount)
        assertEquals("how is your day?",db.load(id).letters.last().user)
    }
}
