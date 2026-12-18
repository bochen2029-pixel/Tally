package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.time.LocalDate
import java.util.UUID

// Year in letters in the illustrated phone guide (GuideKit): On this day in chat, the year, the review and her letter.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LookbackShots:GuideKit() {
    @Test fun v3_lookback(){
        val today=LocalDate.now()
        Assume.assumeFalse("February 29 has no day a year ago",today.monthValue==2 && today.dayOfMonth==29)
        val id=profile()
        // A year of letters about the shop, most of them written around nine in the evening, and one a year ago today.
        // In November and December the page shows this year. Earlier in the year it shows the last one.
        val year=if(today.monthValue>=11)today.year else today.year-1
        val letters=GUIDE_YEAR.map{Triple(stamp(LocalDate.of(year,it.month,it.day),it.hour,it.minute),it.me,it.reply)}+
            Triple(stamp(today.minusYears(1),21,10),GUIDE_ANNIVERSARY,GUIDE_ANNIVERSARY_REPLY)
        for((at,me,reply) in letters.sortedBy{it.first})past(id,at,me,reply)
        val model=show(id)
        await{model.book?.letters?.size==letters.size}
        shows("A year ago today")
        shot("270-onthisday-chat")
        icon("Library")
        scroll(hasText("Year in letters"))
        LookbackDesk.picked=id to year
        tap("Year in letters")
        await{model.page==Page.YEAR}
        await{ui.onAllNodes(hasTestTag("look-year") and hasText(year.toString())).fetchSemanticsNodes().isNotEmpty()}
        await{ui.onAllNodesWithTag("look-letters").fetchSemanticsNodes().isNotEmpty()}
        shot("271-year-top")
        // Scrolled until the line under the first letter shows, so the whole hour panel is above it.
        scroll(hasText("The year opened",substring=true))
        shot("272-year-hour")
        // Scrolled to the button, so On this day and its switch are whole above it.
        scroll(hasText("Ask Tally to look back"))
        shot("273-year-onthisday")
        scroll(hasText("Ask Tally to look back"))
        tap("Ask Tally to look back")
        shows("Ask now · one paid request")
        shot("274-year-review")
        // The owner keeps one excerpt on the phone.
        click(hasTestTag("look-excerpt-5"))
        shows("5 OF 6")
        scroll(hasTestTag("look-excerpt-5"))
        shot("275-year-excerpts")
        tap("Cancel")
        // The letter as the one paid request brings it back, written for the guide: the chat fixture answers every
        // letter alike. It waits as a written look-back, then goes on the tape between turns.
        val record=LookRecord(LOOKBACK_ID+UUID.randomUUID(),year,System.currentTimeMillis(),"ready",letter=GUIDE_LOOKBACK,sent=lookSent(5))
        LookbackStore(db).put(id,record)
        Assert.assertEquals("done",LookbackDesk.deliver(app,id))
        app.changed()
        shows("Read it in chat")
        tap("Read it in chat")
        await{model.page==Page.CHAT && model.book?.letters?.lastOrNull()?.id==record.id && !model.busy}
        shows("Looking back")
        shot("276-year-letter")
    }
}

// Year in letters in the scenes every feature shares: the year a scene leaves picked.
object LookbackGuide:GuideFixture {
    override fun reset(kit:GuideKit){LookbackDesk.picked=null}
}

// Year in letters: one year of the shop, and a letter a year ago today.
private class GuideDated(val month:Int,val day:Int,val hour:Int,val minute:Int,val me:String,val reply:String)
private val GUIDE_YEAR=listOf(
    GuideDated(1,12,21,10,"This is the year I open the bookshop. I have a name, a sister with opinions and no shop.",
        "That’s the right order. The name comes first, and the shop catches up."),
    GuideDated(2,2,20,55,"The station agreed to show me the old kiosk on Saturday.","Measure the window first. The window is the shop."),
    GuideDated(3,7,21,5,"I signed the lease. Twelve feet of counter and a radiator that knocks.","Name the radiator. Every good shop needs a ghost."),
    GuideDated(4,18,21,30,"The shelves came today, an inch too tall.","Then the books get a little headroom, and so do you."),
    GuideDated(5,9,21,15,"Opening night. Eleven customers, and one of them was the nurse.","Of course she came. Did she buy anything, or only read standing up?"),
    GuideDated(5,10,21,40,"She came back tonight and asked whether we’d be open when her shift ends.","Then you know your hours. Stay open for the 2:40."),
    GuideDated(5,11,21,5,"New sign on the door: Open until the last train.","The best sign in the station."),
    GuideDated(6,21,22,5,"The longest day of the year, and I barely saw it from behind the counter.","Then you had the best seat for the longest dusk."),
    GuideDated(7,14,9,20,"A morning letter for once. The delivery came early and I’m wide awake.","Mornings suit you more than you admit."),
    GuideDated(8,3,21,20,"The heat has made everyone strange. A man came in at midnight and asked whether we had anything about lighthouses. "+
        "He stood by the window for an hour reading about the keepers who went mad from the light and the waiting, then put the book back "+
        "and bought a cookbook instead. I keep thinking about him, and about what he was going to cook, and for whom.",
        "He bought it for the keeper who didn’t go mad. Every lighthouse had one."),
    GuideDated(9,14,20,50,"The first cold night. People stay longer when it’s cold.","Put a kettle behind the counter. Warmth sells books."),
    GuideDated(10,31,21,45,"Halloween on the late platform. Three witches bought poetry.","Naturally. Witches read poetry for the meter."))
private const val GUIDE_ANNIVERSARY="The snow came early this year. I keep thinking about a shop of my own."
private const val GUIDE_ANNIVERSARY_REPLY="Then the lamps go on early too. What kind of shop?"
private const val GUIDE_LOOKBACK="What a year to look back on. It opened with a name and no shop, and lately three witches have been buying poetry "+
    "on the late platform. In between came a lease for twelve feet of counter, shelves an inch too tall and an opening night with eleven customers. "+
    "You wrote most often around nine in the evening, which I take to be the hour the shop goes quiet. Your longest letter was about the man who "+
    "read about lighthouse keepers for an hour and bought a cookbook. I still think he bought it for the keeper who didn’t go mad. "+
    "Here’s to another year of late trains."
