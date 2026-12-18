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
import java.util.UUID

// Errands in Tally's world (ErrandsWorld.kt), on the wire. An errand the writer makes is news in the next letter's note,
// once, with "don't answer it here"; after that it stands as one she is looking into; called off, the next note says so,
// and the letter after carries nothing of it. The errand never runs here. WorldChecks covers the note itself; this class
// goes with the errands' files when errands are removed.
@RunWith(AndroidJUnit4::class)
class ErrandsWorldChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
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
    fun letters(from:Int)=app.chatBodies.drop(from).filter{!it.contains("\"response_format\"")}
    // The words of a request's last user turn (its text parts only).
    fun lastTurn(raw:String):String{
        val content=Json.parseToJsonElement(raw).jsonObject.getValue("messages").jsonArray.last().jsonObject.getValue("content")
        if(content !is JsonArray)return content.jsonPrimitive.content
        return content.mapNotNull{(it.jsonObject["text"] as? JsonPrimitive)?.content}.joinToString("\n")
    }
    // Sends a letter from chat and gives the words its request carried, once the reply is on the tape.
    fun letter(model:HomeModel,id:String,text:String):String{
        await{!model.busy && !model.sending}
        val n=db.load(id).letters.size
        val before=app.chatBodies.size
        ui.onNodeWithTag("letter").performTextReplacement(text)
        click(hasContentDescription("Send"))
        await{db.load(id).letters.let{it.size==n+1 && it.last().answer!=null}}
        return lastTurn(letters(before).single())
    }
    @After fun reset(){
        // Nothing of this test may run later, during another test class.
        profile?.let{id->ErrandStore(app).let{s->s.list(id).filter{it.open}.forEach{s.cancel(it)};s.enable(id,false)}}
        WorkManager.getInstance(app).cancelAllWorkByTag("errands")
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun anErrandIsNewsOnceThenStandsThenItsCancelIsNews(){
        val model=vm
        val id=prepare(model)
        val store=ErrandStore(app)
        store.enable(id,true)
        val question="the station's rules for a sign above the shop front"
        val quoted=worldQuote(question)
        val e=Errand(ERRAND_ID+UUID.randomUUID(),id,0,"look",question,System.currentTimeMillis()+26*3_600_000L,web=1)
        assertTrue(store.create(e))
        // It never runs during the test.
        store.unschedule(e.id)
        // Made since her last letter: news, with how she'll look into it, when the app asks her, and not to answer it.
        val first=letter(model,id,"The painter wants to start on the sign next week.")
        assertTrue(first,first.contains("\nSince your last letter:\n· The writer made an errand of a question for you: $quoted. "+
            "You'll look into it with a web search; the app asks you for that letter "))
        assertTrue(first,first.contains(", so don't answer it here.\n"))
        // The next letter: told already, so it stands as an errand she is looking into.
        val second=letter(model,id,"He brought three sketches for it.")
        assertFalse(second,second.contains("made an errand"))
        assertTrue(second,second.contains("\nNow:\n· You're looking into $quoted for the writer, with a web search. The app asks you for that letter "))
        // Called off after she heard of it: the next note says so, and nothing stands any more.
        assertTrue(store.cancel(store.get(e.id)!!))
        val cancelled=letter(model,id,"We'll keep the old sign for now.")
        assertTrue(cancelled,cancelled.contains("· The writer called off your errand about $quoted."))
        assertFalse(cancelled,cancelled.contains("You're looking into"))
        // News goes once: the letter after carries nothing of it.
        val after=letter(model,id,"The old sign has its charm.")
        assertFalse(after,after.contains(question))
        assertTrue(db.checkChain()>0)
    }
}
