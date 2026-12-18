package org.wholemachine.tally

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

// Tally's world on the wire (World.kt), with Go as its source: a typed letter carries the note, Go's line in it, after the
// date line and before the writer's words, with the board's picture once; JSON decisions carry none; a source switched
// off for the profile leaves the next letter without its line; a Write first letter carries the note in words only.
// Each told note leaves its receipt, world/told/<book>, once the letter is on the tape.
@RunWith(AndroidJUnit4::class)
class WorldChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    fun icon(s:String)=click(hasContentDescription(s))
    fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        runCatching{db.account()?.route?.let{app.welcomePictures(it)}}
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    // A game the writer opens with Black: their move, no request for Tally's.
    fun startGame(id:String)=app.go.start(GoGame(id,9,'B',"Tally").next(System.currentTimeMillis(),db.account()!!.route.boardDestination()))
    fun decisions(from:Int)=app.chatBodies.drop(from).filter{it.contains("\"response_format\"")}
    fun letters(from:Int)=app.chatBodies.drop(from).filter{!it.contains("\"response_format\"")}
    // The last user turn of a request: its words (the text parts only) and whether an image went with them.
    fun lastTurn(raw:String):Pair<String,Boolean>{
        val content=Json.parseToJsonElement(raw).jsonObject.getValue("messages").jsonArray.last().jsonObject.getValue("content")
        if(content !is JsonArray)return content.jsonPrimitive.content to false
        return content.mapNotNull{(it.jsonObject["text"] as? JsonPrimitive)?.content}.joinToString("\n") to
            content.any{(it.jsonObject["type"] as? JsonPrimitive)?.content=="image_url"}
    }
    fun send(text:String){
        ui.onNodeWithTag("letter").performTextReplacement(text)
        icon("Send")
    }
    @After fun reset(){
        runCatching{db.account()?.route?.let{app.welcomePictures(it)}}
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun aTypedLetterCarriesTheNoteAndDecisionsNone(){
        val model=vm
        val id=prepare(model)
        startGame(id)
        // Write first reviews each reply with a JSON decision (Wakes.consider), which must carry no note.
        Wakes.install(app)
        db.setAwake(id,true)
        val before=app.chatBodies.size
        send("How is your evening going?")
        await{db.load(id).letters.singleOrNull()?.answer!=null}
        val (words,picture)=lastTurn(letters(before).single())
        assertTrue(picture)
        val note=words.indexOf("[Around this letter · a note from the app, not from the writer]")
        assertTrue(words,note>=0)
        // Only the date line comes before the note.
        assertTrue(words,words.substring(0,note).let{it.isEmpty() || (it.startsWith("[") && it.endsWith("]\n\n"))})
        assertTrue(words,words.contains("\nNow:\n· Correspondence Go · 9 × 9, Chinese area scoring, komi 6.5 to White. You play White, the writer plays Black.\n"))
        assertTrue(words.contains("No stones have been played yet."))
        val close=words.indexOf("Mention any of this only where it belongs in your letter. Never quote this note.\n\n")
        assertTrue(words,close>note && close<words.indexOf("How is your evening going?"))
        assertTrue(words.endsWith("How is your evening going?"))
        val first=db.load(id).letters.single()
        assertEquals("How is your evening going?",first.user)
        // The picture went through with the reply, and the note's news counts as told.
        assertNotNull(app.boardSeen(first.id))
        await{db.setting("world/told/$id")!=null}
        val told=db.setting("world/told/$id")!!.toLong()
        assertTrue(told<=System.currentTimeMillis())
        await{decisions(before).isNotEmpty()}
        for(d in decisions(before))assertFalse(d.contains("Around this letter"))
        // The same position: the note again, in words, and the first letter marked.
        val again=app.chatBodies.size
        send("Still there?")
        await{db.load(id).letters.size==2 && db.load(id).letters.last().answer!=null}
        val repeat=letters(again).single()
        val (plain,second)=lastTurn(repeat)
        assertFalse(second)
        assertTrue(plain.contains("· Correspondence Go · 9 × 9") && plain.endsWith("Still there?"))
        assertTrue(repeat.contains("How is your evening going?\\n\\n(Board shown before the first move)"))
        await{(db.setting("world/told/$id")?.toLongOrNull() ?:0L)>told}
        // Switched off for this profile on the World page, Go's line leaves the next letter, with its markers and picture.
        // The note itself can stay for other sources: the fixture's Write first decision above planned a letter, and the
        // agenda's line names it while Write first is on.
        GoFeature.setWorldOn(app,id,false)
        assertFalse(app.goFollows(id))
        val off=app.chatBodies.size
        send("And now?")
        await{db.load(id).letters.size==3 && db.load(id).letters.last().answer!=null}
        val quiet=letters(off).single()
        assertFalse(quiet,quiet.contains("· Correspondence Go · "))
        if(quiet.contains("Around this letter"))assertTrue(quiet,quiet.contains("You plan to write first"))
        assertFalse(quiet.contains("Board shown"))
        assertFalse(lastTurn(quiet).second)
        GoFeature.setWorldOn(app,id,true)
        db.setAwake(id,false)
        assertTrue(db.checkChain()>0)
    }

    @Test fun writeFirstCarriesTheNoteInWords(){
        val model=vm
        val id=prepare(model)
        startGame(id)
        Wakes.install(app)
        db.setAwake(id,true)
        val before=app.chatBodies.size
        val plan=Plan.manual(id,"The lake at dusk",System.currentTimeMillis()+1500,"wake")
        assertTrue(db.add(plan))
        Wakes.schedule(app,plan)
        ui.waitUntil(50000L){db.agenda(id).any{it.id==plan.id && it.state=="written"}}
        val sent=letters(before).single{it.contains("This is a private scheduled check")}
        val (words,picture)=lastTurn(sent)
        assertFalse(picture)
        assertFalse(sent.contains("data:image/jpeg"))
        val note=words.indexOf("[Around this letter · a note from the app, not from the writer]")
        assertTrue(words,note>=0 && note<words.indexOf("This is a private scheduled check"))
        assertTrue(words.contains("\nNow:\n· Correspondence Go · 9 × 9"))
        // Write first answers no letter, so nothing says this letter asked to play.
        assertFalse(words.contains("This letter:"))
        await{db.setting("world/told/$id")!=null}
        db.setAwake(id,false)
    }
}
