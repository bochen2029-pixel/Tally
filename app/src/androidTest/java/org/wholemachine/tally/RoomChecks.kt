package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.provider.AlarmClock
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class RoomChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private fun shot(name:String) {
        ui.waitForIdle();Thread.sleep(620)
        val img=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$name.png").outputStream().use {img.compress(Bitmap.CompressFormat.PNG,100,it)}
        img.recycle()
    }
    private fun waitFor(f:()->Boolean) =ui.waitUntil(25000L){f()}
    private fun text(s:String){waitFor{ui.onAllNodesWithText(s,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    private fun click(s:String){
        waitFor{ui.onAllNodes(hasText(s) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText(s).performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun button(s:String){
        waitFor{ui.onAllNodes(hasContentDescription(s) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription(s).performSemanticsAction(SemanticsActions.OnClick)
    }
    @After fun shutdown(){
        if(app.meeting.value.active)MeetingService.send(app,MeetingService.END)
        app.meetingTest=false
        app.meetingDrop=false
        app.proposalDelay=0
    }
    @Test fun listenAndRecover(){
        val id=app.tape.settings(null,"Meetings should not enter this conversation.","test-chat")
        app.tape.setServiceKey("deepgram","test-voice")
        app.tape.setServiceKey("jev","test-evaluator")
        app.switches.save(emptySet())
        app.meetingTest=true
        app.changed()
        waitFor{ui.onAllNodesWithContentDescription("Meetings").fetchSemanticsNodes().isNotEmpty()}
        val before=app.speechCount
        button("Meetings")
        text("Prompter")
        click("Prompter")
        ui.onNodeWithTag("focus").performScrollTo().performTextInput("What is the offer?\nWhen do they need an answer?\nWho makes the decision?")
        ui.runOnIdle { androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime()) }
        Thread.sleep(500)
        if(ui.onAllNodesWithText("Prompter").fetchSemanticsNodes().isEmpty()){
            button("Meetings")
            click("Prompter")
            ui.onNodeWithTag("focus").performTextInput("What is the offer?\nWhen do they need an answer?\nWho makes the decision?")
        }
        ui.onNodeWithText("Prompter").performScrollTo()
        shot("15-brief")
        click("Review and start")
        text("Start recording")
        ui.onNodeWithText("Start recording").assertIsNotEnabled()
        ui.onNodeWithTag("consent").performSemanticsAction(SemanticsActions.OnClick)
        shot("16-consent")
        click("Start recording")
        waitFor{app.meeting.value.active && app.recording && app.meeting.value.ms>500}
        val session=app.meeting.value.session!!
        assertEquals(MeetingMode.CUES,session.brief.mode)
        app.room.add("I’ll need to discuss the offer with Richard. Susan signs everything.")
        waitFor{app.meeting.value.cue!=null}
        val cue=app.meeting.value.cue!!
        assertTrue(cue.text.contains("Susan"))
        assertEquals(1,app.meeting.value.votes)
        assertTrue(cue.source>0)
        assertEquals(before,app.speechCount)
        text("Does Susan")
        waitFor{app.meeting.value.ms>=1300}
        shot("17-live")
        button("Review priorities")
        text("Your brief")
        click("Close")
        click("Mark")
        waitFor{app.meeting.value.marked==1}
        click("Pause")
        waitFor{app.meeting.value.paused && !app.recording}
        // The UI samples the writer every 240 ms. The pause marker is posted
        // after the encoder has published its exact last sample position.
        waitFor{app.meeting.value.lines.any{it.kind=="pause"}}
        val cursor=app.meeting.value.ms
        Thread.sleep(550)
        assertFalse(app.recording)
        assertEquals(cursor,app.meeting.value.ms)
        click("Resume")
        waitFor{app.recording && app.meeting.value.ms>cursor+400}
        app.proposalDelay=1700
        app.room.add("Could you confirm Friday?")
        waitFor{app.meeting.value.evaluating}
        app.room.add("Actually, scratch that. The date is still up in the air.")
        Thread.sleep(2100)
        assertNull(app.meeting.value.cue)
        app.proposalDelay=0
        app.meetingDrop=true
        waitFor{app.meeting.value.issue!=null}
        val atGap=app.meeting.value.ms
        waitFor{app.meeting.value.ms>atGap+600}
        button("Circuit breakers")
        text("Recording now")
        fun toggle(name:String) {
            ui.onNodeWithContentDescription(name).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        }
        toggle("Moving mark")
        assertTrue(app.meeting.value.active && app.recording)
        toggle("JEV · meetings")
        waitFor{Module.WATCH in app.meeting.value.disabled}
        assertTrue(app.inMeeting(Module.PROMPTER))
        toggle("Silent suggestions")
        waitFor{Module.PROMPTER in app.meeting.value.disabled}
        assertTrue(app.inMeeting(Module.INPUT))
        toggle("Deepgram input")
        waitFor{Module.INPUT in app.meeting.value.disabled}
        click("Allow all modules")
        assertTrue(app.allows(Module.INPUT) && !app.inMeeting(Module.INPUT))
        button("Back")
        text("LOCAL MP3")
        ui.onNodeWithText("Suggest now").assertDoesNotExist()
        shot("22-local")
        val after=app.meeting.value.ms
        waitFor{app.meeting.value.ms>after+500}
        assertTrue(app.recording)
        click("Stop")
        waitFor{!app.meeting.value.active}
        text("Save MP3")
        assertEquals(before,app.speechCount)
        val s=app.meetings.inventory(id).single()
        val moments=app.meetings.journal(s.id)
        assertEquals("saved",s.status)
        assertTrue(moments.any{it.kind=="mark"} && moments.any{it.kind=="gap"})
        assertTrue(moments.count{it.kind in cueKinds}==1)
        assertTrue(app.tape.load(id).letters.isEmpty())
        val rec=MediaMetadataRetriever()
        rec.setDataSource(app.meetings.file(s.id).path)
        val duration=rec.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        rec.release()
        assertTrue("Audio duration $duration vs saved "+s.duration,kotlin.math.abs(duration-s.duration)<450)
        click("Cues")
        shot("18-review")
        button("Play recording")
        button("Pause audio")
        click("Review")
        click("Check my brief")
        click("Review now")
        text("Susan signs.")
        waitFor{app.meetings.journal(s.id).count{it.kind in outcomes}==3}
        shot("19-results")
        click("Cues")
        click("Use in letter")
        text("From my meeting")
        assertTrue(app.tape.load(id).letters.isEmpty())
        button("Meetings")
        click("MP3")
        val calls=app.listens
        click("Review and start")
        ui.onNodeWithTag("consent").performSemanticsAction(SemanticsActions.OnClick)
        click("Start recording")
        waitFor{app.meeting.value.active && app.meeting.value.ms>500}
        val interrupted=app.meeting.value.session!!.id
        MeetingService.send(app,MeetingService.END)
        waitFor{!app.meeting.value.active}
        assertTrue(app.meetings.file(interrupted).length()>200)
        assertEquals(calls,app.listens)
        app.meetings.remove(interrupted)
        assertFalse(app.meetings.file(interrupted).exists())
        assertEquals(1,app.meetings.inventory(id).size)
        // Turn off live input on a healthy stream as well as a dropped one.
        app.meetingDrop=false
        app.room.clear()
        MeetingService.launch(app,Brief("Booth","","","",MeetingMode.CAPTIONS,false))
        waitFor{app.meeting.value.ms>400 && app.recording && app.listens>calls}
        app.room.add("First sentence.")
        waitFor{app.meeting.value.lines.any{it.text.contains("First sentence")}}
        button("Circuit breakers")
        toggle("Deepgram input")
        waitFor{Module.INPUT in app.meeting.value.disabled && app.meeting.value.lines.any{it.kind=="gap"}}
        val stamp=app.meeting.value.ms
        app.room.add("Should stay on device")
        toggle("Deepgram input")
        waitFor{app.meeting.value.ms>stamp+800}
        assertTrue(app.meeting.value.lines.none{it.text.contains("Should stay")})
        assertTrue(app.recording)
        toggle("Meetings")
        waitFor{!app.meeting.value.active && !app.recording}
        assertEquals("saved",app.meetings.inventory(id).first().status)
        app.switches.save(emptySet())
        val intent=timerIntent(300)
        assertEquals(AlarmClock.ACTION_SET_TIMER,intent.action)
        assertEquals(300,intent.getIntExtra(AlarmClock.EXTRA_LENGTH,-1))
        assertTrue(intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI,false))
    }
}
