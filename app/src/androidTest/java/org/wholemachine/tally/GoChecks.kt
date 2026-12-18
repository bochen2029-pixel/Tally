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
class GoChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    fun visible(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    fun tap(s:String)=click(hasText(s))
    fun icon(s:String)=click(hasContentDescription(s))
    fun shot(s:String){
        ui.waitForIdle();Thread.sleep(660)
        val bmp=ins.uiAutomation.takeScreenshot()?:return
        File(app.filesDir,"$s.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        bmp.recycle()
    }
    fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    @After fun reset(){
        app.stopService(android.content.Intent(app,VoiceService::class.java))
        app.voiceWords=null;app.fixture=null
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }
    @Test fun playWaitDeliverAndCount(){
        val model=vm
        val id=prepare(model)
        val before=app.callsByDestination.size
        val calls=app.goCalls
        app.goAnswer="""{"move":"C7","minutes":0,"note":"You took the center. I’ll take a corner."}"""
        db.replySettings(id,ReplySettings(timing=MessageTiming.MANUAL))
        app.changed()
        await{model.timing==MessageTiming.MANUAL}
        ui.onNodeWithTag("letter").performTextReplacement("lets play Go")
        icon("Send")
        visible("New game")
        // The phrase opens the board and still reaches Tally as a letter, even with parts grouped by hand.
        await{db.load(id).letters.singleOrNull()?.answer!=null}
        assertTrue(app.callsByDestination.size>before)
        assertEquals("lets play Go",db.load(id).letters.single().user)
        tap("9 × 9")
        shot("141-start")
        tap("Start as Black")
        visible("Tap an intersection")
        ui.onNodeWithTag("goban").performTouchInput{click(center)}
        visible("Play E5")
        ui.onNodeWithTag("move-note").performTextReplacement("I’ll start in the middle.")
        tap("Play E5")
        visible("You took the center")
        val turn=app.go.games(id).single()
        assertEquals(GoPhase.YOURS,turn.phase)
        assertEquals(2,turn.moves.size)
        assertEquals(calls+1,app.goCalls)
        assertTrue(app.goRequest.contains("I’ll start in the middle."))
        assertTrue(app.goRequest.contains("Legal choices"))
        assertTrue(app.goRequest.contains(model.seed.take(20)))
        assertTrue(app.goRequest.contains("Your latest letters with the writer") && app.goRequest.contains("lets play Go"))
        assertEquals(1,db.load(id).letters.size)
        shot("142-board")
        icon("Back")
        ui.onNodeWithTag("letter").performTextReplacement("Let's play Go!")
        icon("Send")
        visible("You took the center")
        app.goAnswer="""{"move":"F7","minutes":4000,"note":"Another corner?"}"""
        ui.onNodeWithTag("goban").performTouchInput{click(androidx.compose.ui.geometry.Offset(center.x+width/10f,center.y))}
        tap("Play F5")
        await{app.go.get(turn.id)?.phase==GoPhase.SEALED}
        val waiting=app.go.get(turn.id)!!
        assertTrue(waiting.due<=waiting.deadline)
        assertEquals(3,waiting.moves.size)
        assertFalse(GoSgf.export(waiting).contains("Another corner"))
        ui.onNodeWithText("Another corner?").assertDoesNotExist()
        shot("143-wait")
        app.go.wake(turn.id,turn.rev+1,true,Transport(app.client))
        assertEquals(calls+2,app.goCalls)
        assertEquals(waiting,app.go.refresh(waiting,waiting.due-1))
        assertEquals(GoPhase.YOURS,app.go.refresh(waiting,waiting.due).phase)
        assertNull(app.go.save(waiting,waiting.takeBack()))
        visible("Another corner?")
        icon("Review moves")
        icon("Previous move")
        visible("Move 3")
        shot("144-review")
        tap("Back to game")
        app.goAnswer="""{"move":"pass","minutes":0,"note":"Shall we count?"}"""
        tap("Pass");tap("Pass")
        visible("Accept count")
        shot("145-score")
        tap("Accept count")
        await{app.go.get(turn.id)?.phase==GoPhase.FINISHED}
        assertEquals(6,app.go.get(turn.id)!!.moves.size)
        assertEquals(0,app.go.games("other").size)
        assertTrue(db.checkChain()>0)
    }
    @Test fun voiceOpensAndWhiteCanWait(){
        val model=vm
        val id=prepare(model)
        db.setServiceKey("deepgram","test-voice")
        app.goAnswer="""{"move":"D4","minutes":45,"note":"An opening."}"""
        val n=app.goCalls
        app.voiceWords="Hey Tally, let's play Go."
        val bytes=ins.context.assets.open("Z-Hey_Tallynow.wav").use{it.readBytes()}
        val buf=java.nio.ByteBuffer.wrap(bytes,44,bytes.size-44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        app.fixture=ShortArray(buf.remaining()+8000).also{buf.get(it,8000,buf.remaining())}
        ui.runOnIdle{VoiceService.start(ui.activity,VoiceService.HOT)}
        visible("New game")
        assertEquals(n,app.goCalls)
        tap("White")
        tap("Let Tally open")
        await{app.go.games(id).firstOrNull()?.phase==GoPhase.SEALED}
        val g=app.go.games(id).single()
        assertEquals(19,g.n)
        assertEquals(45*60000L,g.due-g.since)
        assertEquals(n+1,app.goCalls)
        // Hands-free kept listening, and the words it heard went to Tally as a letter.
        await{db.load(id).letters.singleOrNull()?.answer!=null}
        assertEquals("let's play Go.",db.load(id).letters.single().user)
        val end=app.go.save(g,g.end("B+R"))!!
        app.go.refresh(g,g.due)
        assertEquals(end,app.go.get(g.id))
    }
}
