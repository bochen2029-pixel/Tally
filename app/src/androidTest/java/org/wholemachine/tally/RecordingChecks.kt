package org.wholemachine.tally

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordingChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val vault=app.meetings
    private fun waitFor(f:()->Boolean)=ui.waitUntil(18000){f()}
    private fun tap(m:SemanticsMatcher){
        waitFor{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    fun shot(name:String){
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle();Thread.sleep(640)
        val bmp=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$name.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        bmp.recycle()
    }
    @After fun clean(){
        app.voiceWords=null;app.fixture=null
        app.photoPrefs().edit().clear().commit()
        app.archivePrefs().edit().clear().commit()
        app.stopService(android.content.Intent(app,VoiceService::class.java))
    }
    @Test fun largerArchive(){
        val id=UUID.randomUUID().toString()
        val test=vault.start(id,Brief("Years of notes","","","",MeetingMode.CAPTIONS,false))
        val conn=vault.writableDatabase
        conn.beginTransaction()
        try{
            repeat(12000){i->
                val text=if(i==6300)"Blue heron on the library roof" else "A weather note from the library near station $i"
                vault.append(test.id,1000L*i,"line",text)
            }
            conn.setTransactionSuccessful()
        }finally{conn.endTransaction()}
        vault.tick(test.id,12000000,"saved")
        val query=archiveQuery("blue heron library")
        val start=android.os.SystemClock.elapsedRealtime()
        repeat(2){
            val hits=app.recordings.search(id,query)
            assertEquals(6300000L,hits.first().ms)
            assertEquals(40,hits.size)
        }
        android.util.Log.i("TallyIndex","Two ranked queries, 12000 lines: "+(android.os.SystemClock.elapsedRealtime()-start)+" ms")
        vault.remove(test.id)
        assertTrue(app.recordings.search(id,query).isEmpty())
    }
    @Test fun indexAndReplay(){
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        app.switches.save(emptySet());db.configure("typed","0")
        db.setServiceKey("deepgram","test-voice")
        db.configure("speak","0")
        val book=db.settings(null,vm.seed,"test-chat","Tally")
        app.changed()
        waitFor{vm.book?.id==book}
        fun session(id:String,title:String)=vault.start(id,Brief(title,"","","",MeetingMode.CAPTIONS,false))
        val real=session(book,"Bookshop lease")
        val original="Susan signs the offer. Richard approves the lease."
        val sample=vault.append(real.id,3200,"line",original)
        vault.append(real.id,6000,"line","We need an answer on Friday.")
        vault.append(real.id,6100,"ask","FALSE SUGGESTION lease offer Richard.")
        RecordingFile(vault.file(real.id),48).use{out->repeat(10){out.write(ShortArray(RATE),RATE)}}
        vault.tick(real.id,10000,"saved")
        val other=session(UUID.randomUUID().toString(),"Private")
        vault.append(other.id,10,"line","Private lease offer. Never include.")
        vault.tick(other.id,10000,"saved")
        val index=app.recordings
        val query=archiveQuery("offer lease")
        val first=index.search(book,query).single()
        assertEquals(sample.seq,first.seq)
        assertEquals(3200L,first.ms)
        assertTrue(index.search(book,archiveQuery("yesterday")).isEmpty())
        val new=session(book,"Moving boxes")
        vault.append(new.id,1500,"line","A different lease was discussed.")
        vault.tick(new.id,5000,"saved")
        assertEquals(2,index.search(book,query).size)
        assertEquals(real.id,index.search(book,query).first().session)
        val ask="Do you remember who approves the lease offer?"
        val f=frame(vm.seed,emptyList(),ask)
        assertEquals(f,app.recordingContext(book,f))
        val calls=app.chatCalls
        tap(hasContentDescription("Settings"))
        ui.onNodeWithText("Search recordings").performScrollTo()
        tap(hasText("Search recordings"))
        tap(hasContentDescription("Recall recordings when I ask"))
        tap(hasText("Allow excerpts"))
        shot("91-archive")
        val ctx=app.recordingContext(book,f)
        assertTrue(ctx.archiveNote.contains(original))
        assertTrue(ctx.archiveNote.contains("Friday"))
        assertFalse(ctx.archiveNote.contains("Private"))
        assertFalse(ctx.archiveNote.contains("FALSE SUGGESTION"))
        assertTrue(ctx.body().contains("00:03"))
        assertTrue(app.recordingContext(book,f.copy(fresh="How are you?")).archiveNote.isBlank())
        assertTrue(app.recordingContext(book,f.copy(fresh="Do you remember the lease? Don't search my recordings.")).archiveNote.isBlank())
        assertTrue(app.recordingContext(book,f.copy(fresh="I remember the lease.")).archiveNote.isBlank())
        tap(hasContentDescription("Related questions too"))
        tap(hasText("Allow excerpts"))
        assertTrue(app.recordingContext(book,f.copy(fresh="Who approves the lease offer?")).archiveNote.contains(original))
        tap(hasContentDescription("Answer from open chat"))
        ui.onNodeWithContentDescription("Transcript search").performTextInput("lease offer")
        waitFor{ui.onAllNodesWithText(original).fetchSemanticsNodes().isNotEmpty()}
        shot("92-hits")
        tap(hasText("Play at 00:03"))
        Thread.sleep(1300)
        ui.onNodeWithText("Stop clip").assertExists()
        tap(hasText("Stop clip"))
        assertEquals(calls,app.chatCalls)
        ui.runOnIdle { vm.archiveRefs=null;vm.page=Page.CHAT }
        ui.onNodeWithTag("letter").performTextInput(ask)
        tap(hasContentDescription("Send"))
        waitFor{vm.book?.letters?.lastOrNull()?.answer!=null && !vm.sending}
        val saved=db.load(book).letters.single()
        assertTrue(app.lastBody.contains(original))
        assertEquals(ask,saved.user)
        assertEquals(vm.seed,db.load(book).prompt)
        assertEquals(2,index.sources(book,saved.recordingRefs).size)
        shot("93-reply")
        tap(hasText("Recording sources",substring=true))
        waitFor{ui.onAllNodesWithText(original).fetchSemanticsNodes().isNotEmpty()}
        shot("94-links")
        val bytes=ins.context.assets.open("Z-Hey_Tallynow.wav").use{it.readBytes()}
        val buf=java.nio.ByteBuffer.wrap(bytes,44,bytes.size-44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        app.fixture=ShortArray(buf.remaining()+8000).also{buf.get(it,8000,buf.remaining())}
        app.voiceWords="Hey Tally, do you remember Richard and the offer?"
        app.photoPrefs().edit().putBoolean("listen/"+book,true).commit()
        ui.runOnIdle{vm.archiveRefs=null}
        waitFor{db.load(book).letters.count{it.answer!=null}==2}
        assertTrue(app.lastBody.contains(original))
        assertTrue(db.load(book).letters.last().recordingRefs.contains(real.id))
        ui.runOnIdle{vm.quietCamera=true;vm.stopPhotoListening()}
        vault.remove(real.id)
        assertEquals(1,index.sources(book,saved.recordingRefs).size)
        assertTrue(index.search(book,archiveQuery("Richard")).isEmpty())
        vault.remove(new.id);vault.remove(other.id)
        assertTrue(index.search(book,query).isEmpty())
        assertTrue(db.checkChain()>0)
    }
}
