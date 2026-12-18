package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.UUID

// Correspondence Go in the illustrated phone guide (GuideKit): the phrase in chat, a new game, a move and the letters.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class GoShots:GuideKit() {
    @Test fun w2_go(){
        val id=profile()
        station(id)
        app.goAnswer="""{"move":"C7","minutes":0,"note":"You took the center. I’ll take a corner."}"""
        val model=show(id)
        // The phrase in chat: the board opens and the words still go to Tally. The draft is only shown here.
        ui.onNodeWithTag("letter").performTextReplacement("Let’s play Go")
        shows("Opens the Go board")
        shot("310-go-draft")
        ui.onNodeWithTag("letter").performTextReplacement("")
        ui.runOnIdle{model.openGo(id)}
        await{model.page==Page.GO}
        shows("New game")
        tap("9 × 9")
        shot("311-go-new")
        tap("Start as Black")
        shows("Tap an intersection")
        ui.onNodeWithTag("goban").performTouchInput{click(center)}
        shows("Play E5")
        shot("314-go-preview")
        tap("Play E5")
        await{app.go.games(id).singleOrNull()?.let{it.phase==GoPhase.YOURS && it.moves.size==2}==true}
        // A letter written under the board, with a reply written for the guide (the chat fixture answers every letter
        // alike) and the receipt of the picture she saw with it, as GoTalk keeps it.
        val game=app.go.games(id).single()
        val t=UUID.randomUUID().toString()
        db.begin(id,t,GUIDE_GO_LETTER,false)
        db.finish(id,t,true,GUIDE_GO_REPLY)
        db.configure("go/saw/"+t,BoardSeen(game.id,2,boardPosition(game)).pack())
        app.changed()
        await{model.book?.letters?.lastOrNull()?.id==t && !model.busy}
        // On a phone the letters start folded under the board, with the last lines of her latest reply.
        shows("somewhere to retreat to")
        Assert.assertTrue(ui.onAllNodes(hasContentDescription("Show letters")).fetchSemanticsNodes().isNotEmpty())
        shot("312-go-board")
        ui.runOnIdle{model.closePage()}
        await{model.page==Page.CHAT}
        shows("Go · your move")
        shows("Tally saw the board · move 2")
        shot("313-go-chat")
    }
}

// Go and the conversation as one.
private const val GUIDE_GO_LETTER="What do you make of my opening?"
private const val GUIDE_GO_REPLY="A sensible start. The center is never wasted on nine by nine. I went to the corner because it’s quieter there, "+
    "and I like to have somewhere to retreat to. Your move, and take your time."
