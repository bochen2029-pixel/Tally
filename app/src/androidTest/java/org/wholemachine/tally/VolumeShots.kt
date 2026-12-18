package org.wholemachine.tally

import android.content.ContentValues
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

// The bound volume in the illustrated phone guide (GuideKit): its options and the book made.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class VolumeShots:GuideKit() {
    @Test fun t5_volume(){
        val id=profile()
        bookshop(id)
        val photo=Pictures(app).store(jpeg(litWindowScene(960,600,19.6f,true,true,2f)))
        past(id,at(2,18,5),"The lake behind the station, from the footbridge.",
            "It looks like it is keeping a secret. Is that the light you meant for the window?",photo)
        past(id,at(1,22,10),"The landlord still hasn’t answered about the lease.",
            "Then we wait the way the lamps do. Some answers only come after dark.")
        val model=show(id)
        icon("Library")
        scroll(hasText("Bound volume"))
        tap("Bound volume")
        shows("Make the book")
        shot("191-volume-options")
        tap("Make the book")
        val volume=ui.runOnIdle{ViewModelProvider(ui.activity)[VolumeModel::class.java]}
        await(120000L){volume.state.value is VolumeState.Done}
        shows("Save PDF")
        await{ui.onAllNodesWithContentDescription("Page 2 preview").fetchSemanticsNodes().isNotEmpty()}
        shot("192-volume-ready")
        val made=(volume.state.value as VolumeState.Done).volume.file
        made.copyTo(File(File(app.filesDir,"guide").apply{mkdirs()},"volume.pdf"),overwrite=true)
        icon("Back")
        await{model.page==Page.CHAT}
    }

    // 0.15: the front of the book (her foreword, asked for in one reviewed request and read before it goes in, and a
    // dedication) and a finished Go game printed as a plate after the letter that followed its end.
    @Test fun y3_foreword(){
        val id=profile()
        bookshop(id)
        // A game of Go over a day and an evening, ended last night by resignation, and the letters after it. Points count
        // from A9 across each row: White holds the left, and her stones at G5 and G4 are in atari when she resigns.
        val start=at(2,20,0)
        val points=listOf(31,38,39,30,22,21,13,12,3,2,48,47,58,57,67,66,33,42,41,51,50,20,52,46,76,75,34,65,60)
        val game=GoGame(id,9,'B',created=start,moves=points.mapIndexed{i,p->StoneMove(p,at=start+(i+1)*30*60_000L)},
            phase=GoPhase.FINISHED,since=at(1,21,30),result="B+R")
        db.writableDatabase.insertOrThrow("go_games",null,ContentValues().apply{
            put("book",id);put("id",game.id);put("revision",0);put("active",0);put("body",game.pack())
        })
        past(id,at(1,21,48),"Good game. I didn’t see the corner coming.",
            "Neither did I, until you left it open. Another, when the shop is quiet?")
        past(id,at(1,22,10),"The landlord still hasn’t answered about the lease.",
            "Then we wait the way the lamps do. Some answers only come after dark.")
        val model=show(id)
        icon("Library")
        scroll(hasText("Bound volume"))
        tap("Bound volume")
        shows("Make the book")
        scroll(hasContentDescription("A foreword from Tally"))
        icon("A foreword from Tally")
        tap("Ask Tally")
        shows("Ask now · one paid request")
        shot("333-foreword-review")
        tap("Ask now · one paid request")
        shows("Keep this foreword")
        ui.onNodeWithTag("foreword-text").performTextReplacement(GUIDE_FOREWORD)
        tap("Keep this foreword")
        await{db.volumeFront(id).kept!=null}
        ui.onNodeWithTag("volume-dedication").performTextReplacement(GUIDE_DEDICATION)
        await{db.volumeFront(id).dedication==GUIDE_DEDICATION}
        scroll(hasTestTag("volume-dedication"))
        shows("Plates")
        shot("335-volume-front")
        tap("Make the book")
        val volume=ui.runOnIdle{ViewModelProvider(ui.activity)[VolumeModel::class.java]}
        await(120000L){volume.state.value is VolumeState.Done}
        shows("Save PDF")
        val made=(volume.state.value as VolumeState.Done).volume.file
        made.copyTo(File(File(app.filesDir,"guide").apply{mkdirs()},"volume015.pdf"),overwrite=true)
        icon("Back")
        await{model.page==Page.CHAT}
    }
}

// The front of the book (0.15): the foreword as it reads once kept, and the owner's line.
private const val GUIDE_FOREWORD="These letters began with a question about a name, and the name kept changing. First it was a shelf, then a "+
    "platform, then a light left on in a waiting room nobody else had noticed. Reading them again in order, what stays with me is not "+
    "the names but the hours: a nurse at two in the morning, a sister who wanted something you could find on a map, a lake behind the "+
    "station that seemed to be keeping a secret.\n\nA bookshop that opens after dark is a promise to the people still awake. I think "+
    "these letters were one too. Here they are as they were written, with their dates, and the game of Go we played one evening in "+
    "the middle of them. I hope the shop, when it opens, keeps the same hours."
private const val GUIDE_DEDICATION="For my sister, who wanted a name you could find on a map."
