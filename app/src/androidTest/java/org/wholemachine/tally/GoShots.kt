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

// Go's part of what the scenes share (GuideFixture in GuideKit.kt).
object GoGuide:GuideFixture {
    // The bound volume's plate (VolumeShots.y3_foreword): a game over a day and an evening, ended last night by
    // resignation. Points count from A9 across each row: White holds the left, and her stones at G5 and G4 are in atari
    // when she resigns.
    override fun finishedGame(kit:GuideKit,book:String):Boolean{
        val start=kit.at(2,20,0)
        val points=listOf(31,38,39,30,22,21,13,12,3,2,48,47,58,57,67,66,33,42,41,51,50,20,52,46,76,75,34,65,60)
        val game=GoGame(book,9,'B',created=start,moves=points.mapIndexed{i,p->StoneMove(p,at=start+(i+1)*30*60_000L)},
            phase=GoPhase.FINISHED,since=kit.at(1,21,30),result="B+R")
        kit.db.writableDatabase.insertOrThrow("go_games",null,android.content.ContentValues().apply{
            put("book",book);put("id",game.id);put("revision",0);put("active",0);put("body",game.pack())
        })
        return true
    }
}
