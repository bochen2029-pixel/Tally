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
class SpokenMeetingChecks{
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    val s get()=app.meeting.value
    private fun waitFor(f:()->Boolean)=ui.waitUntil(24000L){f()}
    private fun hit(match:SemanticsMatcher){
        val find=match and isEnabled()
        waitFor{ui.onAllNodes(find).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(find).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun tap(text:String)=hit(hasText(text))
    private fun icon(text:String)=hit(hasContentDescription(text))
    private fun shot(name:String){
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle();Thread.sleep(660)
        val bmp=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$name.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        bmp.recycle()
    }
    fun open():String{
        app.switches.save(emptySet())
        app.tape.setServiceKey("deepgram","test-voice")
        app.tape.setServiceKey("jev","test-evaluator")
        app.room.clear()
        val model=vm
        val id=app.tape.settings(null,"Private conversation details stay here.","test-chat","Tally")
        app.changed()
        waitFor{model.page==Page.CHAT && model.book?.id==id && model.latest?.jev==true && app.visibleChat==id}
        return id
    }
    @After fun reset(){
        if(s.active)MeetingService.send(app,MeetingService.END)
        waitFor{!s.active}
        app.stopService(android.content.Intent(app,VoiceService::class.java))
        app.meetingPrefs().edit().clear().commit()
        app.meetingTest=false;app.joiningTest=false
        app.proposalDelay=0;app.allowFloor=true;app.voiceDelay=0
        app.room.clear();app.voiceWords=null;app.fixture=null
    }
    @Test fun ownerInvitationToRoomAndBack(){
        val id=open()
        val model=vm
        val voiceCount=app.speechCount
        val inv=app.invitationCount
        val bytes=ins.context.assets.open("Z-Hey_Tallynow.wav").use{it.readBytes()}
        val buf=java.nio.ByteBuffer.wrap(bytes,44,bytes.size-44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        app.fixture=ShortArray(buf.remaining()+8000).also{buf.get(it,8000,buf.remaining())}
        app.voiceWords="Hey Tally, I’m about to go into a meeting. Focus on the order of operations of this project and chime in whenever you want."
        icon("Settings")
        ui.onNodeWithText("Meeting preferences").performScrollTo()
        tap("Meeting preferences")
        icon("Hear invitations in chat")
        shot("101-choices")
        tap("Save meeting preferences")
        waitFor{model.page==Page.MEET}
        assertEquals(inv+1,app.invitationCount)
        assertTrue(app.tape.load(id).letters.isEmpty())
        assertFalse(s.active)
        assertFalse(app.recording)
        ui.onNodeWithText("Whisper").assertIsSelected()
        ui.onNodeWithTag("focus").assertTextContains("Project order of operations")
        Thread.sleep(2200)
        shot("102-preview")
        tap("Join")
        tap("Review and start")
        ui.onNodeWithTag("room-consent").assertIsOff()
        ui.onNodeWithText("Start recording").assertIsNotEnabled()
        shot("103-permission")
        hit(hasTestTag("room-consent"))
        hit(hasTestTag("consent"))
        app.meetingTest=true;app.joiningTest=true
        tap("Start recording")
        waitFor{s.active && s.ms>350 && app.visibleMeeting==s.session?.id}
        assertTrue(s.session!!.brief.plan.maySpeak)
        app.room.add("Could you confirm the schedule before inspection?")
        waitFor{s.speaking}
        assertTrue(app.roomBody.contains("schedule"))
        assertFalse(app.roomBody.contains("Private conversation"))
        assertFalse(app.roomBody.contains("I’m about to"))
        assertEquals(voiceCount+1,app.speechCount)
        shot("104-join")
        app.room.add("Actually, the inspector already called.")
        waitFor{!s.speaking && s.cue==null}
        assertEquals(1,s.lines.count{it.kind=="speak"})
        tap("Mute")
        waitFor{s.muted}
        tap("Change brief")
        waitFor{s.changing}
        tap("Dictate a change")
        Thread.sleep(300)
        app.room.add("Actually, only watch the deadline. Keep this between us.")
        waitFor{s.direction.contains("deadline")}
        tap("Finish listening")
        tap("Interpret brief")
        waitFor{ui.onAllNodesWithText("Deadline").fetchSemanticsNodes().isNotEmpty()}
        shot("105-edit")
        tap("Apply change")
        waitFor{!s.changing && s.session?.brief?.focus=="Deadline"}
        assertTrue(s.muted)
        assertEquals(FocusPolicy.STRICT,s.session?.brief?.plan?.scope)
        assertTrue(s.lines.none{it.text.contains("Keep this between us")})
        assertTrue(s.active)
        tap("Stop")
        waitFor{!s.active}
        assertEquals("Deadline",app.meetings.inventory(id).first().brief.focus)
        assertEquals(voiceCount+1,app.speechCount)
    }
    @Test fun aStaleOrUnapprovedResponseNeverReachesTheSpeaker(){
        val id=open()
        val model=vm
        val before=app.speechCount
        val j=app.floorChecks
        val calls=app.roomAttempts
        app.meetingTest=true;app.joiningTest=true
        val brief=Brief("Working session","Private Name","Project order","Private ceiling",MeetingMode.CUES,true,
            plan=MeetingPlan(Participation.JOIN,roomConsent=true))
        ui.runOnIdle{model.page=Page.MEET;MeetingService.launch(app,brief)}
        waitFor{s.active && s.ms>400 && app.visibleMeeting==s.session?.id}
        app.allowFloor=false
        app.room.add("Could you check the order of work?")
        waitFor{app.floorChecks==j+1 && !s.evaluating}
        assertEquals(before,app.speechCount)
        assertFalse(app.roomBody.contains("Private ceiling"))
        assertFalse(app.roomBody.contains("Private Name"))
        app.allowFloor=true
        Thread.sleep(1600)
        app.proposalDelay=1750
        app.room.add("Could you tell us who can inspect it?")
        waitFor{app.roomAttempts==calls+2}
        app.room.add("Richard already confirmed he can do it.")
        Thread.sleep(2000)
        assertEquals(before,app.speechCount)
        assertFalse(s.speaking)
        app.proposalDelay=0
        app.voiceDelay=1450
        app.room.add("Could you review the installation plan?")
        waitFor{app.speechCount==before+1}
        app.room.add("We have that covered.")
        Thread.sleep(1700)
        assertFalse(s.speaking)
        assertTrue(s.lines.none{it.kind=="speak"})
        assertTrue(app.tape.load(id).letters.isEmpty())
        tap("Stop")
        waitFor{!s.active}
    }
}
