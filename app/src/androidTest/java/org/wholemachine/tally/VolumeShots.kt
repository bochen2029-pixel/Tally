package org.wholemachine.tally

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
        // A finished game ended last night (its feature's part, GuideFixture.finishedGame; without it the book has no
        // plate), and the letters after it.
        guideFixtures().forEach{it.finishedGame(this,id)}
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
