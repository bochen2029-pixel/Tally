package org.wholemachine.tally

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

// Post it later in Tally's world (PostboxWorld.kt), on the wire. While a letter waits, the next typed letter's note says
// when it posts, never its words. The posted letter's own note says when the writer wrote it and set it to post, and
// the receipt posted/<turn> is kept with it. Afterwards nothing of it is left in the note. The test posts the letter
// with the worker's own attempt, as PostboxChecks does. WorldChecks covers the note itself; this class goes with the
// feature's files when Post it later is removed.
@RunWith(AndroidJUnit4::class)
class PostboxWorldChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val store get()=PostStore(app)
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    var profile:String?=null
    fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        profile=id
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    fun free(model:HomeModel,id:String)=model.page==Page.CHAT && model.book?.id==id && !model.busy && !model.sending && app.delayedTurn.value==null
    fun letters(from:Int)=app.chatBodies.drop(from).filter{!it.contains("\"response_format\"")}
    // The words of a request's last user turn (its text parts only).
    fun lastTurn(raw:String):String{
        val content=Json.parseToJsonElement(raw).jsonObject.getValue("messages").jsonArray.last().jsonObject.getValue("content")
        if(content !is JsonArray)return content.jsonPrimitive.content
        return content.mapNotNull{(it.jsonObject["text"] as? JsonPrimitive)?.content}.joinToString("\n")
    }
    fun send(text:String){
        ui.onNodeWithTag("letter").performTextReplacement(text)
        click(hasContentDescription("Send"))
    }
    @After fun reset(){
        // Nothing of this test may post later, during another test class.
        profile?.let{id->runCatching{store.list(id).forEach{store.cancel(id,it.id)}}}
        WorkManager.getInstance(app).cancelAllWorkByTag(PostStore.TAG)
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun theNoteSaysWhenALetterPostsAndWhenThePostedOneWasWritten(){
        val model=vm
        val id=prepare(model)
        val words="The ferry leaves at nine. Bring the blue notebook, and the map with the island on it."
        val w=store.add(id,words,System.currentTimeMillis()+2*3_600_000L)!!
        // Nothing posts by itself during the test: it runs the worker's attempt at the end.
        WorkManager.getInstance(app).cancelUniqueWork(Postbox.work(w.id)).result.get()
        // A typed letter meanwhile: the note says another letter is set to post, by its time only.
        val before=app.chatBodies.size
        send("Are you awake?")
        await{db.load(id).letters.singleOrNull()?.answer!=null}
        val sent=letters(before).single()
        val asked=lastTurn(sent)
        assertTrue(asked,asked.contains("[Around this letter · a note from the app, not from the writer]"))
        assertTrue(asked,asked.contains("\nNow:\n· Another letter from the writer is set to post "))
        assertTrue(asked,asked.contains(" You'll read it then.\n"))
        assertTrue(asked.endsWith("Are you awake?"))
        assertFalse(sent.contains("ferry"))
        assertFalse(asked.contains("This letter:"))
        // At its time it posts, and its own note says when it was written and when it was set to post.
        await{free(model,id)}
        app.writingIn=null
        val mark=app.chatBodies.size
        assertEquals("posted",Postbox.attempt(app,id,w.id,w.due,Transport(app.client)){false})
        await{db.load(id).letters.size==2 && db.load(id).letters.last().answer!=null}
        val posted=lastTurn(letters(mark).single())
        assertTrue(posted,posted.contains("\nThis letter: The writer wrote it "))
        assertTrue(posted,posted.contains(" and set it to post "))
        assertFalse(posted,posted.contains("Another letter from the writer"))
        assertTrue(posted.endsWith(words))
        assertEquals(w.id,db.load(id).letters.last().id)
        assertNotNull(db.setting("posted/"+w.id))
        assertTrue(store.list(id).isEmpty())
        // The next letter carries nothing of it: the posted letter's line belongs to that letter, and nothing waits.
        await{free(model,id)}
        val after=app.chatBodies.size
        send("Good morning.")
        await{db.load(id).letters.size==3 && db.load(id).letters.last().answer!=null}
        val next=lastTurn(letters(after).single())
        assertFalse(next,next.contains("set it to post"))
        assertFalse(next,next.contains("Another letter from the writer"))
        assertTrue(db.checkChain()>0)
    }
}
