package org.wholemachine.tally

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID

// The tally end to end: keep a wager, settle it, read the score, check the tape and write to Tally about it (or tell her,
// with the tally out of her world). No service is called. The draft is left for the writer to send.
@RunWith(AndroidJUnit4::class)
class TallyChecks {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Fixtures
    private val db=app.tape
    private val vm get()=ui.runOnIdle{ViewModelProvider(ui.activity)[HomeModel::class.java]}
    private fun await(f:()->Boolean)=ui.waitUntil(30000L){f()}
    private fun visible(label:String){await{ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    private fun click(m:SemanticsMatcher){
        await{ui.onAllNodes(m and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(m and isEnabled()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    private fun tap(s:String)=click(hasText(s))
    private fun icon(s:String)=click(hasContentDescription(s))
    private fun field(tag:String):SemanticsNodeInteraction{
        await{ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
        return ui.onNodeWithTag(tag)
    }
    private fun prepare(model:HomeModel):String{
        app.switches.save(emptySet())
        db.configure("typed","0");db.configure("speak","0")
        val id=db.settings(null,model.seed,"test-chat","Tally")
        app.changed()
        await{model.book?.id==id && model.page==Page.CHAT && app.visibleChat==id}
        return id
    }
    private fun lines(turn:String)=db.readableDatabase.rawQuery("SELECT kind,voice,body FROM tape WHERE turn_id=? ORDER BY seq",arrayOf(turn)).use{c->
        buildList{while(c.moveToNext())add(Triple(c.getString(0),c.getString(1),c.getString(2)))}
    }
    @After fun reset(){
        WagerSeed.pending=null;WagerSeed.kept=null
        WorkManager.getInstance(app).cancelAllWorkByTag("wagers")
        app.switches.save(emptySet())
        db.clearKey();db.settings(null,"New test","test-chat");app.changed()
    }

    @Test fun keepSettleScoreAndTell(){
        val model=vm
        val id=prepare(model)
        val calls=app.callsByDestination.size
        icon("Library")
        tap("The tally")
        visible("Nothing settled yet")
        tap("New wager")
        field("wager-claim").performTextReplacement("The snow comes before Christmas")
        field("wager-stake").performTextReplacement("Loser writes a poem")
        tap("Tomorrow")
        tap("Keep this wager")
        visible("The snow comes before Christmas")
        val kept=WagerStore(app).list(id).single()
        assertEquals("me",kept.backer)
        assertEquals("open",kept.state)
        assertEquals(wagerDueAt(LocalDate.now().plusDays(1)),kept.due)
        assertEquals(listOf("plan" to "me"),lines(kept.id).map{it.first to it.second})
        tap("The snow comes before Christmas")
        field("wager-note").performTextReplacement("Flurries on the twentieth.")
        tap("It held")
        visible("You 1 · Tally 0")
        val settled=WagerStore(app).get(kept.id)!!
        assertEquals("held",settled.state)
        assertEquals("Flurries on the twentieth.",settled.note)
        val tape=lines(kept.id)
        assertEquals(listOf("plan" to "me","closed" to "system"),tape.map{it.first to it.second})
        assertTrue(tape[0].third.startsWith("The snow comes before Christmas\nDue "))
        assertTrue(tape[0].third.endsWith("\nStake Loser writes a poem"))
        assertEquals("held\nFlurries on the twentieth.",tape[1].third)
        assertTrue(db.checkChain()>=2)
        assertTrue(db.load(id).letters.isEmpty())
        // Her next letter's note tells her the result and the tally, so the button opens chat with nothing restated.
        tap("Write to Tally about it")
        await{model.page==Page.CHAT}
        assertEquals("",model.draft)
        // With the tally out of her world for this profile, the draft still says it.
        WagersFeature.setWorldOn(app,id,false)
        icon("Library")
        tap("The tally")
        tap("The snow comes before Christmas")
        tap("Tell Tally")
        await{model.page==Page.CHAT && model.draft.isNotEmpty()}
        assertEquals("The tally: my bet that the snow comes before Christmas — it held. That’s 1–0 to me. Stake: Loser writes a poem.",model.draft)
        ui.onNodeWithTag("letter").assert(hasText(model.draft))
        assertTrue(db.load(id).letters.isEmpty())
        assertEquals(calls,app.callsByDestination.size)
        // Settled once: a second settlement changes nothing and adds no tape line.
        assertFalse(WagerStore(app).settle(settled,"missed",""))
        assertEquals(2,lines(kept.id).size)
    }

    @Test fun betsFromChatAndReplies(){
        val model=vm
        val id=prepare(model)
        val turn=UUID.randomUUID().toString()
        db.begin(id,turn,"Will the pond freeze this year?",false)
        db.finish(id,turn,true,"It might. Then I’ll bet you a poem the ice holds until March.")
        app.changed()
        tap("Keep Tally’s bet")
        await{model.page==Page.TALLY}
        field("wager-claim").assert(hasText("the ice holds until March"))
        tap("Keep this wager")
        await{model.page==Page.CHAT}
        visible("In the tally")
        val ice=WagerStore(app).list(id).single()
        assertEquals("agent",ice.backer)
        assertEquals(turn,ice.source)
        val march=LocalDate.now().let{d->LocalDate.of(d.year,3,1).let{if(it.isBefore(d))it.plusYears(1) else it}}
        assertEquals(march,localDate(ice.due).toLocalDate())
        assertEquals("agent",lines(ice.id).single().second)
        ui.onNodeWithTag("letter").performTextReplacement("Ha. I bet it snows before Christmas.")
        tap("Also keep this as a wager")
        await{model.page==Page.TALLY}
        field("wager-claim").assert(hasText("it snows before Christmas"))
        tap("Keep this wager")
        await{model.page==Page.CHAT}
        visible("Kept in the tally")
        assertEquals("Ha. I bet it snows before Christmas.",model.draft)
        val snow=WagerStore(app).list(id).first{it.id!=ice.id}
        assertEquals("me",snow.backer)
        assertEquals("it snows before Christmas",snow.claim)
        val today=LocalDate.now()
        val christmas=LocalDate.of(today.year,12,25).let{if(it.isAfter(today))it else it.plusYears(1)}
        assertEquals(christmas.minusDays(1),localDate(snow.due).toLocalDate())
        assertEquals(1,db.load(id).letters.size)
        assertTrue(db.checkChain()>0)
    }
}
