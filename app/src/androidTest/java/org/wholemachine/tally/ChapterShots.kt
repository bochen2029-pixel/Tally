package org.wholemachine.tally

import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.time.LocalDate

// Chapters in the illustrated phone guide (GuideKit): split by pauses, named by Tally, in chat and in the bound volume.
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ChapterShots:GuideKit() {
    @Test fun v5_chapters(){
        val id=profile()
        val today=LocalDate.now()
        // Four runs of letters with weeks of quiet between them.
        val firsts=GUIDE_CHAPTERS.map{run->run.map{past(id,stamp(today.minusDays(it.days),it.hour,it.minute),it.me,it.reply)}.first()}
        val model=show(id)
        await{model.book?.letters?.size==GUIDE_CHAPTERS.sumOf{it.size}}
        icon("Library")
        scroll(hasText("Chapters"))
        tap("Chapters")
        await{model.page==Page.CHAPTERS}
        val desk=ui.runOnIdle{ViewModelProvider(ui.activity)[ChaptersModel::class.java]}
        await{desk.book==id && desk.kept!=null}
        shows("No chapters yet")
        reach("chapters",hasText("Start a chapter at a letter"))
        shot("282-chapters-empty")
        tap("Split by pauses")
        await{desk.offers?.map{it.start}==firsts}
        shows("Where the letters went quiet")
        shot("283-chapters-pauses")
        tap("Keep these chapters")
        await{desk.offers==null && desk.kept?.map{it.start}==firsts}
        // Let Tally name them. The chat fixture answers with the guide's titles.
        ChapterFixture.reply=GUIDE_CHAPTER_NAMES
        reach("chapters",hasText("Let Tally name them"))
        tap("Let Tally name them")
        shows("Let Tally name them?")
        shot("284-chapters-ask")
        tap("Send")
        await{desk.offers?.size==firsts.size && !desk.running}
        shows("Titles to look over")
        shot("285-chapters-titles")
        tap("Keep these titles")
        await{desk.offers==null && desk.kept?.map{it.title}==GUIDE_CHAPTER_TITLES}
        shows(GUIDE_CHAPTER_TITLES.last())
        shot("286-chapters-list")
        val third=GUIDE_CHAPTER_TITLES[2]
        icon("Edit $third")
        field("chapter-note").performTextReplacement(GUIDE_CHAPTER_NOTE)
        shot("287-chapters-edit")
        tap("Save")
        await{ChapterStore(db).list(id).getOrNull(2)?.note==GUIDE_CHAPTER_NOTE && !desk.busy}
        // A chapter opens at its first letter in chat, under its quiet line.
        tap(third)
        await{model.page==Page.CHAT && ChapterJump.target==null}
        await{ui.onAllNodes(hasTestTag("chapter-line") and hasAnyDescendant(hasText(third))).fetchSemanticsNodes().isNotEmpty()}
        shot("288-chapters-chat")
        // The bound volume adds a contents page and opens each chapter on a new page under its title.
        icon("Library")
        scroll(hasText("Bound volume"))
        tap("Bound volume")
        shows("Make the book")
        scroll(hasText("A contents page follows the title page",substring=true))
        shot("289-chapters-volume")
        tap("Make the book")
        val volume=ui.runOnIdle{ViewModelProvider(ui.activity)[VolumeModel::class.java]}
        await(120000L){volume.state.value is VolumeState.Done}
        val made=(volume.state.value as VolumeState.Done).volume.file
        made.copyTo(File(File(app.filesDir,"guide").apply{mkdirs()},"chapters.pdf"),overwrite=true)
        icon("Back")
        await{model.page==Page.CHAT}
        Assert.assertEquals(GUIDE_CHAPTER_TITLES,ChapterStore(db).list(id).map{it.title})
    }
}

// Chapters in the scenes every feature shares: the jump and the chat fixture a scene leaves.
object ChaptersGuide:GuideFixture {
    override fun reset(kit:GuideKit){
        ChapterJump.target=null
        ChapterFixture.reply="";ChapterFixture.request=""
    }
}

// Chapters: four runs of letters with weeks of quiet between them, and the titles Tally gives them.
private class GuideAgo(val days:Long,val hour:Int,val minute:Int,val me:String,val reply:String)
private val GUIDE_CHAPTERS=listOf(
    listOf(GuideAgo(130,21,5,"Help me name a bookshop that only opens after dark. Nothing too cute.",
            "The Night Shelf. I’m picturing a nurse on the second shift finding a good novel at two in the morning."),
        GuideAgo(129,21,30,"Keep the nurse. Put the shop inside a railway station. What changes?",
            "Then it becomes The Last Platform. The hours can follow the departures board, and the nurse reads while she waits for the 2:40."),
        GuideAgo(127,20,50,"My sister says the name should be practical, something people can find on a map.",
            "She has a point. A practical name can still carry a mood. What would people say when they give directions to it?"),
        GuideAgo(126,21,15,"They would say: the bookshop by platform two. Maybe that is the name.",
            "Then you already have it. Paint it small, and let the lamp do the rest.")),
    listOf(GuideAgo(95,21,0,"The station showed me the old kiosk today. It still has its ticket window.",
            "Keep the window. People will want to buy a book through it."),
        GuideAgo(94,21,40,"I signed the lease. Twelve feet of counter and a radiator that knocks.","Name the radiator. Every good shop needs a ghost."),
        GuideAgo(92,20,35,"The shelves came, an inch too tall for the ceiling.","Then the books get a little headroom, and so do you."),
        GuideAgo(91,21,20,"The sign painter wants gold on green. I want a lamp over the i.",
            "Have both. Gold for the name, and the lamp for the people who look twice.")),
    listOf(GuideAgo(60,22,10,"We opened tonight. Eleven customers, and one of them was a nurse, I swear.",
            "Of course she came. Did she buy anything, or only read standing up?"),
        GuideAgo(59,21,25,"She bought a novel and asked whether we’d be open when her shift ends.","Then you know your hours. Stay open for the 2:40."),
        GuideAgo(57,21,5,"A man asked for books about lighthouses and bought a cookbook.",
            "He was buying it for the keeper who didn’t go mad. Every lighthouse had one."),
        GuideAgo(56,21,50,"The till balanced on the first try. I may frame the receipt.","Frame it next to the lease. Those two are the whole story so far.")),
    listOf(GuideAgo(20,21,15,"The first cold night. People stay longer when it’s cold.","Put a kettle behind the counter. Warmth sells books."),
        GuideAgo(18,20,40,"The kettle worked. Someone read a whole chapter by the radiator.","The radiator is earning its name."),
        GuideAgo(17,21,35,"Snow on the tracks tonight, and the last train came in late and full.",
            "Then the shop was the warmest room in the station. That was the idea.")))
private val GUIDE_CHAPTER_TITLES=listOf("A shop with no name","The kiosk by platform two","Eleven customers and a nurse","When the cold came")
private val GUIDE_CHAPTER_NAMES="""{"chapters":[{"start":1,"title":"A shop with no name"},{"start":5,"title":"The kiosk by platform two"},"""+
    """{"start":9,"title":"Eleven customers and a nurse"},{"start":13,"title":"When the cold came"}]}"""
private const val GUIDE_CHAPTER_NOTE="The first nights behind the counter."
