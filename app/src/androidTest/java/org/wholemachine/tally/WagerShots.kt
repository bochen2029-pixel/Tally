package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.time.LocalDate
import java.util.UUID

// The tally in the illustrated phone guide (GuideKit): her bet under a reply, the form, the list and a wager.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class WagerShots:GuideKit() {
    @Test fun t3_tally(){
        val id=profile()
        past(id,at(1,22,10),"The landlord still hasn’t answered about the lease.",
            "Then let’s make the waiting interesting. I’ll bet you a poem the lease is signed before New Year’s Eve.")
        val store=WagerStore(app)
        fun keep(claim:String,backer:String,days:Long,stake:String="")=
            Wager(UUID.randomUUID().toString(),id,claim,backer,0L,wagerDueAt(LocalDate.now().plusDays(days)),stake=stake).also{Assert.assertTrue(store.create(it))}
        store.settle(keep("The station café stays open past midnight","me",10),"held","It does on Fridays.")
        store.settle(keep("It snows before the first of December","agent",20),"missed","Not a flake until the third.")
        store.settle(keep("The sign painter finishes in a week","agent",30),"held","Gold leaf and all.")
        val model=show(id)
        shows("Keep Tally’s bet")
        shot("174-tally-chip")
        tap("Keep Tally’s bet")
        await{model.page==Page.TALLY}
        ui.onNodeWithTag("wager-stake").performTextReplacement("Loser writes a poem")
        shot("171-tally-form")
        tap("Keep this wager")
        await{model.page==Page.CHAT}
        shows("In the tally")
        keep("The landlord says yes before Christmas","me",7,"Loser buys the first coffee")
        icon("Library")
        scroll(hasText("The tally"))
        tap("The tally")
        shows("You 2 · Tally 1")
        shot("172-tally-list")
        tap("The landlord says yes before Christmas")
        shows("Not settled yet?")
        shot("173-tally-dialog")
        icon("Close")
    }
}

// The tally in the scenes every feature shares: her bet that the scene of Tally’s world keeps, and what a scene leaves.
object WagersGuide:GuideFixture {
    override fun reset(kit:GuideKit){
        WagerSeed.pending=null;WagerSeed.kept=null
        WorkManager.getInstance(kit.app).cancelAllWorkByTag("wagers")
    }
    override fun world(kit:GuideKit,book:String,today:LocalDate):String?{
        Assert.assertTrue(WagerStore(kit.app).create(Wager(UUID.randomUUID().toString(),book,GUIDE_WORLD_BET,"agent",0,kit.stamp(today.plusDays(3),18,0))))
        return null
    }
}

// Tally's world (0.14): a bet of hers.
private const val GUIDE_WORLD_BET="The sign painter finishes before the first snow"
