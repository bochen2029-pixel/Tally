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

@RunWith(AndroidJUnit4::class)
class PhotoChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    fun waitFor(f:()->Boolean)=ui.waitUntil(26000){f()}
    fun tap(m:SemanticsMatcher){
        waitFor{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    fun shot(name:String){
        ui.waitForIdle();Thread.sleep(540)
        val bmp=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$name.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        bmp.recycle()
    }
    @After fun clean(){
        app.voiceWords=null;app.fixture=null;app.photoPrefs().edit().clear().commit()
        app.stopService(android.content.Intent(app,VoiceService::class.java))
    }
    @Test fun namedVoiceShotCompletesWithoutFind(){
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        app.switches.save(emptySet())
        db.setServiceKey("deepgram","test-voice")
        db.setServiceKey("jev","test-evaluator")
        val id=db.settings(null,vm.seed,"test-chat","Tally")
        app.photoPrefs().edit().putBoolean("find/"+id,false).commit()
        app.changed()
        waitFor{vm.book?.id==id && app.visibleChat==id}
        val n=app.imageRequests
        val roll=CameraRoll(app,id)
        val bytes=ins.context.assets.open("Z-Hey_Tallynow.wav").use{it.readBytes()}
        fun request(){
            val buf=java.nio.ByteBuffer.wrap(bytes,44,bytes.size-44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            app.fixture=ShortArray(buf.remaining()+8000).also{buf.get(it,8000,buf.remaining())}
            app.voiceWords="Hey Tally, take a picture of the steering wheel."
            ui.runOnIdle{VoiceService.start(ui.activity,VoiceService.HOT)}
            waitFor{vm.snapshot!=null}
        }
        waitFor{ui.onAllNodesWithText("Enable close-ups").fetchSemanticsNodes().isNotEmpty()}
        shot("137-quick")
        tap(hasText("Keep local"))
        request()
        waitFor{ui.onAllNodesWithText("Find & remember").fetchSemanticsNodes().isNotEmpty()}
        shot("138-remember")
        assertEquals(n,app.imageRequests)
        tap(hasText("Find & remember"))
        waitFor{ui.onAllNodesWithContentDescription("Subject close-up").fetchSemanticsNodes().isNotEmpty()}
        assertTrue(app.findAllowed(id))
        assertEquals(n+1,app.imageRequests)
        tap(hasContentDescription("Close"))
        waitFor{app.visibleChat==id && vm.snapshot==null && app.voice.value.mode.isBlank()}
        request()
        waitFor{ui.onAllNodesWithContentDescription("Subject close-up").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("Close-up").assertIsSelected()
        assertEquals(n+2,app.imageRequests)
        assertEquals(2,roll.photos().size)
        assertTrue(roll.photos().all{it.subject=="steering wheel" && it.match!=null})
        assertTrue(db.load(id).letters.isEmpty())
    }
    @Test fun handsFreeCamera(){
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        app.switches.save(emptySet())
        db.setServiceKey("deepgram","test-voice");db.setServiceKey("jev","test-evaluator")
        val id=db.settings(null,vm.seed,"test-chat","Tally")
        app.changed()
        val roll=CameraRoll(app,id)
        waitFor{vm.book?.id==id && vm.latest?.jev==true}
        val n=app.chatCalls
        val images=app.imageRequests
        val bytes=ins.context.assets.open("Z-Hey_Tallynow.wav").use{it.readBytes()}
        val buf=java.nio.ByteBuffer.wrap(bytes,44,bytes.size-44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        app.fixture=ShortArray(buf.remaining()+8000).also{buf.get(it,8000,buf.remaining())}
        app.voiceWords="Hey Tally, take a picture of the lamp."
        tap(hasContentDescription("Settings"))
        ui.onNodeWithText("Hands-free photos").performScrollTo()
        tap(hasText("Hands-free photos"))
        tap(hasContentDescription("Listen when chat opens"))
        tap(hasContentDescription("Find the subject automatically"))
        shot("81-setup")
        tap(hasText("Save photo settings"))
        waitFor{vm.snapshot!=null}
        waitFor{ui.onAllNodesWithContentDescription("Subject close-up").fetchSemanticsNodes().isNotEmpty()}
        shot("82-close")
        val saved=roll.photos().single()
        assertEquals("lamp",saved.subject)
        assertNotNull(saved.match)
        assertTrue(saved.file.length()>100)
        assertEquals(n,app.chatCalls)
        assertEquals(images+1,app.imageRequests)
        assertNull(vm.photo)
        assertTrue(db.load(id).letters.isEmpty())
        tap(hasText("Full photo"))
        shot("83-whole")
        ui.onNodeWithContentDescription("Full photo").assertIsDisplayed()
        ui.runOnIdle{vm.quietCamera=true}
        tap(hasContentDescription("Close"))
        tap(hasContentDescription("Attach photo"))
        tap(hasText("Saved photos"))
        tap(hasText("Lamp"))
        ui.onNodeWithText("Close-up").assertIsSelected()
        assertEquals(images+1,app.imageRequests)
        assertTrue(CameraRoll(app,java.util.UUID.randomUUID().toString()).photos().isEmpty())
        tap(hasContentDescription("Delete photo"))
        tap(hasText("Delete"))
        waitFor{roll.photos().isEmpty()}
    }
}
