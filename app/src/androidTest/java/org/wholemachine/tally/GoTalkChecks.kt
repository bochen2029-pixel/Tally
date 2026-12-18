package org.wholemachine.tally

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

// Go and the conversation as one: the opening phrase reaches Tally, letters written on the board carry the position and,
// once per position, a picture, the reply streams under the board, and a model that refuses pictures costs one silent retry.
@RunWith(AndroidJUnit4::class)
class GoTalkChecks {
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
    fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        app.goAnswer="""{"move":"C7","minutes":0,"note":"You took the center. I’ll take a corner."}"""
        val id=db.settings(null,model.seed,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    // Chat letters sent since [from], not JSON decisions or Go moves.
    fun letters(from:Int)=app.chatBodies.drop(from).filter{!it.contains("\"response_format\"")}
    // The last user turn of a request: its words, and whether an image went with them. Only the text parts are words:
    // the image part after them has none, and joining its empty text added a newline after the letter.
    fun lastTurn(raw:String):Pair<String,Boolean>{
        val content=Json.parseToJsonElement(raw).jsonObject.getValue("messages").jsonArray.last().jsonObject.getValue("content")
        if(content !is JsonArray)return content.jsonPrimitive.content to false
        return content.mapNotNull{(it.jsonObject["text"] as? JsonPrimitive)?.content}.joinToString("\n") to
            content.any{(it.jsonObject["type"] as? JsonPrimitive)?.content=="image_url"}
    }
    fun write(text:String){
        ui.onNodeWithTag("go-letter").performTextReplacement(text)
        icon("Send letter")
    }
    fun showLetters(){if(ui.onAllNodes(hasContentDescription("Show letters")).fetchSemanticsNodes().isNotEmpty())icon("Show letters")}
    @After fun reset(){
        app.refuseImages=false;app.split=null
        runCatching{db.account()?.route?.let{app.welcomePictures(it)}}
        app.stopService(Intent(app,VoiceService::class.java))
        app.voiceWords=null;app.fixture=null
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun phraseLetterPictureAndThread(){
        val model=vm
        val id=prepare(model)
        val before=app.chatBodies.size
        ui.onNodeWithTag("letter").performTextReplacement("Let's play Go!")
        icon("Send")
        visible("New game")
        await{db.load(id).letters.singleOrNull()?.answer!=null}
        val (asked,firstPicture)=lastTurn(letters(before).single())
        // Tally's world (World.kt): the letter asked to play, so its note says so.
        assertTrue(asked.contains("[Around this letter · a note from the app, not from the writer]\nThis letter: The writer asked to play Go, and the app opened the Go board on their screen."))
        assertTrue(asked.endsWith("Let's play Go!"))
        assertFalse(firstPicture)
        assertEquals("Let's play Go!",db.load(id).letters.single().user)
        visible("The Night Shelf")
        tap("9 × 9")
        tap("Start as Black")
        visible("Tap an intersection")
        ui.onNodeWithTag("goban").performTouchInput{click(center)}
        tap("Play E5")
        await{app.go.games(id).singleOrNull()?.let{it.phase==GoPhase.YOURS && it.moves.size==2}==true}
        val mark=app.chatBodies.size
        write("What do you make of my opening?")
        await{db.load(id).letters.size==2 && db.load(id).letters.last().answer!=null}
        val sent=letters(mark).single()
        val (text,picture)=lastTurn(sent)
        assertTrue(picture)
        assertTrue(sent.contains("data:image/jpeg;base64,"))
        assertTrue(text.contains("Position after move 2"))
        assertTrue(text.contains("Last moves, newest last: 1 B E5, 2 W C7."))
        assertTrue(text.contains("Now: it's the writer's move."))
        assertTrue(text.endsWith("What do you make of my opening?"))
        showLetters()
        visible("A photo made it through.")
        visible("Tally saw the board · move 2")
        visible("Tally · move 2 · C7")
        // The same position: words only. The reply streams under the board.
        val hold=HeldStream()
        app.split=hold
        val again=app.chatBodies.size
        write("And now?")
        visible("The first thing I’d check is the date.")
        assertFalse(hold.sentLast)
        hold.release.countDown()
        visible("A release date and a headline date can differ.")
        await{db.load(id).letters.size==3 && db.load(id).letters.last().answer!=null}
        app.split=null
        val repeat=letters(again).single()
        val (plain,second)=lastTurn(repeat)
        assertFalse(second)
        assertTrue(plain.contains("Position after move 2") && plain.endsWith("And now?"))
        assertTrue(repeat.contains("What do you make of my opening?\\n\\n(Board shown at move 2)"))
        assertEquals("What do you make of my opening?",db.load(id).letters[1].user)
        assertTrue(db.checkChain()>0)
    }

    @Test fun refusedPictureRetriesOnceThenStops(){
        val model=vm
        val id=prepare(model)
        app.refuseImages=true
        val route=db.account()!!.route
        val now=System.currentTimeMillis()
        val game=app.go.start(GoGame(id,9,'B',"Tally").next(now,route.boardDestination()))
        ui.runOnIdle{model.openGo(id)}
        visible("Tap an intersection")
        val before=app.chatBodies.size
        write("Shall we begin?")
        await{db.load(id).letters.singleOrNull()?.answer!=null}
        val tries=letters(before)
        assertEquals(2,tries.size)
        assertTrue(lastTurn(tries[0]).second)
        assertFalse(lastTurn(tries[1]).second)
        assertTrue(lastTurn(tries[1]).first.contains("No stones have been played yet."))
        val first=db.load(id).letters.single()
        assertNull(first.failure)
        assertNull(app.boardSeen(first.id))
        assertTrue(app.refusesPictures(route))
        val current=app.go.get(game.id)!!
        assertNotNull(app.go.save(current,current.played(StoneMove(vertexPoint("E5",9)!!,"",now),route.boardDestination())))
        await{app.go.get(game.id)?.let{it.phase==GoPhase.YOURS && it.moves.size==2}==true}
        val later=app.chatBodies.size
        write("Your corner again?")
        await{db.load(id).letters.size==2 && db.load(id).letters.last().answer!=null}
        val once=letters(later)
        assertEquals(1,once.size)
        assertFalse(lastTurn(once.single()).second)
        assertTrue(lastTurn(once.single()).first.contains("Position after move 2"))
        showLetters()
        visible("Your corner again?")
        ui.onNodeWithText("saw the board",substring=true).assertDoesNotExist()
    }
}
