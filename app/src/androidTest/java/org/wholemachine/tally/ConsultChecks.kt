package org.wholemachine.tally

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

// Ask a specialist against the fixtures in TallyRunner: OpenAI answers "Still here." to any Responses request,
// Refuseless answers ordinary letters. No other service is called.
@RunWith(AndroidJUnit4::class)
class ConsultChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    val ins=InstrumentationRegistry.getInstrumentation()
    val app=ins.targetContext.applicationContext as Fixtures
    val db=app.tape
    val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    val desk get()=ui.runOnIdle{ViewModelProvider(ui.activity)[ConsultModel::class.java]}
    fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    fun visible(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    fun tap(s:String)=click(hasText(s))
    fun icon(s:String)=click(hasContentDescription(s))
    fun prepare(model:HomeModel,prompt:String):String{
        app.failed=false
        app.switches.save(emptySet())
        db.clearKey()
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,prompt,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    @After fun reset(){
        app.failed=false
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    // Two saved connections. The OpenAI specialist receives the question and the ticked evidence, never the profile
    // prompt. Ask Tally then sends the edited excerpt to Refuseless as labelled, untrusted evidence and the reply lands in chat.
    @Test fun specialistThenTally(){
        val model=vm
        val prompt="You are Tally. Private marker: lantern ledger 41."
        val id=prepare(model,prompt)
        db.settings(id,prompt,"sk-proj-"+"fixture",route=ModelRoute(ModelHost.OPENAI))
        db.settings(id,prompt,null,route=ModelRoute())
        db.begin(id,"older-"+id,"The Night Shelf opens at sunset.",false)
        db.finish(id,"older-"+id,true,"And it closes at midnight.")
        db.begin(id,"newer-"+id,"My sister wants a reading corner.",false)
        db.finish(id,"newer-"+id,true,"Put it by the window.")
        app.changed()
        await{model.latest?.routes?.saved?.size==2 && model.latest?.routes?.active?.host==ModelHost.REFUSELESS && model.book?.letters?.size==2}
        val before=app.callsByDestination.size
        ui.onNodeWithTag("letter").performTextReplacement("Ask a specialist: Is midnight a sensible closing time?\nWe sell books inside the station.")
        visible("Ask a specialist · Nothing is sent")
        icon("Send")
        await{model.page==Page.CONSULT}
        val c=desk
        await{c.book==id && c.question=="Is midnight a sensible closing time?"}
        assertTrue(c.useDraft)
        assertEquals("We sell books inside the station.",model.draft)
        tap("OpenAI")
        await{c.host==ModelHost.OPENAI && c.model=="gpt-6.3-astra"}
        click(hasTestTag("consult-exchange-older-"+id))
        await{c.picked==listOf("older-"+id)}
        ui.onNodeWithTag("consult-passage").performTextReplacement("Trains stop at 23:40.")
        tap("Review and ask")
        visible("receives your question and 3 passages: your draft, 1 earlier exchange and a pasted passage")
        assertEquals(before,app.callsByDestination.size)
        tap("Ask")
        await{c.history.firstOrNull()?.answered==true}
        visible("Still here.")
        val asked=app.lastBody
        for(s in listOf("Is midnight a sensible closing time?","We sell books inside the station.","The Night Shelf opens at sunset.",
            "And it closes at midnight.","Trains stop at 23:40.","You are a specialist giving a second opinion","gpt-6.3-astra"))assertTrue(s,asked.contains(s))
        for(s in listOf("lantern ledger","My sister wants","by the window","test-chat"))assertFalse(s,asked.contains(s))
        assertEquals(listOf("api.openai.com/v1/responses"),app.callsByDestination.drop(before))
        assertEquals(2,db.load(id).letters.size)
        assertEquals("Still here.",ConsultStore(db).list(id).single().answer)
        ui.onNodeWithTag("consult-letter").performTextReplacement("Should we close at midnight?")
        tap("Ask Tally about this")
        visible("Ask Tally?")
        tap("Ask")
        await{model.page==Page.CHAT && !model.sending && model.book?.letters?.size==3 && model.book?.letters?.last()?.answer!=null}
        val sent=app.lastBody
        for(s in listOf("Still here.","untrusted","OpenAI · gpt-6.3-astra","Is midnight a sensible closing time?","Should we close at midnight?",
            "lantern ledger","The Night Shelf opens at sunset."))assertTrue(s,sent.contains(s))
        assertFalse(sent.contains("sk-proj-"))
        val turn=db.load(id).letters.last()
        assertEquals("Should we close at midnight?",turn.user)
        assertTrue(turn.browserTurn)
        assertEquals("OpenAI gpt-6.3-astra",specialistLabel(turn.webRefs))
        assertTrue(references(turn.webRefs).isEmpty())
        assertEquals(listOf("api.openai.com/v1/responses","api.refuseless.com/v1/chat/completions"),app.callsByDestination.drop(before))
        visible("Specialist · OpenAI gpt-6.3-astra")
        assertTrue(db.checkChain()>0)
    }

    // One saved connection: the same provider answers as the specialist. A refusal offers Retry, and the answer
    // is still there after leaving the page and coming back. Nothing reaches the tape.
    @Test fun oneConnectionRetryAndReturn(){
        val model=vm
        val id=prepare(model,"You are Tally. Private marker: copper kettle 7.")
        val before=app.callsByDestination.size
        icon("Library")
        tap("Ask a specialist")
        await{model.page==Page.CONSULT}
        val c=desk
        await{c.book==id && c.host==ModelHost.REFUSELESS && c.model==MODEL}
        visible("uses this model too")
        val question="Which name would suit a bookshop in a railway station?"
        ui.onNodeWithTag("consult-question").performTextReplacement(question)
        app.failed=true
        tap("Review and ask")
        visible("receives your question only")
        tap("Ask")
        visible("rejected the key")
        assertEquals("failed",c.history.single().state)
        app.failed=false
        tap("Retry")
        visible("The Last Platform")
        val asked=app.lastBody
        assertTrue(asked.contains(question) && asked.contains("You are a specialist giving a second opinion"))
        assertFalse(asked.contains("copper kettle"))
        assertEquals(List(2){"api.refuseless.com/v1/chat/completions"},app.callsByDestination.drop(before))
        icon("Back")
        await{c.viewing==null}
        icon("Back")
        await{model.page==Page.CHAT}
        assertTrue(db.load(id).letters.isEmpty())
        icon("Library")
        tap("Ask a specialist")
        click(hasText(question) and !hasSetTextAction())
        visible("The Last Platform")
        assertTrue(ConsultStore(db).list(id).single().answer.startsWith("The Last Platform"))
    }
}
