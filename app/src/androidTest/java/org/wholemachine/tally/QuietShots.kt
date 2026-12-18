package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

// Quiet hours and the budget in the illustrated phone guide (GuideKit), with a letter by post they move to the morning.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class QuietShots:GuideKit() {
    @Test fun u1_quiet(){
        val id=profile()
        station(id)
        db.replySettings(id,ReplySettings(chooseTurn=true,later=true))
        // Quiet hours from 9 PM to 9 AM and ten background requests a day, for the whole phone.
        val plan=QuietPlan(on=true,start=21*60,end=9*60,limit=10)
        Unattended.configure(app,plan)
        // Three requests held last night, oldest first. The page lists the newest at the top.
        val book=QuietBook(app)
        Assert.assertFalse(book.ask("first","plan/$id/guide",at(1,21,20)).ok)
        Assert.assertFalse(book.ask("go","go/guide/1",at(1,21,47)).ok)
        Assert.assertFalse(book.ask("errand","errand-guide",at(1,22,30)).ok)
        db.configure("quiet/count","")
        val model=show(id)
        await{model.book?.replies?.let{it.chooseTurn && it.later}==true}
        icon("Settings")
        scroll(hasText("Circuit breakers"))
        shot("220-quiet-settings")
        tap("Quiet hours and budget")
        shows("While you’re away")
        shot("221-quiet-hours")
        scroll(hasText("Each count is one background task",substring=true))
        shot("222-quiet-budget")
        scroll(hasText("Work already held keeps its new time",substring=true))
        shot("223-quiet-held")
        icon("Back")
        await{model.page==Page.SETTINGS}
        icon("Back")
        await{model.page==Page.CHAT && !model.busy}
        Thread.sleep(2100)
        // A letter by post. At its time it asks first, and quiet hours move it to their end.
        app.timingOutput="""{"action":"later","hours":1}"""
        val before=model.book!!.letters.size
        ui.onNodeWithTag("letter").performTextReplacement(GUIDE_SIGN_LETTER)
        icon("Send")
        await{model.book!!.letters.size==before+1 && model.book!!.letters.last().pause?.move==Move.LATER && !model.sending && !model.busy}
        val letter=model.book!!.letters.last()
        QuietGuide.posted=letter.id
        Delayed.cancel(app,letter.id)
        val due=letter.pause!!.due
        // Taken in the small hours, the reply is due at 8 AM, inside these quiet hours. Later in the day, end them two hours after it.
        val minute=localDate(due).let{it.hour*60+it.minute}
        if(minute>=9*60)Unattended.configure(app,plan.copy(end=minOf(20*60,(minute/60+2)*60)))
        Assert.assertTrue(Delayed.attempt(app,id,letter.id,due,Transport(app.client)){false})
        Delayed.cancel(app,letter.id)
        await{model.book?.letters?.lastOrNull()?.pause?.let{it.live && it.due>due}==true && !model.busy}
        shows("Writing back")
        shot("224-quiet-letter")
        click(hasText("Writing back",substring=true))
        shows("Moved · ")
        shot("225-quiet-moved")
        tap("Close")
    }
}

// Quiet hours in the scenes every feature shares: they and the budget are phone-wide, so after every scene they are as
// a fresh install has them, and the letter by post of the scene above is stopped.
object QuietGuide:GuideFixture {
    @Volatile var posted:String?=null
    override fun reset(kit:GuideKit){
        posted?.let{Delayed.cancel(kit.app,it)}
        posted=null
        Unattended.configure(kit.app,QuietPlan())
        kit.db.configure("quiet/count","");kit.db.configure("quiet/held","")
    }
}

// Fictional words.
private const val GUIDE_SIGN_LETTER="The sign painter came by yesterday with three sketches. One has the name in gold on green, one is all lowercase "+
    "in white, and one has a little lamp drawn where the dot of the i should be. I keep looking at the third and then feeling silly "+
    "about it. My sister says a sign should be read from across the concourse by someone in a hurry, and she is right. But the people "+
    "I want are not in a hurry. They are the ones who have missed something, or are early for something, or have nowhere to be until "+
    "the last train. No rush with this one. Think it over and tell me which sign you would stop for."
