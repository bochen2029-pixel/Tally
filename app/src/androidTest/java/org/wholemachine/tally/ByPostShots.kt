package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

// Letters by post in the illustrated phone guide (GuideKit): Room for quiet, the consent, Writing back and By post.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ByPostShots:GuideKit() {
    @Test fun t2_byPost(){
        val id=profile()
        station(id)
        val model=show(id)
        icon("Settings");tap("Reply style")
        scroll(hasContentDescription("Let the profile choose"))
        icon("Let the profile choose")
        scroll(hasContentDescription("Let the profile write back later"))
        icon("Let the profile write back later")
        scroll(hasText("For a long or reflective letter",substring=true))
        shot("163-later-setting")
        tap("Save reply style")
        shows("Allow quiet turns?")
        shot("164-later-consent")
        tap("Allow quiet turns")
        await{model.page==Page.CHAT && model.book?.replies?.later==true && !model.busy}
        Thread.sleep(2100)
        app.timingOutput="""{"action":"later","hours":4}"""
        val letter="I have been circling the name all week. Tonight I made a list on the back of a receipt: Lamplight, The Late Edition, "+
            "Second Shift Books, The Waiting Room. None of them sound like the place I keep seeing, which is small and warm and open "+
            "when everything else is shut. I want someone coming off a night shift to find it and feel that it was kept open for them. "+
            "My sister thinks I am overthinking a sign. Maybe I am. But the name is the first thing anyone will read, and I would like "+
            "it to be honest about what the shop is for. Take your time with this one. What would you call it?"
        val before=model.book!!.letters.size
        ui.onNodeWithTag("letter").performTextReplacement(letter)
        icon("Send")
        await{model.book!!.letters.size==before+1 && model.book!!.letters.last().pause?.move==Move.LATER && !model.sending && !model.busy}
        shows("Writing back")
        shot("165-writing-back")
        click(hasText("Writing back",substring=true))
        shows("About this letter")
        shot("166-about-letter")
        tap("Close")
        val posted=model.book!!.letters.last()
        Delayed.cancel(app,posted.id)
        Assert.assertTrue(Delayed.attempt(app,id,posted.id,posted.pause!!.due+60_000L,Transport(app.client)){false})
        await{model.book?.letters?.lastOrNull()?.answer!=null && !model.sending && !model.busy}
        shows("By post")
        shot("167-by-post")
    }

    // 0.15: a letter written while another waits by post goes with it as a postscript, answered with it at its time.
    @Test fun y2_postscript(){
        val id=profile()
        station(id)
        db.replySettings(id,ReplySettings(chooseTurn=true,later=true))
        val model=show(id)
        await{model.book?.replies?.later==true && !model.busy}
        Thread.sleep(2100)
        app.timingOutput="""{"action":"later","hours":4}"""
        val before=model.book!!.letters.size
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_PS_LETTER)
        icon("Send")
        await{model.book!!.letters.size==before+1 && model.book!!.letters.last().pause?.move==Move.LATER && !model.sending && !model.busy}
        val first=model.book!!.letters.last()
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_PS)
        icon("Send")
        await{model.book!!.letters.size==before+2 && model.book!!.letters.last().pause?.basis==Basis.POSTSCRIPT && !model.sending && !model.busy}
        val ps=model.book!!.letters.last()
        shows("Goes with your next letter")
        shows("with your letter of")
        shot("332-postscript")
        Delayed.cancel(app,first.id)
        Delayed.cancel(app,ps.id)
    }
}

// The postscript (0.15): a letter that can wait, and a line written after it.
private const val GUIDE_PS_LETTER="I keep picturing the sign over the station door, lit from below, with the departures board beside it. "+
    "My sister says a name should tell people what the shop sells. I think it should tell them when it is open. Take your time with this one."
private const val GUIDE_PS="P.S. She just texted: whatever we call it, there has to be a lamp in the window."
