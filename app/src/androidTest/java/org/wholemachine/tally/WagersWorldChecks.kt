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

// The tally in Tally's world (WagersWorld.kt), on the wire. A bet of hers that the writer keeps is news in the next
// letter's note, once; after that it stands as a bet due this week; switched off for the profile it leaves the note;
// settled, the next note says how it went and what the tally is, and the due line is gone. WorldChecks covers the note
// itself; this class goes with the tally's files.
@RunWith(AndroidJUnit4::class)
class WagersWorldChecks {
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
    fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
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
        WorkManager.getInstance(app).cancelAllWorkByTag("wagers")
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun aKeptBetIsNewsOnceThenDueThenSettled(){
        val model=vm
        val id=prepare(model)
        val claim="The sign painter finishes before the first snow"
        val quoted=worldQuote(claim)
        val store=WagerStore(app)
        val bet=Wager(UUID.randomUUID().toString(),id,claim,"agent",0,System.currentTimeMillis()+2*86_400_000L)
        assertTrue(store.create(bet))
        // Kept since her last letter: news, with its due day, and no due line beside it.
        val first=letter(model,id,"The painter came by with his brushes this afternoon.")
        assertTrue(first,first.contains("\nSince your last letter:\n· The writer kept your bet $quoted as a wager, due "))
        assertFalse(first,first.contains("Your bet $quoted is due"))
        // The next letter: told already, so it stands as a bet due this week.
        val second=letter(model,id,"He says the gold leaf needs a dry day.")
        assertFalse(second,second.contains("The writer kept your bet"))
        assertTrue(second,second.contains("\nNow:\n· Your bet $quoted is due "))
        // Switched off for this profile on the World page, the tally leaves the note.
        WagersFeature.setWorldOn(app,id,false)
        val off=letter(model,id,"Still no dry day.")
        assertFalse(off,off.contains(claim))
        WagersFeature.setWorldOn(app,id,true)
        // Settled: the next note says it held, a point to her, and the tally. The due line is gone.
        assertTrue(store.settle(store.get(bet.id)!!,"held",""))
        val settled=letter(model,id,"He finished the sign this morning.")
        assertTrue(settled,settled.contains("· The writer settled your bet $quoted: it held, a point to you. The tally: you 1, the writer 0."))
        assertFalse(settled,settled.contains("is due"))
        // News goes once: the letter after carries nothing of it.
        val after=letter(model,id,"The shop looks different with a name on it.")
        assertFalse(after,after.contains(claim))
        assertTrue(db.checkChain()>0)
    }
}
