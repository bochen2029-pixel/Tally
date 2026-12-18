package org.wholemachine.tally

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

// Post it later end to end against the chat fixture. A draft kept with a long press on Send leaves the composer
// and waits as a card, with nothing on the tape. The worker's body run at its time posts it once: the fixture
// gets the request, and the letter and its reply are on the tape. A second letter cancelled from its card leaves
// nothing behind. Waiting letters keep their order, wait for an open exchange and say why when the key is missing
// or the breaker is off. The tests run the worker's body themselves, with times of their own.
@RunWith(AndroidJUnit4::class)
class PostboxChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val store get()=PostStore(app)
    private val hour=3_600_000L
    private var profile:String?=null
    private fun waitFor(f:()->Boolean)=ui.waitUntil(32000){f()}
    private fun tap(label:String){
        val m=hasText(label) and isEnabled()
        waitFor{ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    private fun icon(label:String){
        val m=hasContentDescription(label) and isEnabled()
        waitFor{ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    private fun shows(text:String,substring:Boolean=true)=
        waitFor{ui.onAllNodesWithText(text,substring=substring).fetchSemanticsNodes().isNotEmpty()}
    private fun cards()=ui.onAllNodesWithTag("waiting-letter").fetchSemanticsNodes().size
    private fun work(id:String)=WorkManager.getInstance(app).getWorkInfosForUniqueWork(Postbox.work(id)).get()
    private fun unqueue(id:String){WorkManager.getInstance(app).cancelUniqueWork(Postbox.work(id)).result.get()}
    private fun lines(turn:String)=db.readableDatabase.rawQuery("SELECT kind,voice FROM tape WHERE turn_id=? ORDER BY seq",arrayOf(turn)).use{c->
        buildList{while(c.moveToNext())add(c.getString(0) to c.getString(1))}
    }
    private fun lastSent()=Json.parseToJsonElement(app.lastBody).jsonObject["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content
    // The keyboard is away and the layout is still before a long press.
    private fun settle(){
        ui.runOnIdle{androidx.core.view.WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView)
            .hide(androidx.core.view.WindowInsetsCompat.Type.ime())}
        ui.waitForIdle()
        Thread.sleep(700)
        ui.waitForIdle()
    }

    private class Desk(val vm:HomeModel,val id:String)
    private fun open(prompt:String):Desk{
        val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,prompt,"test-chat","Tally")
        profile=id
        app.changed()
        val d=Desk(vm,id)
        waitFor{free(d) && app.visibleChat==id}
        return d
    }
    private fun free(d:Desk)=d.vm.page==Page.CHAT && d.vm.book?.id==d.id && !d.vm.sending && !d.vm.busy && app.delayedTurn.value==null

    @After fun clean(){
        // Nothing of this test may run later, during another test class.
        profile?.let{id->runCatching{store.list(id).forEach{store.cancel(id,it.id)}}}
        WorkManager.getInstance(app).cancelAllWorkByTag(PostStore.TAG)
        PostSeed.asking=null;PostSeed.working=false
        app.switches.save(emptySet())
        if(runCatching{db.account()}.getOrNull()==null)db.settings(null,"New test","test-chat")
        app.changed()
    }

    @Test fun aLetterPostedLater(){
        val d=open("A correspondent by the lake who reads her letters in the morning.")
        val vm=d.vm
        val words="I finished the letter about the orchard tonight. Read it with your coffee."
        ui.onNodeWithTag("letter").performTextReplacement(words)
        settle()
        val calls=app.chatCalls
        // Touch and hold Send opens Post it later. The release doesn't send the letter.
        ui.onNodeWithContentDescription("Send").performTouchInput{longClick()}
        shows("as when you tap Send")
        tap("In an hour")
        val asked=System.currentTimeMillis()
        tap("Post it then")
        waitFor{store.list(d.id).size==1 && vm.draft.isEmpty()}
        val w=store.list(d.id).single()
        assertEquals(words,w.text)
        assertTrue(w.due>=asked+hour && w.due<=System.currentTimeMillis()+hour)
        assertEquals(0L,w.claimed)
        // It left the composer and waits as a card. Nothing is on the tape and nothing was sent.
        shows("Waiting to be posted · "+postWhen(w.due,System.currentTimeMillis()),substring=false)
        assertEquals(1,cards())
        assertEquals("",db.load(d.id).draft)
        assertTrue(db.load(d.id).letters.isEmpty())
        assertTrue(lines(w.id).isEmpty())
        assertEquals(calls,app.chatCalls)
        assertNotNull(db.setting("outbox/"+d.id))
        // Its work is queued for its time. The test runs the worker's body itself.
        waitFor{work(w.id).singleOrNull()?.state==WorkInfo.State.ENQUEUED}
        unqueue(w.id)
        // Library lists it while it waits, with the same card.
        icon("Library")
        shows("1 letter · ")
        tap("Waiting to be posted")
        waitFor{vm.page==Page.OUTBOX}
        shows("They wait on this phone")
        waitFor{cards()==1}
        icon("Back")
        waitFor{free(d)}
        // Before its time nothing happens.
        assertEquals("waiting",Postbox.attempt(app,d.id,w.id,w.due-60_000L,Transport(app.client)){false})
        assertEquals(calls,app.chatCalls)
        assertTrue(db.load(d.id).letters.isEmpty())
        // At its time the fixture gets one request with the letter, and the letter and the reply are on the tape.
        assertEquals("posted",Postbox.attempt(app,d.id,w.id,w.due,Transport(app.client)){false})
        assertEquals(calls+1,app.chatCalls)
        assertTrue(lastSent().endsWith(words))
        val posted=db.load(d.id).letters.single()
        assertEquals(w.id,posted.id)
        assertEquals(words,posted.user)
        val reply=posted.answer.orEmpty()
        assertTrue(reply.isNotBlank())
        assertEquals(listOf("ask" to "me","reply" to "agent"),lines(w.id))
        // The outbox is empty, the card is gone and the reply is in chat.
        assertTrue(store.list(d.id).isEmpty())
        assertNull(db.setting("outbox/"+d.id))
        waitFor{free(d) && vm.book!!.letters.lastOrNull()?.answer!=null}
        shows(reply.take(16))
        waitFor{cards()==0}
        // It can't be posted twice: a second run finds nothing.
        assertEquals("gone",Postbox.attempt(app,d.id,w.id,w.due+hour,Transport(app.client)){false})
        assertEquals(calls+1,app.chatCalls)
        assertEquals(1,db.load(d.id).letters.size)

        // A second letter, kept from the line above the message box and cancelled from its card.
        val second="One more thing about the orchard, for the morning."
        ui.onNodeWithTag("letter").performTextReplacement(second)
        tap("Post it later")
        tap("Tomorrow 8 AM")
        tap("Post it then")
        waitFor{store.list(d.id).size==1 && vm.draft.isEmpty()}
        val later=store.list(d.id).single()
        assertEquals(second,later.text)
        assertEquals(LocalDate.now().plusDays(1).atTime(8,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),later.due)
        shows("Waiting to be posted · tomorrow 8 AM",substring=false)
        waitFor{work(later.id).singleOrNull()?.state==WorkInfo.State.ENQUEUED}
        tap("Cancel")
        tap("Remove letter")
        waitFor{store.list(d.id).isEmpty()}
        waitFor{cards()==0}
        // Nothing is left behind: no stored letter, no work, no draft and no line on the tape.
        assertNull(db.setting("outbox/"+d.id))
        waitFor{work(later.id).all{it.state==WorkInfo.State.CANCELLED}}
        assertEquals("",vm.draft)
        assertEquals("",db.load(d.id).draft)
        assertTrue(lines(later.id).isEmpty())
        assertEquals("gone",Postbox.attempt(app,d.id,later.id,later.due,Transport(app.client)){false})
        assertEquals(calls+1,app.chatCalls)
        assertEquals(1,db.load(d.id).letters.size)
        // With nothing waiting, Library has no row for it.
        icon("Library")
        shows("Bound volume",substring=false)
        Thread.sleep(500)
        ui.waitForIdle()
        assertTrue(ui.onAllNodesWithText("Waiting to be posted").fetchSemanticsNodes().isEmpty())
        assertTrue(db.checkChain()>0)
    }

    @Test fun waitingLettersKeepTheirTurnAndSayWhy(){
        val prompt="A correspondent who keeps her letters in order."
        val d=open(prompt)
        val vm=d.vm
        val now=System.currentTimeMillis()
        // Two letters wait, kept the way the dialog keeps them. Their times are an hour and two hours away.
        val first=store.add(d.id,"First: the ferry leaves at nine.",now+hour)!!
        val second=store.add(d.id,"Second: bring the blue notebook.",now+2*hour)!!
        unqueue(first.id);unqueue(second.id)
        waitFor{cards()==2}
        // The worker's body, run for a moment when both are due.
        val t=now+3*hour
        fun attempt(w:Waiting)=Postbox.attempt(app,d.id,w.id,t,Transport(app.client)){false}
        val calls=app.chatCalls
        // A letter sent by hand failed and waits for Retry. While that exchange is open nothing is posted.
        val byHand=UUID.randomUUID().toString()
        db.begin(d.id,byHand,"A letter sent by hand.",false)
        db.finish(d.id,byHand,false,"Couldn’t reach your AI provider. Your letter is saved.")
        app.changed()
        assertEquals("waiting",attempt(first))
        assertTrue(store.get(d.id,first.id)!!.why.contains("failed"))
        // The later letter never goes ahead of the earlier one.
        assertEquals("waiting",attempt(second))
        assertEquals(POST_AFTER,store.get(d.id,second.id)!!.why)
        assertEquals(calls,app.chatCalls)
        assertEquals(listOf(byHand),db.load(d.id).letters.map{it.id})
        // The owner retries, and the letter sent by hand has its reply first.
        db.begin(d.id,byHand,"A letter sent by hand.",true)
        db.finish(d.id,byHand,true,"A reply to the letter sent by hand.")
        app.changed()
        // Without a key the letter stays waiting, and its card says why.
        db.clearKey()
        app.changed()
        assertEquals("waiting",attempt(first))
        assertEquals(POST_NO_KEY,store.get(d.id,first.id)!!.why)
        shows("No AI provider key is saved")
        db.settings(d.id,prompt,"test-chat")
        app.changed()
        waitFor{vm.latest?.keySet==true}
        // With the breaker off too.
        app.switches.save(setOf(Module.POSTBOX.name))
        app.changed()
        assertEquals("waiting",attempt(first))
        assertEquals(POST_OFF,store.get(d.id,first.id)!!.why)
        shows("Post it later is off in Circuit breakers")
        assertEquals(calls,app.chatCalls)
        assertEquals(2,store.list(d.id).size)
        app.switches.save(emptySet())
        app.changed()
        waitFor{free(d) && vm.latest?.keySet==true}
        // Then they post in the order of their times, each once, after the letter sent by hand.
        assertEquals("posted",attempt(first))
        assertEquals(calls+1,app.chatCalls)
        assertTrue(lastSent().endsWith(first.text))
        assertEquals("posted",attempt(second))
        assertEquals(calls+2,app.chatCalls)
        assertTrue(lastSent().endsWith(second.text))
        val letters=db.load(d.id).letters
        assertEquals(listOf(byHand,first.id,second.id),letters.map{it.id})
        assertTrue(letters.all{it.answer!=null})
        assertEquals(listOf("ask" to "me","reply" to "agent"),lines(second.id))
        assertTrue(store.list(d.id).isEmpty())
        assertEquals("gone",attempt(first))
        assertEquals(calls+2,app.chatCalls)
        waitFor{cards()==0 && vm.book!!.letters.size==3}
        assertTrue(db.checkChain()>0)
    }
}
