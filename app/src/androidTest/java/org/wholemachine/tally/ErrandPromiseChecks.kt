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

// Her word is kept (design-015 #1), on the phone. A reply that promises to look into the ferry times offers one line under
// it; one tap plans the errand at the time she named, with a web search and her reply as its reply; the line then says when
// she writes back, with Cancel; and the next letter's note tells her the app made an errand of her promise. Cancel calls it
// off and the reply never offers again. The errand never runs here; ErrandChecks runs one.
@RunWith(AndroidJUnit4::class)
class ErrandPromiseChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    private var profile:String?=null
    private fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    private fun visible(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    private fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    private fun tap(s:String)=click(hasText(s,substring=true))
    private fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        profile=id
        db.keepWebKey("deep-fixture")
        app.webPrefs().edit().putBoolean("search/"+id,true).commit()
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    // The words of a request's last user turn (its text parts only).
    private fun lastTurn(raw:String):String{
        val content=Json.parseToJsonElement(raw).jsonObject.getValue("messages").jsonArray.last().jsonObject.getValue("content")
        if(content !is JsonArray)return content.jsonPrimitive.content
        return content.mapNotNull{(it.jsonObject["text"] as? JsonPrimitive)?.content}.joinToString("\n")
    }
    // Sends a letter from chat and gives the words its request carried, once the reply is on the tape.
    private fun letter(model:HomeModel,id:String,text:String):String{
        await{!model.busy && !model.sending}
        val n=db.load(id).letters.size
        val before=app.chatBodies.size
        ui.onNodeWithTag("letter").performTextReplacement(text)
        click(hasContentDescription("Send"))
        await{db.load(id).letters.let{it.size==n+1 && it.last().answer!=null}}
        return lastTurn(app.chatBodies.drop(before).filter{!it.contains("\"response_format\"")}.single())
    }
    @After fun reset(){
        // Nothing of this test may run later, during another test class.
        profile?.let{id->ErrandStore(app).let{s->s.list(id).filter{it.open}.forEach{s.cancel(it)};s.enable(id,false)}}
        WorkManager.getInstance(app).cancelAllWorkByTag("errands")
        app.webPrefs().edit().clear().commit()
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun oneTapKeepsHerPromise(){
        val model=vm
        val id=prepare(model)
        val store=ErrandStore(app)
        store.enable(id,true)
        val turn=UUID.randomUUID().toString()
        db.begin(id,turn,"Could you find out when the ferry to Madeline Island runs in winter?",false)
        db.finish(id,turn,true,"What a question. I’ll look into the ferry times and write you in the morning.")
        app.changed()
        await{model.book?.letters?.lastOrNull()?.answer!=null}
        val book=db.load(id)
        val promised=errandPromise(book,book.letters.single())!!
        assertEquals("The ferry times",promised.question)
        // One tap: no form, no draft.
        tap("Let Tally look into it · ")
        await{isErrand(app.errandPromiseReceipt(turn))}
        val e=store.get(app.errandPromiseReceipt(turn))!!
        store.unschedule(e.id)
        assertEquals(model.page,Page.CHAT)
        assertEquals("look",e.kind)
        assertEquals("The ferry times",e.question)
        assertEquals(1,e.web)
        assertEquals("The ferry times",e.query)
        assertEquals(turn,e.reply)
        assertTrue(e.due==promised.due || e.due>System.currentTimeMillis())
        assertEquals("",model.draft)
        visible("Tally writes back about it ")
        // Her next note: the app made an errand of her promise, with how and when, and not to answer it there.
        val next=letter(model,id,"Thank you. The island is lovely in the snow.")
        assertTrue(next,next.contains("\nSince your last letter:\n· The app made an errand of your promise to look into \"The ferry times\": "+
            "you'll write that letter "))
        assertTrue(next,next.contains(", with a web search, so don't answer it here.\n"))
        // Cancel under her reply calls it off, and the reply never offers again.
        tap("Cancel")
        await{store.get(e.id)?.state=="cancelled"}
        await{app.errandPromiseReceipt(turn)=="no"}
        ui.waitForIdle()
        assertTrue(ui.onAllNodesWithText("Let Tally look into it",substring=true).fetchSemanticsNodes().isEmpty())
        assertTrue(db.checkChain()>0)
    }
}
